package io.github.josuam.highresmap.stats;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.Features;
import io.github.josuam.highresmap.feature.MapMenu;
import io.github.josuam.highresmap.feature.MapPoint;
import io.github.josuam.highresmap.feature.MapView;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Die Clan-Stats ({@code /mapstats}). Gezählt und hochgeladen wird nur auf CastCrafter, nur für Mitglieder der Insel und erst
 * nach ihrem Ja. Alles geht an den Stats-Server des Clans; an den Minecraft-Server geht <b>nichts</b>: Die Mod gibt dort
 * keinen Befehl ein und öffnet nichts. {@code /playtime} liest sie nur mit, wenn der Spieler es selbst eingibt.
 */
public final class StatsFeature implements Feature {
    private static final int FIVE_MINUTES = 6000, GREET_AFTER = 160, PLAYTIME_TICKS = 100;
    static final int MOST_WATCHED = 6;
    private static StatsFeature instance;

    private final StatsApi api = new StatsApi();
    private final Counts counts = new Counts(UUID.randomUUID().toString().replace("-", "").substring(0, 12));
    private final Counter counter = new Counter(counts, this::counting);
    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hrmp-stats");
        t.setDaemon(true);
        return t;
    });
    /** Gespeichert: je Konto die Antwort und die beobachteten Werte, dazu was noch nicht hochgeladen ist. */
    private JsonObject saved = new JsonObject();
    private boolean loaded, onServer, greeted, asked, reminded;
    private volatile String consent = "";
    private int joined, ticks, playtimeUntil = -1, commandAt = -1;
    private final List<String> chat = new ArrayList<>();
    private JsonObject playtime;

    public StatsFeature() {
        instance = this;
    }

    static StatsFeature get() { return instance; }

    // ---------- Einhängen ----------
    @Override
    public void init() {
        counter.init();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(root()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> leave());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (loaded) save();
        });
        // Nur zuhören: Was der Spieler selbst eingibt und was der Server darauf antwortet.
        ClientSendMessageEvents.COMMAND.register(command -> {
            String[] words = command.trim().toLowerCase(Locale.ROOT).split("\\s+");
            Minecraft mc = Minecraft.getInstance();
            if (words[0].equals("playtime") && (words.length == 1 || mc.player != null && words[1].equals(mc.player.getName().getString().toLowerCase(Locale.ROOT)))) {
                chat.clear();
                commandAt = ticks;
                playtimeUntil = ticks + PLAYTIME_TICKS;
            }
        });
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay && ticks <= playtimeUntil && chat.size() < 30) chat.add(message.getString());
        });
    }

    /** Alles Unbekannte beantwortet die Mod selbst, sonst gäbe das Spiel es an den Server weiter. */
    private LiteralArgumentBuilder<FabricClientCommandSource> root() {
        return ClientCommands.literal("mapstats").executes(ctx -> open())
                .then(word("ja", () -> answer(true)))
                .then(word("nein", () -> answer(false)))
                .then(ClientCommands.argument("sonst", StringArgumentType.greedyString()).executes(ctx -> help0()));
    }

    private LiteralArgumentBuilder<FabricClientCommandSource> word(String name, Runnable run) {
        return ClientCommands.literal(name).executes(ctx -> {
            run.run();
            return 1;
        }).then(ClientCommands.argument("sonst", StringArgumentType.greedyString()).executes(ctx -> help0()));
    }

    private int help0() {
        say(Component.translatable("hrmp_stats.help"));
        return 1;
    }

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(ClientCommands.literal("stats").executes(ctx -> open()));
    }

    @Override
    public void help(MutableComponent text) {
        text.append("\n").append(Component.translatable("hrmp_stats.help"));
    }

    @Override
    public void menu(MapMenu menu, MapPoint at, MapView view) {
        // Nur dort, wo es die Stats gibt: auf CastCrafter oder wenn man schon mitmacht.
        if (onServer || consent.equals("ja")) menu.add("stats", Component.translatable("hrmp_stats.menu"), this::open);
    }

    int open() {
        // Einen Tick später: sonst schließt der Chat, der den Befehl geschickt hat, den neuen Schirm gleich wieder.
        Minecraft mc = Minecraft.getInstance();
        mc.schedule(() -> {
            load();
            Screen parent = mc.gui.screen();
            mc.setScreenAndShow(new StatsScreen(parent instanceof net.minecraft.client.gui.screens.ChatScreen ? null : parent));
        });
        return 1;
    }

    // ---------- Ablauf ----------
    static boolean castCrafter(String address) {
        String host = address.toLowerCase(Locale.ROOT).replaceAll(":\\d+$", "").replaceAll("\\.$", "");
        return host.equals("castcrafter.de") || host.endsWith(".castcrafter.de");
    }

    private boolean counting() {
        return Settings.enabled && onServer && consent.equals("ja");
    }

    String consent() { return consent; }

    @Override
    public void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null) return;
        load();
        ticks++;
        var server = mc.getCurrentServer();
        onServer = server != null && castCrafter(server.ip) || System.getProperty("hrmp.statsUrl") != null && System.getProperty("hrmp.test") != null;
        if (!onServer) return;
        if (!greeted && ++joined > GREET_AFTER) {
            greeted = true;
            greet();
        }
        if (playtimeUntil >= 0 && ticks > playtimeUntil) readPlaytime();
        if (!counting()) return;
        counter.tick(mc);
        if (ticks % FIVE_MINUTES == 0) {
            upload();
            watch();
        }
    }

    private void leave() {
        if (loaded && consent.equals("ja") && onServer) upload();
        if (loaded) save();
        counter.reset();
        greeted = false;
        onServer = false;
        joined = 0;
        playtimeUntil = -1;
    }

    /** Ist der Spieler Mitglied, und hat er schon geantwortet? Wer Nein gesagt hat, löst keine Anfrage mehr aus. */
    private void greet() {
        if (consent.equals("nein")) return;
        String uuid = Minecraft.getInstance().getUser().getProfileId().toString().replace("-", "");
        task(() -> {
            if (!api.member(uuid)) return;
            api.login();
            Minecraft.getInstance().execute(() -> {
                String server = api.consent();
                if (server.equals("offen")) {
                    consent = "";
                    ask();
                } else {
                    store(server);
                    if (server.equals("ja")) {
                        upload();
                        watch();
                        remindPlaytime();
                    }
                }
            });
        }, null);
    }

    private void ask() {
        if (asked) return;
        asked = true;
        say(Component.translatable("hrmp_stats.ask").append(" ")
                .append(button("hrmp_stats.yes", "/mapstats ja", ChatFormatting.GREEN)).append(" ")
                .append(button("hrmp_stats.no", "/mapstats nein", ChatFormatting.RED)));
    }

    private static MutableComponent button(String key, String command, ChatFormatting color) {
        return Component.literal("[").append(Component.translatable(key)).append("]")
                .withStyle(style -> style.withColor(color).withUnderlined(true).withClickEvent(new ClickEvent.RunCommand(command)));
    }

    void answer(boolean yes) {
        load();
        task(() -> {
            JsonObject body = new JsonObject();
            body.addProperty("ja", yes);
            api.post("/zustimmen", body);
            Minecraft.getInstance().execute(() -> {
                store(yes ? "ja" : "nein");
                if (!yes) counts.clear();
                counter.reset();
                say(Component.translatable(yes ? "hrmp_stats.thanks" : "hrmp_stats.declined"));
                if (yes) remindPlaytime();
                if (Minecraft.getInstance().gui.screen() instanceof StatsScreen screen) screen.reload();
            });
        }, failure -> say(Component.translatable(failure.code == 403 ? "hrmp_stats.no_member" : "hrmp_stats.unreachable").withStyle(ChatFormatting.RED)));
    }

    private void remindPlaytime() {
        long last = mine().has("playtimeAt") ? mine().get("playtimeAt").getAsLong() : 0;
        if (reminded || System.currentTimeMillis() - last < 7 * 86_400_000L) return;
        reminded = true;
        say(Component.translatable("hrmp_stats.remind_playtime"));
    }

    private void readPlaytime() {
        playtimeUntil = -1;
        Playtime.Reading reading = Playtime.read(chat);
        chat.clear();
        if (reading == null || !consent.equals("ja")) return;
        playtime = new JsonObject();
        playtime.addProperty("sek", reading.seconds());
        playtime.addProperty("text", reading.line().substring(0, Math.min(200, reading.line().length())));
        mine().addProperty("playtimeAt", System.currentTimeMillis());
        say(Component.translatable("hrmp_stats.playtime_read"));
        upload();
    }

    /** Alles Geänderte hochladen. */
    void upload() {
        List<Counts.Upload> uploads = new ArrayList<>(counts.pending());
        JsonObject time = playtime;
        playtime = null;
        if (uploads.isEmpty() && time != null) {
            JsonObject body = new JsonObject();
            body.addProperty("lauf", "playtime0");
            body.add("eimer", new JsonArray());
            uploads.add(new Counts.Upload("playtime0", body, java.util.Map.of()));
        }
        if (uploads.isEmpty()) return;
        if (time != null) uploads.get(0).body().add("playtime", time);
        task(() -> {
            for (Counts.Upload upload : uploads) {
                api.post("/hochladen", upload.body());
                counts.sent(upload, System.currentTimeMillis());
            }
        }, failure -> {
            // Bleibt liegen und geht beim nächsten Mal mit.
            if (time != null && playtime == null) playtime = time;
        });
    }

    // ---------- Rang-Meldungen ----------
    List<String> watched() {
        List<String> keys = new ArrayList<>();
        if (mine().has("watches")) mine().getAsJsonArray("watches").forEach(e -> keys.add(e.getAsString()));
        return keys;
    }

    void toggleWatch(String key) {
        List<String> keys = watched();
        if (!keys.remove(key) && keys.size() < MOST_WATCHED) keys.add(key);
        JsonArray list = new JsonArray();
        keys.forEach(list::add);
        mine().add("watches", list);
        save();
        watch();
    }

    void watch() {
        List<String> keys = watched();
        if (keys.isEmpty() || !consent.equals("ja")) return;
        StringBuilder path = new StringBuilder("/raenge?");
        for (String key : keys) path.append("w=").append(URLEncoder.encode(key, StandardCharsets.UTF_8)).append('&');
        String me = Minecraft.getInstance().getUser().getProfileId().toString().replace("-", "");
        fetch(path.toString(), answer -> compare(answer.getAsJsonObject("werte"), me), null);
    }

    private void compare(JsonObject lists, String me) {
        JsonObject before = mine().has("ranks") ? mine().getAsJsonObject("ranks") : new JsonObject();
        JsonObject now = new JsonObject();
        for (var entry : lists.entrySet()) {
            List<String> ids = new ArrayList<>(), names = new ArrayList<>(), old = new ArrayList<>();
            for (JsonElement row : entry.getValue().getAsJsonArray()) {
                ids.add(row.getAsJsonArray().get(0).getAsString());
                names.add(io.github.josuam.highresmap.feature.Text.plain(row.getAsJsonArray().get(1).getAsString(), 16));
            }
            if (before.has(entry.getKey())) before.getAsJsonArray(entry.getKey()).forEach(e -> old.add(e.getAsString()));
            int said = 0;
            for (Ranks.Change change : Ranks.changes(old, ids, names, me)) {
                if (++said > 3) break;
                say(Component.translatable(change.overtaken() ? "hrmp_stats.overtaken" : "hrmp_stats.climbed", change.other(),
                        Labels.of(entry.getKey()), change.place()).withStyle(change.overtaken() ? ChatFormatting.GOLD : ChatFormatting.GREEN));
            }
            JsonArray list = new JsonArray();
            ids.forEach(list::add);
            now.add(entry.getKey(), list);
        }
        mine().add("ranks", now);
        save();
    }

    // ---------- Netz ----------
    private interface Work {
        void run() throws IOException, InterruptedException;
    }

    private void task(Work work, Consumer<StatsApi.Failure> failed) {
        thread.execute(() -> {
            try {
                work.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException e) {
                HighResMapClient.LOG.info("Stats server: {}", e.getMessage());
                if (failed != null) {
                    StatsApi.Failure failure = e instanceof StatsApi.Failure f ? f : new StatsApi.Failure(0, "unreachable");
                    Minecraft.getInstance().execute(() -> failed.accept(failure));
                }
            }
        });
    }

    /** Holt etwas und gibt es auf dem Spielthread weiter. */
    void fetch(String path, Consumer<JsonObject> done, Consumer<StatsApi.Failure> failed) {
        task(() -> {
            JsonObject answer = api.get(path);
            Minecraft.getInstance().execute(() -> {
                try {
                    done.accept(answer);
                } catch (RuntimeException e) {
                    Features.failed(this, e);
                }
            });
        }, failed);
    }

    void send(String path, JsonObject body, Consumer<JsonObject> done, Consumer<StatsApi.Failure> failed) {
        task(() -> {
            JsonObject answer = api.post(path, body);
            Minecraft.getInstance().execute(() -> done.accept(answer));
        }, failed);
    }

    // ---------- Merken ----------
    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("hrmp-stats.json");
    }

    private JsonObject mine() {
        String uuid = Minecraft.getInstance().getUser().getProfileId().toString();
        if (!saved.has(uuid)) saved.add(uuid, new JsonObject());
        return saved.getAsJsonObject(uuid);
    }

    private void load() {
        if (loaded) return;
        loaded = true;
        try {
            if (Files.exists(file())) saved = JsonParser.parseString(Files.readString(file())).getAsJsonObject();
            consent = mine().has("consent") ? mine().get("consent").getAsString() : "";
            if (mine().has("pending")) counts.load(mine().getAsJsonObject("pending"));
        } catch (IOException | RuntimeException e) {
            HighResMapClient.LOG.warn("Could not read the stats file", e);
            saved = new JsonObject();
        }
    }

    private void store(String answer) {
        consent = answer;
        mine().addProperty("consent", answer);
        save();
    }

    private void save() {
        mine().add("pending", counts.save(System.currentTimeMillis()));
        try {
            Path part = file().resolveSibling("hrmp-stats.json.tmp");
            Files.createDirectories(part.getParent());
            Files.writeString(part, saved.toString());
            Files.move(part, file(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not save the stats file", e);
        }
    }

    private static void say(Component message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendSystemMessage(Component.translatable("hrmp_stats.chat", message));
    }
}
