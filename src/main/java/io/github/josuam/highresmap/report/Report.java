package io.github.josuam.highresmap.report;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.josuam.highresmap.share.Diagnostics;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.Minecraft;

/**
 * Stellt zusammen, was ein Fehlerbericht enthält: genau das zeigt {@link ReportScreen} an, und genau das wird gesendet. Die
 * Grenzen sind die des Kartenservers (ganze Anfrage 256 KiB, Log 128 Ki Zeichen, 600 Mods).
 */
public final class Report {
    private static final int LOG_CHARS = 128 * 1024;
    private static final int LOG_READ = 1024 * 1024;
    private static final int REQUEST_BYTES = 256 * 1024 - 4096;
    private static final int MODS = 600;
    private static final int SETTINGS_CHARS = 8192;
    public static final int NOTE_CHARS = 1000;

    private Report() {}

    /** Die Teile, die Minecraft selbst kennt. Auf dem Spielthread. */
    public static JsonObject game() {
        JsonObject data = Diagnostics.reportData();
        data.addProperty("entdecken", clean(data.get("entdecken").getAsString()));
        data.addProperty("spieler", Minecraft.getInstance().getUser().getName());

        JsonObject environment = new JsonObject();
        environment.addProperty("os", cut(System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch")));
        environment.addProperty("java", cut(System.getProperty("java.version") + " " + System.getProperty("java.vendor")));
        Runtime runtime = Runtime.getRuntime();
        environment.addProperty("speicher", (runtime.totalMemory() - runtime.freeMemory() >> 20) + " MB belegt, höchstens " + (runtime.maxMemory() >> 20) + " MB");
        try {
            var device = RenderSystem.getDevice().getDeviceInfo();
            environment.addProperty("grafik", cut(device.name() + " · " + device.backendName() + " " + device.driverInfo()));
        } catch (RuntimeException | LinkageError e) {
            environment.addProperty("grafik", "?");
        }
        data.add("umgebung", environment);
        return data;
    }

    /** Die Teile aus Dateien und Modliste; darf neben dem Spielthread laufen. */
    public static JsonObject files(JsonObject data) {
        JsonArray mods = new JsonArray();
        FabricLoader.getInstance().getAllMods().stream()
                .sorted(Comparator.comparing((ModContainer mod) -> mod.getMetadata().getId()))
                .limit(MODS)
                .forEach(mod -> {
                    JsonArray entry = new JsonArray();
                    entry.add(mod.getMetadata().getId());
                    entry.add(mod.getMetadata().getVersion().getFriendlyString().replaceAll("[^\\w.+-]", ""));
                    mods.add(entry);
                });
        data.add("modliste", mods);
        data.addProperty("einstellungen", settings(FabricLoader.getInstance().getConfigDir().resolve("high-resolution-map-picture.properties")));
        data.addProperty("log", log(FabricLoader.getInstance().getGameDir().resolve("logs").resolve("latest.log")));
        fit(data);
        return data;
    }

    private static String cut(String text) {
        return text.length() <= 120 ? text : text.substring(0, 120);
    }

    private static String clean(String text) {
        return Cleaner.secrets(text, System.getProperty("user.name"));
    }

    private static String settings(Path file) {
        try {
            String text = Files.readAllLines(file, StandardCharsets.ISO_8859_1).stream()
                    .filter(line -> !line.startsWith("#")).sorted().collect(Collectors.joining("\n"));
            text = clean(text);
            return text.length() <= SETTINGS_CHARS ? text : text.substring(0, SETTINGS_CHARS);
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    static String log(Path file) {
        try (FileChannel in = FileChannel.open(file, StandardOpenOption.READ)) {
            long size = in.size(), from = Math.max(0, size - LOG_READ);
            ByteBuffer buffer = ByteBuffer.allocate((int) (size - from));
            while (buffer.hasRemaining() && in.read(buffer, from + buffer.position()) >= 0) {}
            String text = new String(buffer.array(), 0, buffer.position(), StandardCharsets.UTF_8);
            // Mitten aus der Datei: die erste, angeschnittene Zeile fällt weg.
            if (from > 0) text = text.substring(text.indexOf('\n') + 1);
            return Cleaner.log(text, from > 0, System.getProperty("user.name"), LOG_CHARS);
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    /** Kürzt das Log vom Anfang her, bis die Anfrage in die Grenze des Servers passt. */
    static void fit(JsonObject data) {
        while (data.toString().getBytes(StandardCharsets.UTF_8).length > REQUEST_BYTES && data.has("log")) {
            String log = data.get("log").getAsString();
            if (log.isEmpty()) return;
            data.addProperty("log", Cleaner.tail(log, log.length() * 9 / 10));
        }
    }

    /** Der Bericht als lesbare Zeilen, vollständig. */
    public static List<String> lines(JsonObject data) {
        List<String> lines = new ArrayList<>();
        lines.add("Mod " + text(data, "mod") + " · Minecraft " + text(data, "minecraft") + " · Fabric " + text(data, "fabric")
                + " · Protokoll " + text(data, "protokoll"));
        lines.add("spieler: " + text(data, "spieler"));
        for (String key : new String[]{"aktiv", "teilen", "weltBekannt", "spalten", "chunks", "stand", "entdecken"})
            lines.add(key + ": " + text(data, key));
        List<String> events = new ArrayList<>();
        data.getAsJsonArray("ereignisse").forEach(e -> events.add(e.getAsString()));
        lines.add("ereignisse: " + String.join(", ", events));
        data.getAsJsonObject("umgebung").entrySet().forEach(e -> lines.add(e.getKey() + ": " + e.getValue().getAsString()));
        JsonArray mods = data.getAsJsonArray("modliste");
        List<String> names = new ArrayList<>();
        mods.forEach(m -> names.add(m.getAsJsonArray().get(0).getAsString() + " " + m.getAsJsonArray().get(1).getAsString()));
        lines.add("");
        lines.add("Mods (" + mods.size() + "): " + String.join(", ", names));
        lines.add("");
        lines.add("einstellungen:");
        lines.addAll(List.of(text(data, "einstellungen").split("\n")));
        lines.add("");
        String log = text(data, "log");
        lines.add("latest.log (" + log.length() + "):");
        lines.addAll(List.of(log.replace("\t", "    ").split("\n")));
        return lines;
    }

    private static String text(JsonObject data, String key) {
        return data.has(key) ? data.get(key).getAsString() : "";
    }
}
