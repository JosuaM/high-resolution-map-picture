package io.github.josuam.highresmap.waypoints;

import io.github.josuam.highresmap.feature.Cached;
import static io.github.josuam.highresmap.commands.Cmd.literal;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.MapMenu;
import io.github.josuam.highresmap.feature.MapPoint;
import io.github.josuam.highresmap.feature.MapView;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Wegpunkte samt Xaero: die Ebene auf der Karte, das Rechtsklick-Menü, {@code /map waypoints} und {@code /map coords}. Die
 * Daten kommen als Objekte des Kartenservers über die Verbindung des Teilens; wer etwas sehen und ändern darf, entscheidet
 * der Server. Nach Xaero kommt nur, was jemand holt ({@link XaeroSync}).
 */
public final class Waypoints implements Feature {
    /** Wie nah am Marker ein Klick diesen Punkt meint, in Bildpunkten. */
    private static final int NEAR = 6;

    private static XaeroState state;
    private static Minimap minimap = new XaeroMinimap();
    /** Was zuletzt abgeglichen wurde: Stand der Objekte und Xaeros Welt. */
    private static String synced = "";
    private static int ticks;
    /** Der Punkt, der gerade verschoben wird. */
    private static String moving;
    /** Vom Menü für den Reiter: diesen Punkt bearbeiten oder an dieser Stelle einen neuen anlegen. */
    static Edit pending;

    /** {@code point} {@code null}: ein neuer Punkt an ({@code x}, {@code z}). */
    record Edit(Points.Point point, String dimension, int x, int z) {}

    // ----- Daten -------------------------------------------------------------------------------------------------------------

    static boolean connected() {
        return Members.role() != null;
    }

    static boolean team() {
        String role = Members.role();
        return "besitzer".equals(role) || "team".equals(role);
    }

    static boolean shown() {
        return !"off".equals(Settings.option("waypoints", "on"));
    }

    /** Wegpunkte auch im Spiel selbst markieren; von Haus aus an. */
    static boolean inWorld() {
        return !"off".equals(Settings.option("waypoints.world", "on"));
    }

    /** Das Set, dessen Punkte in der Welt stehen; {@code null}: alle. Ein gelöschtes Set gilt wie keines. */
    public static String activeSet() {
        String id = Settings.option("waypoints.active", null);
        return id != null && group(id) != null ? id : null;
    }

    public static void setActiveSet(String id) {
        Settings.setOption("waypoints.active", id);
    }

    private static final Cached<List<Points.Group>> GROUPS = new Cached<>();
    private static final Cached<List<Points.Point>> POINTS = new Cached<>();

    static List<Points.Group> groups() {
        if (!connected()) return List.of();
        return GROUPS.get(() -> Points.groups(Members.objects().of("waypoint_set"), Members.world()), Members.objects().revision(), Members.world());
    }

    static List<Points.Point> points() {
        if (!connected()) return List.of();
        return POINTS.get(() -> Points.points(Members.objects().of("waypoint"), groups()), Members.objects().revision(), Members.world());
    }

    static Points.Point point(String id) {
        return points().stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
    }

    static Points.Group group(String id) {
        return groups().stream().filter(g -> g.id().equals(id)).findFirst().orElse(null);
    }

    /** Die Dimension, in der man steht, wie der Kartenserver sie nennt. */
    static String dimension() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? null : Points.dimensionOf(MapStore.folderName(mc.level.dimension().identifier().toString()));
    }

    // ----- Xaero -------------------------------------------------------------------------------------------------------------

    public static Minimap minimap() {
        return minimap;
    }

    /** Für den Spieltest: eine Nachbildung statt Xaero; {@code null} stellt Xaero wieder her. */
    public static void useMinimap(Minimap other) {
        minimap = other == null ? new XaeroMinimap() : other;
        state = null;
        synced = "";
    }

    private static Path file() {
        return HighResMapClient.dataRoot().resolve("waypoints-xaero.json");
    }

    static XaeroState state() {
        if (state == null) state = XaeroState.load(file());
        return state;
    }

    private static void keep() {
        try {
            Files.createDirectories(HighResMapClient.dataRoot());
            state().save(file());
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Cannot remember the waypoints in Xaero: {}", e.toString());
        }
    }

    /** Unter diesem Namen merkt sich der Zustand Karte und Welt; {@code null} ohne Verbindung. */
    private static String scope() {
        Members.Access access = Members.access();
        return access == null || !connected() ? null : access.map() + "/" + (Members.world() == null ? "" : Members.world());
    }

    /** Ein ganzes Set holen. */
    static void fetch(Points.Group group, boolean reset) {
        String scope = scope();
        if (scope == null) return;
        if (minimap.world() == null) {
            say(Component.translatable("hrmp_waypoints.no_xaero"));
            return;
        }
        List<Points.Point> all = points();
        long count = all.stream().filter(p -> p.group().equals(group.id())).count();
        XaeroSync.Result result = new XaeroSync(state(), minimap).fetch(scope, group, all, dimension(), reset);
        keep();
        say(Component.translatable("hrmp_waypoints.fetched", group.name(), count, result.added(), result.changed()));
        say(question("set", group.id()));
    }

    /** „In Xaero“ für einen einzelnen Punkt: fragt, in welches Set. */
    static void ask(Points.Point point) {
        if (minimap.world() == null) {
            say(Component.translatable("hrmp_waypoints.no_xaero"));
            return;
        }
        MutableComponent line = Component.translatable("hrmp_waypoints.which_set", point.title());
        for (String set : xaeroSets()) {
            line.append(" ").append(button("[" + Component.translatable(set).getString() + "]", "/map wp put " + point.id() + " " + set));
        }
        say(line);
    }

    /** Die Sets in Xaero, das zuletzt benutzte zuerst. */
    static List<String> xaeroSets() {
        List<String> sets = new ArrayList<>(minimap.sets());
        String last = state().lastSet;
        if (last != null && sets.remove(last)) sets.add(0, last);
        return sets;
    }

    /** Was in dieser Welt schon geholt wurde; {@code null} ohne Verbindung. */
    static XaeroState.Scope fetched() {
        String scope = scope();
        return scope == null ? null : state().scope(scope);
    }

    static void put(String id, String set) {
        String scope = scope();
        Points.Point point = point(id);
        if (scope == null || point == null || minimap.world() == null) return;
        String dimension = dimension();
        XaeroSync.Result result = new XaeroSync(state(), minimap).put(scope, point, set, dimension);
        state().lastSet = set;
        keep();
        XaeroState.Entry entry = state().scope(scope).points.get(id);
        boolean entered = entry != null && entry.sides.get(dimension) != null && entry.sides.get(dimension).world != null;
        say(Component.translatable(entered || result.added() > 0 ? "hrmp_waypoints.put" : "hrmp_waypoints.put_later", point.title(), set));
        say(question("point", id));
    }

    private static Component question(String kind, String id) {
        return Component.translatable("hrmp_waypoints.live." + kind)
                .append(" ").append(button(Component.translatable("hrmp_waypoints.yes").getString(), "/map wp live " + kind + " " + id + " on"))
                .append(" ").append(button(Component.translatable("hrmp_waypoints.no").getString(), "/map wp live " + kind + " " + id + " off"));
    }

    static void live(String kind, String id, boolean on) {
        String scope = scope();
        if (scope == null) return;
        XaeroSync sync = new XaeroSync(state(), minimap);
        if ("set".equals(kind)) sync.liveGroup(scope, id, on);
        else sync.livePoint(scope, id, on);
        keep();
        synced = "";
        say(Component.translatable(on ? "hrmp_waypoints.live.on" : "hrmp_waypoints.live.off"));
    }

    @Override
    public void tick(Minecraft mc) {
        if (++ticks % 20 != 0) return;
        String scope = scope();
        if (scope == null || mc.level == null) {
            synced = "";
            return;
        }
        if (state().empty(scope)) return;
        String world = minimap.world();
        boolean complete = Members.objects().complete();
        String now = scope + "|" + world + "|" + Members.objects().revision() + "|" + complete;
        if (world == null || now.equals(synced)) return;
        synced = now;
        XaeroSync.Result result = new XaeroSync(state(), minimap).update(scope, groups(), points(), dimension(), complete);
        keep();
        if (result.changed() + result.removed() > 0) say(Component.translatable("hrmp_waypoints.updated", result.changed() + result.removed()));
    }

    @Override
    public void hud(GuiGraphicsExtractor g) {
        WorldMarkers.draw(g);
    }

    @Override
    public void settings(SidePanel panel) {
        panel.toggle("wp_world", "hrmp_waypoints.in_world", Waypoints::inWorld,
                () -> Settings.setOption("waypoints.world", inWorld() ? "off" : null), "hrmp_waypoints.in_world_tip");
        panel.toggle("deaths_world", "hrmp_waypoints.deaths_world", () -> Settings.deathsInWorld, () -> {
            Settings.deathsInWorld = !Settings.deathsInWorld;
            Settings.save();
        });
    }

    @Override
    public void disconnected() {
        synced = "";
        moving = null;
        pending = null;
    }

    // ----- Ändern ------------------------------------------------------------------------------------------------------------

    /** Schickt eine Änderung; bei Erfolg steht sie sofort hier, sonst sagt der Chat, warum nicht. */
    /** Die letzte Ablehnung; der Reiter zeigt sie, denn den Chat sieht man bei offener Karte nicht. */
    static Component error;

    static void send(JsonObject request, Consumer<JsonObject> done) {
        error = null;
        var answer = ShareClient.object(request);
        if (answer == null) {
            error = Component.translatable("hrmp_waypoints.error.nicht_verbunden");
            say(error);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        answer.whenComplete((result, failure) -> mc.execute(() -> {
            if (result == null || !result.has("ok") || !result.get("ok").getAsBoolean()) {
                String code = result != null && result.has("fehler") ? result.get("fehler").getAsString() : "nicht_verbunden";
                if (result != null && result.has("hinweis")) code += " (" + io.github.josuam.highresmap.feature.Text.plain(result.get("hinweis").getAsString(), 80) + ")";
                if (result != null && result.has("aktuellesObjekt") && result.get("aktuellesObjekt").isJsonObject()) {
                    apply(result.getAsJsonObject("aktuellesObjekt"));
                }
                String key = List.of("konflikt", "limit", "rate", "kein_recht", "nicht_gefunden", "nicht_verbunden").contains(code) ? code : "other";
                Waypoints.error = Component.translatable("hrmp_waypoints.error." + key, code);
                say(Waypoints.error.copy().withStyle(ChatFormatting.RED));
                return;
            }
            if ("loeschen".equals(request.get("aktion").getAsString())) {
                JsonObject gone = new JsonObject();
                gone.addProperty("objektId", request.get("objektId").getAsString());
                gone.addProperty("geloescht", true);
                Members.objects().event(gone);
            } else if (result.has("objekt") && result.get("objekt").isJsonObject()) {
                apply(result.getAsJsonObject("objekt"));
            }
            if (done != null) done.accept(result);
        }));
    }

    private static void apply(JsonObject object) {
        if (!object.has("id")) return;
        JsonObject event = new JsonObject();
        event.addProperty("objektId", object.get("id").getAsString());
        event.add("objekt", object);
        Members.objects().event(event);
    }

    static void startMoving(String id) {
        moving = id;
    }

    // ----- Karte -------------------------------------------------------------------------------------------------------------

    /** Der Punkt, dessen Marker an dieser Stelle des Schirms liegt. */
    private static Points.Point at(MapView view, double x, double y) {
        String dimension = Points.dimensionOf(view.layer());
        if (dimension == null || !shown()) return null;
        Points.Point near = null;
        double best = NEAR + 0.5;
        for (Points.Point point : points()) {
            Points.Pos pos = point.at(dimension);
            if (pos == null) continue;
            double away = Math.max(Math.abs(view.screenX(pos.x() + 0.5) - x), Math.abs(view.screenZ(pos.z() + 0.5) - y));
            if (away < best) {
                best = away;
                near = point;
            }
        }
        return near;
    }

    @Override
    public void draw(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        String dimension = Points.dimensionOf(view.layer());
        if (dimension == null || !shown() || !connected()) return;
        Points.Point hovered = at(view, mouseX, mouseY);
        for (Points.Point point : points()) {
            Points.Pos pos = point.at(dimension);
            if (pos == null) continue;
            int x = (int) Math.round(view.screenX(pos.x() + 0.5)), y = (int) Math.round(view.screenZ(pos.z() + 0.5));
            if (x < -60 || y < -10 || x > view.width() + 60 || y > view.height() + 10) continue;
            boolean marked = hovered != null && point.id().equals(hovered.id()) || point.id().equals(moving);
            g.fill(x - 3, y - 3, x + 3, y + 3, marked ? GuiStyle.WHITE : 0xFF101010);
            g.fill(x - 2, y - 2, x + 2, y + 2, 0xFF000000 | Colors.rgb(Colors.of(point.color())));
            if (marked) {
                int w = view.font().width(point.title());
                g.fill(x - w / 2 - 2, y + 6, x + w / 2 + 2, y + 17, 0xB0000000);
                g.text(view.font(), point.title(), x - w / 2, y + 8, GuiStyle.WHITE);
            }
        }
    }

    @Override
    public void drawOver(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        Points.Point point = moving == null ? null : point(moving);
        if (point == null) return;
        String words = Component.translatable("hrmp_waypoints.moving", point.title()).getString();
        int w = view.font().width(words) + 10, x = (view.width() - w) / 2;
        g.fill(x, 28, x + w, 42, 0xC0000000);
        g.text(view.font(), words, x + 5, 31, 0xFFFFD060);
    }

    @Override
    public boolean mousePressed(MapView view, MouseButtonEvent event) {
        if (moving == null || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
        Points.Point point = point(moving);
        String dimension = Points.dimensionOf(view.layer());
        moving = null;
        if (point == null || dimension == null) return false;
        GuiStyle.clickSound();
        Points.Pos old = point.at(dimension);
        Points.Pos pos = new Points.Pos((int) Math.floor(view.blockX(event.x())), old == null ? null : old.y(), (int) Math.floor(view.blockZ(event.y())));
        send(Points.change("waypoint", point.id(), point.rev(), Points.moved(point, dimension, pos)), null);
        return true;
    }

    @Override
    public boolean keyPressed(MapView view, KeyEvent event) {
        if (moving == null || event.key() != InputConstants.KEY_ESCAPE) return false;
        moving = null;
        return true;
    }

    @Override
    public void menu(MapMenu menu, MapPoint at, MapView view) {
        String dimension = Points.dimensionOf(at.layer());
        if (dimension == null || at.dragged() || !connected()) return;
        Points.Point point = at(view, at.screenX(), at.screenY());
        if (point == null) {
            if (team()) menu.add("wp_here", Component.translatable("hrmp_waypoints.menu.here"), () -> {
                pending = new Edit(null, dimension, at.blockX(), at.blockZ());
                view.open("waypoints");
                view.rebuild();
            });
            return;
        }
        Points.Pos pos = point.at(dimension);
        if (minimap.world() != null) menu.add("wp_xaero", Component.translatable("hrmp_waypoints.menu.xaero"), () -> ask(point));
        menu.add("copy", Component.translatable("high_resolution_map_picture.menu.copy"),
                () -> Minecraft.getInstance().keyboardHandler.setClipboard(words(pos)));
        if (!team()) return;
        menu.add("wp_edit", Component.translatable("hrmp_waypoints.menu.edit"), () -> {
            pending = new Edit(point, dimension, pos.x(), pos.z());
            view.open("waypoints");
            view.rebuild();
        });
        menu.add("wp_move", Component.translatable("hrmp_waypoints.menu.move"), () -> startMoving(point.id()));
        if (!Points.END.equals(dimension)) {
            menu.add("wp_couple", Component.translatable(point.coupled() ? "hrmp_waypoints.menu.decouple" : "hrmp_waypoints.menu.couple"),
                    () -> send(Points.change("waypoint", point.id(), point.rev(),
                            point.coupled() ? Points.decoupled(point) : Points.coupled(point, dimension)), null));
        }
        menu.danger("wp_delete", Component.translatable("hrmp_waypoints.menu.delete"), () -> {
            pending = new Edit(point, dimension, pos.x(), pos.z());
            view.open("waypoints");
            view.rebuild();
        });
    }

    // ----- Chat und Befehle --------------------------------------------------------------------------------------------------

    static String words(Points.Pos pos) {
        return pos.x() + (pos.y() == null ? " " : " " + pos.y() + " ") + pos.z();
    }

    private static MutableComponent button(String label, String command) {
        return Component.literal(label).withStyle(style -> style.withColor(ChatFormatting.AQUA).withClickEvent(new ClickEvent.RunCommand(command)));
    }

    private static void say(Component message) {
        HighResMapClient.chat(HighResMapClient.prefixed(message));
    }

    /** Eine Zeile je Punkt: Set, Name, Stelle, „Kopieren“ und mit Xaero „In Xaero“. */
    private static void line(Points.Group group, Points.Point point) {
        String dimension = dimension();
        Points.Pos pos = point.at(dimension);
        String shownIn = dimension;
        if (pos == null) {
            var first = point.all().entrySet().stream().findFirst().orElse(null);
            if (first == null) return;
            shownIn = first.getKey();
            pos = first.getValue();
        }
        String copy = words(pos);
        MutableComponent line = Component.literal(group.name() + " › " + point.title() + "  ").append(Component.literal(copy).withStyle(ChatFormatting.GRAY));
        if (shownIn != null && !shownIn.equals(dimension)) line.append(" (").append(Component.translatable("hrmp_waypoints.dim." + shownIn)).append(")");
        line.append(" ").append(Component.literal("[" + Component.translatable("hrmp_waypoints.copy").getString() + "]")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA).withClickEvent(new ClickEvent.CopyToClipboard(copy))));
        if (minimap.world() != null) {
            line.append(" ").append(button("[" + Component.translatable("hrmp_waypoints.menu.xaero").getString() + "]", "/map wp xaero " + point.id()));
        }
        say(line);
    }

    private static boolean ready() {
        if (!connected()) say(Component.translatable("hrmp_waypoints.not_connected"));
        else if (groups().isEmpty()) say(Component.translatable("hrmp_waypoints.empty"));
        else return true;
        return false;
    }

    /** {@code /map waypoints [<Set> [reset]]}. */
    private static void waypoints(String words) {
        if (!ready()) return;
        boolean reset = words.endsWith(" reset");
        String name = reset ? words.substring(0, words.length() - " reset".length()).trim() : words;
        List<Points.Group> groups = groups();
        Points.Group group = groups.stream().filter(g -> g.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        if (group != null) {
            fetch(group, reset);
            return;
        }
        if (!name.isEmpty()) say(Component.translatable("hrmp_waypoints.unknown_set", name));
        MutableComponent line = Component.translatable("hrmp_waypoints.sets");
        for (Points.Group g : groups) line.append(" ").append(button("[" + g.name() + "]", "/map waypoints " + g.name()));
        say(line);
    }

    /** {@code /map coords [<Set>] [<Name>]}. */
    private static void coords(String words) {
        if (!ready()) return;
        List<Points.Group> groups = groups();
        List<Points.Point> points = points();
        String wanted = words.toLowerCase(java.util.Locale.ROOT);
        int printed = 0, left = 0;
        for (Points.Group group : groups) {
            String set = group.name().toLowerCase(java.util.Locale.ROOT);
            for (Points.Point point : points) {
                if (!point.group().equals(group.id())) continue;
                String name = point.title().toLowerCase(java.util.Locale.ROOT);
                if (!wanted.isEmpty() && !wanted.equals(set) && !wanted.equals(set + " " + name) && !wanted.equals(name)) continue;
                if (printed < 30) {
                    line(group, point);
                    printed++;
                } else left++;
            }
        }
        if (left > 0) say(Component.translatable("hrmp_waypoints.more", left));
        if (printed == 0) say(Component.translatable("hrmp_waypoints.unknown_point", words));
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggest(SuggestionsBuilder builder) {
        String typed = builder.getRemaining().toLowerCase(java.util.Locale.ROOT);
        for (Points.Group group : groups()) if (group.name().toLowerCase(java.util.Locale.ROOT).startsWith(typed)) builder.suggest(group.name());
        return builder.buildFuture();
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> named(String word, Consumer<String> run) {
        return literal(word).executes(ctx -> {
            run.accept("");
            return 1;
        }).then(ClientCommands.argument("name", StringArgumentType.greedyString())
                .suggests((ctx, builder) -> suggest(builder))
                .executes(ctx -> {
                    run.accept(StringArgumentType.getString(ctx, "name").trim());
                    return 1;
                }));
    }

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(named("waypoints", Waypoints::waypoints));
        map.then(named("coords", Waypoints::coords));
        // Nur zum Anklicken im Chat.
        map.then(literal("wp")
                .then(literal("xaero").then(ClientCommands.argument("point", StringArgumentType.word()).executes(ctx -> {
                    Points.Point point = point(StringArgumentType.getString(ctx, "point"));
                    if (point != null) ask(point);
                    return 1;
                })))
                .then(literal("put").then(ClientCommands.argument("point", StringArgumentType.word())
                        .then(ClientCommands.argument("set", StringArgumentType.greedyString()).executes(ctx -> {
                            put(StringArgumentType.getString(ctx, "point"), StringArgumentType.getString(ctx, "set"));
                            return 1;
                        }))))
                .then(literal("live").then(ClientCommands.argument("kind", StringArgumentType.word())
                        .then(ClientCommands.argument("id", StringArgumentType.word())
                                .then(literal("on").executes(ctx -> {
                                    live(StringArgumentType.getString(ctx, "kind"), StringArgumentType.getString(ctx, "id"), true);
                                    return 1;
                                }))
                                .then(literal("off").executes(ctx -> {
                                    live(StringArgumentType.getString(ctx, "kind"), StringArgumentType.getString(ctx, "id"), false);
                                    return 1;
                                }))))));
    }

    @Override
    public void help(MutableComponent text) {
        text.append("\n").append(Component.translatable("hrmp_waypoints.help"));
    }
}
