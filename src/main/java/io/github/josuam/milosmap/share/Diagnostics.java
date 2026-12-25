package io.github.josuam.milosmap.share;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.share.core.Line;
import io.github.josuam.milosmap.share.core.Sender;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class Diagnostics {
    private static final String HOST = "api.cc-insel.de";
    private static final java.net.URI OPEN = java.net.URI.create("https://" + HOST + "/s26/fehlerbericht");
    private static final String TEXT = "milos_map.diagnostics.";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final Deque<String> EVENTS = new ArrayDeque<>();
    private static boolean sending;
    private static long nextReport;

    private Diagnostics() {}

    public static String version(String mod) {
        return FabricLoader.getInstance().getModContainer(mod)
                .map(container -> container.getMetadata().getVersion().getFriendlyString()).orElse("?");
    }

    public static synchronized void note(String event) {
        if (event.equals(EVENTS.peekLast())) return;
        if (EVENTS.size() == 12) EVENTS.removeFirst();
        EVENTS.addLast(event);
    }

    /** Die Pflichtfelder des Fehlerberichts; das Übrige (Modliste, Log …) hängt {@code report/Report} an. */
    public static synchronized JsonObject reportData() {
        JsonObject data = new JsonObject();
        data.addProperty("mod", version(MilosMapClient.MOD_ID));
        data.addProperty("minecraft", version("minecraft"));
        data.addProperty("fabric", version("fabricloader"));
        data.addProperty("protokoll", Sender.PROTOCOL);
        data.addProperty("aktiv", Settings.enabled);
        data.addProperty("teilen", ShareConfig.enabled);
        data.addProperty("weltBekannt", ShareClient.currentWorld() != null);
        data.addProperty("spalten", ShareClient.waiting());
        data.addProperty("chunks", ShareClient.chunksWaiting());
        var state = ShareClient.state();
        data.addProperty("stand", state == null ? "NONE" : state.name());
        data.addProperty("entdecken", Discovery.whyText().getString());
        JsonArray events = new JsonArray();
        EVENTS.forEach(events::add);
        data.add("ereignisse", events);
        return data;
    }

    /** Warum gerade kein Bericht gesendet werden kann; {@code null}, wenn es geht. */
    public static Component blocked() {
        if (sending || nextReport != 0 && System.nanoTime() < nextReport) return message("wait", false);
        return null;
    }

    /** Sendet genau das Übergebene. Nur auf ausdrücklichen Knopfdruck; die Antwort kommt auf dem Spielthread. */
    public static void send(JsonObject data, Consumer<Component> result, Runnable sent) {
        Component problem = blocked();
        if (problem != null) {
            result.accept(problem);
            return;
        }
        // Mit Kartenzeile als Mitglied; ohne (oder mit der eines fremden Servers) ohne Ausweis an unseren Server.
        Line own = Line.parse(ShareConfig.line);
        Line line = official(own) ? own : null;
        sending = true;
        result.accept(Component.translatable(TEXT + "sending"));
        Minecraft mc = Minecraft.getInstance();
        post(line == null ? OPEN : line.action("fehlerbericht"), line == null ? null : line.key(), data).thenAccept(status -> mc.execute(() -> {
            sending = false;
            if (status == 201 || status == 429) nextReport = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            if (status == 201) sent.run();
            result.accept(switch (status) {
                case 201 -> message("sent", true);
                case 401 -> message("no_line", false);
                case 429 -> message("wait", false);
                default -> message("failed", false);
            });
        }));
    }

    private static String adminKey() {
        String key = System.getenv("MILOSMAP_ADMIN_KEY");
        return key != null ? key : System.getenv("HRMP_ADMIN_KEY"); // so hieß sie vor Milo’s Map
    }

    /** Whether this game carries the separate admin key; only then the lobby command is even suggested. */
    public static boolean adminAvailable() {
        String key = adminKey();
        return key != null && key.matches("[A-Za-z0-9_-]{32,512}");
    }

    public static void setLobby(String map) {
        Line line = Line.parse(ShareConfig.line);
        if (!official(line) || map != null && !map.matches("[a-z0-9]{1,24}")) {
            chat(message("no_line", false));
            return;
        }
        if (!adminAvailable()) {
            chat(message("admin", false));
            return;
        }
        String key = adminKey();
        String address = ShareClient.currentServer(), world = ShareClient.currentWorld();
        Minecraft mc = Minecraft.getInstance();
        if (address == null || world == null || mc.level.dimension() == net.minecraft.world.level.Level.NETHER
                || mc.level.dimension() == net.minecraft.world.level.Level.END) {
            chat(message("no_world", false));
            return;
        }
        JsonObject data = new JsonObject();
        data.addProperty("adresse", address);
        data.addProperty("kennung", world);
        var connection = mc.getConnection();
        post(line.forMap(map).action("lobby"), key, data).thenAccept(status -> mc.execute(() -> {
            if (mc.getConnection() != connection) return;
            if (status == 200) ShareClient.reloadMaps();
            chat(switch (status) {
                case 200 -> message("lobby_set", true);
                case 400 -> message("no_world", false);
                case 401 -> message("admin", false);
                default -> message("failed", false);
            });
        }));
    }

    private static boolean official(Line line) {
        return line != null && line.host().equals(HOST) && line.socket().getScheme().equals("wss");
    }

    private static CompletableFuture<Integer> post(java.net.URI to, String key, JsonObject data) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(to).timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json");
            if (key != null) builder.header("Authorization", "Bearer " + key);
            HttpRequest request = builder.POST(HttpRequest.BodyPublishers.ofString(data.toString())).build();
            return HTTP.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                    .handle((response, error) -> response == null ? 0 : response.statusCode());
        } catch (IllegalArgumentException e) {
            return CompletableFuture.completedFuture(401);
        }
    }

    private static Component message(String name, boolean success) {
        return Component.translatable(TEXT + name).withStyle(success ? ChatFormatting.GREEN : ChatFormatting.RED);
    }

    public static void chat(Component message) {
        var player = Minecraft.getInstance().player;
        if (player != null) player.sendSystemMessage(Component.translatable("milos_map.share.chat", message));
    }
}
