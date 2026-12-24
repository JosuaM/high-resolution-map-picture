package io.github.josuam.highresmap.update;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.share.core.Release;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

/**
 * Neue Fassungen der Mod. Einmal je Spielstart wird im eigenen öffentlichen Mod-Verzeichnis nachgesehen (nirgends sonst, auch
 * nicht bei einer Adresse, die ein Kartenserver nennt). Heruntergeladen wird nur auf Klick, ersetzt wird nach dem Beenden.
 */
public final class Updater {
    private static final String BASE = "https://raw.githubusercontent.com/JosuaM/high-resolution-map-picture/main/download/";
    private static final String PAGE = "https://cc-insel.de/mod/";
    private static final String TEMP = ".hrmp-update.tmp";
    private static final int MOST_BYTES = 32 << 20;

    private record Offer(String version, String minecraft, String sha256) {
        String file() {
            return "high-resolution-map-picture-" + version + "-mc" + minecraft + ".jar";
        }
    }

    private static volatile Offer offer;
    private static boolean looked, busy, done;

    private Updater() {}

    /** Beim Betreten einer Welt: beim ersten Mal nachsehen, sonst an eine offene Meldung erinnern. */
    public static synchronized void joined() {
        Path jar = jar();
        if (looked || jar == null || Boolean.getBoolean("hrmp.test")) return;
        looked = true;
        try {
            // Reste eines abgebrochenen Austauschs.
            Files.deleteIfExists(jar.resolveSibling(TEMP));
            Files.deleteIfExists(jar.resolveSibling(jar.getFileName() + ".old"));
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not clean up after an update: {}", e.toString());
        }
        CompletableFuture.runAsync(() -> {
            try {
                JsonObject info = JsonParser.parseString(new String(get("fassung.json", 4096), StandardCharsets.UTF_8)).getAsJsonObject();
                Offer found = new Offer(info.get("version").getAsString(), info.get("minecraft").getAsString(), info.get("sha256").getAsString());
                if (!found.version().matches("[0-9]{1,6}(\\.[0-9]{1,6}){0,3}") || !found.sha256().matches("[0-9a-f]{64}")) return;
                if (!found.minecraft().equals(version("minecraft")) || !new Release(found.version(), null).newerThan(version(HighResMapClient.MOD_ID))) return;
                offer = found;
                say(Component.translatable("high_resolution_map_picture.update.found", found.version()).append(" ")
                        .append(Component.translatable("high_resolution_map_picture.update.button").withStyle(style -> style
                                .withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(new ClickEvent.RunCommand("/map update")))));
            } catch (IOException | RuntimeException e) {
                HighResMapClient.LOG.info("No update check: {}", e.toString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** {@code /map update}. */
    public static synchronized void install() {
        Offer wanted = offer;
        Path jar = jar();
        if (wanted == null || jar == null) {
            say(Component.translatable("high_resolution_map_picture.update.none"));
            return;
        }
        if (busy || done) {
            say(Component.translatable(done ? "high_resolution_map_picture.update.ready" : "high_resolution_map_picture.update.loading"));
            return;
        }
        busy = true;
        say(Component.translatable("high_resolution_map_picture.update.loading"));
        CompletableFuture.runAsync(() -> {
            Path temp = jar.resolveSibling(TEMP);
            try {
                Files.write(temp, get("alle/" + wanted.file(), MOST_BYTES));
                if (!Swap.sha256(temp).equals(wanted.sha256())) throw new IOException("checksum does not match");
                // Steht die alte Version im Dateinamen, bekommt die neue ihren; sonst bleibt der Name, wie er ist.
                String name = jar.getFileName().toString().contains(version(HighResMapClient.MOD_ID)) ? wanted.file() : jar.getFileName().toString();
                startSwap(jar, temp, jar.resolveSibling(name), wanted.sha256());
                done = true;
                say(Component.translatable("high_resolution_map_picture.update.ready"));
            } catch (IOException | RuntimeException e) {
                HighResMapClient.LOG.warn("Update failed: {}", e.toString());
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // wird beim nächsten Start weggeräumt
                }
                say(Component.translatable("high_resolution_map_picture.update.failed").append(" ")
                        .append(Component.literal(PAGE).withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                                .withClickEvent(new ClickEvent.OpenUrl(URI.create(PAGE))))));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                busy = false;
            }
        });
    }

    /** Das kleine Austausch-Programm in einen eigenen Ordner legen und starten; es wartet, bis das Spiel beendet ist. */
    private static void startSwap(Path old, Path download, Path target, String sha256) throws IOException {
        Path folder = Files.createTempDirectory("hrmp-update");
        String resource = Swap.class.getName().replace('.', '/') + ".class";
        Path file = folder.resolve(resource);
        Files.createDirectories(file.getParent());
        try (InputStream in = Swap.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) throw new IOException("helper is missing");
            Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
        }
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        Path java = Path.of(System.getProperty("java.home"), "bin", windows ? "javaw.exe" : "java");
        new ProcessBuilder(List.of(java.toString(), "-cp", folder.toString(), Swap.class.getName(), Long.toString(ProcessHandle.current().pid()),
                old.toAbsolutePath().toString(), download.toAbsolutePath().toString(), target.toAbsolutePath().toString(), sha256))
                .directory(folder.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }

    private static byte[] get(String path, int most) throws IOException, InterruptedException {
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(BASE + path)).timeout(Duration.ofSeconds(120)).build();
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
                byte[] body = in.readNBytes(most + 1);
                if (body.length > most) throw new IOException("too large");
                return body;
            }
        }
    }

    /** Die JAR, aus der diese Mod läuft; {@code null}, wenn es keine einzelne Datei ist (Entwicklung). */
    private static Path jar() {
        ModContainer mod = FabricLoader.getInstance().getModContainer(HighResMapClient.MOD_ID).orElse(null);
        if (mod == null || mod.getOrigin().getKind() != ModOrigin.Kind.PATH) return null;
        for (Path path : mod.getOrigin().getPaths()) {
            if (path.getFileName().toString().endsWith(".jar") && Files.isRegularFile(path)) return path;
        }
        return null;
    }

    private static String version(String mod) {
        return FabricLoader.getInstance().getModContainer(mod).map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
    }

    private static void say(Component message) {
        HighResMapClient.chat(HighResMapClient.prefixed(message));
    }
}
