package io.github.josuam.highresmap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.core.WebExport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.network.chat.Component;

/**
 * The coupling with a website of your own, without any network code: the mod writes tiles into a folder, a program of yours
 * uploads them and answers in {@code status.json} there. See WEBSITE.md.
 */
final class Website {
    /** What the uploader reported last. {@code time} and {@code nextAt} are seconds since 1970, 0 = not given. */
    record Status(String state, String message, long time, long nextAt, int tiles, int seconds, int percent) {}

    private static final Status NONE = new Status("", "", 0, 0, 0, 0, 0);
    private static volatile Status status = NONE;
    private static volatile long oldestWaiting;
    /** Time of the last failure of the uploader that went into the history. */
    private static long rememberedTime = -1;
    private static long announced = System.currentTimeMillis() / 1000;
    /** How long a failure stays at the top left of the screen; afterwards it is only in the error history. */
    private static final long SHOW_FAILURE_MILLIS = 8_000;
    private static final int HISTORY = 50;
    /** When the current answer of the uploader was first seen (milliseconds). */
    private static volatile long seenAt;

    /** One failure; {@code time} in seconds since 1970. */
    record Failure(long time, String message) {}

    private Website() {}

    /** Your areas of this world that feed the website. */
    static List<WebExport.Area> areas() {
        if (!Settings.webEnabled) return List.of();
        String world = HighResMapClient.worldKey();
        List<WebExport.Area> result = new ArrayList<>();
        synchronized (Settings.class) {
            for (Settings.Preset p : Settings.presets) {
                if (p.web() && p.in(world)) {
                    result.add(new WebExport.Area(p.name(), WebExport.areaDimension(p.layer()), Math.min(p.x1(), p.x2()), Math.min(p.z1(), p.z2()),
                            Math.max(p.x1(), p.x2()), Math.max(p.z1(), p.z2())));
                }
            }
        }
        return result;
    }

    static Path folder() {
        String own = Settings.webFolder.strip();
        if (!own.isEmpty()) {
            try {
                Path p = Path.of(own);
                if (p.isAbsolute()) return p;
            } catch (InvalidPathException e) {
                HighResMapClient.LOG.warn("Website folder is not a path: {}", own);
            }
        }
        return HighResMapClient.dataRoot().resolve("web");
    }

    static Status status() { return status; }

    /** Looks at the answer of the uploader and tells the player about news. Cheap; called every two seconds. */
    static void poll() {
        Path folder = folder();
        Path file = folder.resolve("status.json");
        Status now = NONE;
        try {
            if (Files.isRegularFile(file) && Files.size(file) < 16_384) {
                JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                now = new Status(text(o, "state"), text(o, "message"), number(o, "time"), number(o, "nextAt"), (int) number(o, "tiles"), (int) number(o, "seconds"), (int) number(o, "percent"));
            }
        } catch (IOException | RuntimeException e) {
            return; // half-written: next time
        }
        if (now.time() != status.time() || !now.state().equals(status.state())) seenAt = System.currentTimeMillis();
        status = now;
        // Once per failure: remembering reads the history file, and this runs every two seconds for as long as the failure stands.
        if (now.state().equals("failed") && now.time() != rememberedTime) {
            remember(now.time(), now.message());
            rememberedTime = now.time();
        }
        long oldest = 0;
        Path outbox = folder.resolve("outbox");
        if (Files.isDirectory(outbox)) {
            try (Stream<Path> packets = Files.list(outbox)) {
                for (Path p : (Iterable<Path>) packets::iterator) {
                    Path ready = p.resolve("ready.json");
                    if (!Files.isRegularFile(ready)) continue;
                    long t = Files.getLastModifiedTime(ready).toMillis() / 1000;
                    if (oldest == 0 || t < oldest) oldest = t;
                }
            } catch (IOException e) {
                HighResMapClient.LOG.debug("Outbox not readable", e);
            }
        }
        oldestWaiting = oldest;
        if (now.time() > announced && (now.state().equals("done") || now.state().equals("failed"))) {
            announced = now.time();
            HighResMapClient.chat(Component.translatable("high_resolution_map_picture.msg.prefixed", line()));
        }
    }

    private static String text(JsonObject o, String key) {
        String t = o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
        return t.length() > 200 ? t.substring(0, 200) : t;
    }

    private static long number(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsLong() : 0;
    }

    static String clock(long seconds) {
        return DateTimeFormatter.ofPattern("dd.MM. HH:mm").format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()));
    }

    /** One line about the upload, empty if there is nothing to say. */
    static Component line() {
        Status s = status;
        long now = System.currentTimeMillis() / 1000;
        // Tiles lie there and the uploader has not said anything since.
        if (oldestWaiting > 0 && s.time() < oldestWaiting) {
            long minutes = (now - oldestWaiting) / 60;
            return Component.translatable(minutes >= 15 ? "high_resolution_map_picture.upload.nobody" : "high_resolution_map_picture.upload.ready", minutes);
        }
        if (s.time() == 0) return Component.empty();
        return switch (s.state()) {
            case "waiting" -> s.nextAt() > now
                    ? Component.translatable("high_resolution_map_picture.upload.waiting_until", clock(s.nextAt()))
                    : Component.translatable("high_resolution_map_picture.upload.waiting", s.message());
            case "uploading" -> s.percent() > 0
                    ? Component.translatable("high_resolution_map_picture.upload.percent", Math.min(100, s.percent()))
                    : s.seconds() > 0
                    ? Component.translatable("high_resolution_map_picture.upload.uploading_eta", Math.max(5, s.seconds() - (now - s.time())))
                    : Component.translatable("high_resolution_map_picture.upload.uploading");
            case "done" -> Component.translatable("high_resolution_map_picture.upload.done", clock(s.time()), s.tiles());
            case "failed" -> Component.translatable("high_resolution_map_picture.upload.failed", clock(s.time()), s.message());
            default -> Component.empty();
        };
    }

    static boolean failed() { return status.state().equals("failed"); }

    /** Whether a failure is still news worth showing while you play. */
    static boolean failureIsNew() { return System.currentTimeMillis() - seenAt < SHOW_FAILURE_MILLIS; }

    /** Notes a failure in {@code errors.txt}, once. */
    static synchronized void remember(long time, String message) {
        List<Failure> all = new ArrayList<>(failures());
        for (Failure f : all) if (f.time() == time) return;
        all.add(0, new Failure(time, message.replaceAll("[\\t\\r\\n]+", " ")));
        List<String> lines = all.stream().limit(HISTORY).map(f -> f.time() + "\t" + f.message()).toList();
        try {
            Files.createDirectories(folder());
            Files.write(folder().resolve("errors.txt"), lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not note the failure", e);
        }
    }

    /** The noted failures, newest first. */
    static synchronized List<Failure> failures() {
        Path file = folder().resolve("errors.txt");
        List<Failure> result = new ArrayList<>();
        if (!Files.isRegularFile(file)) return result;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int tab = line.indexOf('\t');
                if (tab > 0) result.add(new Failure(Long.parseLong(line.substring(0, tab)), line.substring(tab + 1)));
            }
        } catch (IOException | NumberFormatException e) {
            HighResMapClient.LOG.warn("Could not read the error history", e);
        }
        return result;
    }

    /** {@code overworld}, {@code nether} … of a layer, for labels. */
    static String dimension(String layer) { return Names.label(layer); }
}
