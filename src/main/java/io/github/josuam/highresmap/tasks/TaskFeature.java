package io.github.josuam.highresmap.tasks;

import io.github.josuam.highresmap.feature.Cached;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.Icons;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.commands.Cmd;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.MapMenu;
import io.github.josuam.highresmap.feature.MapPoint;
import io.github.josuam.highresmap.feature.MapView;
import io.github.josuam.highresmap.feature.Requests;
import io.github.josuam.highresmap.inbox.Mail;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.core.Sender;
import io.github.josuam.highresmap.waypoints.Points;
import java.util.Optional;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.component.ResolvableProfile;

/**
 * Aufgaben, Event und Todespunkte: Ebene auf der Karte, angepinnte Liste im Spiel, Befehle und Chatzeilen. Die Liste am
 * Inventar steht in {@link InventoryList}, der Reiter in {@link TaskPanel}.
 */
public final class TaskFeature implements Feature {
    private static final String T = "hrmp_tasks.";
    private static final int PINNED_MOST = 5;
    static final int PINNED_WIDTH = 112;

    /** Die Aufgabe, die der Reiter aufgeklappt zeigt. */
    static String selected = "";
    /** Die Stelle für eine neue Aufgabe {x, y, z}; {@code null}: beim Spieler. */
    static int[] newPlace;
    static boolean wantsForm;

    private final Set<String> announced = new HashSet<>();
    private final Set<String> seenDeaths = new HashSet<>();
    private boolean loaded;
    private int ticks;

    // ----- Wer darf was ------------------------------------------------------------------------------------------------------

    static boolean member() {
        String role = Members.role();
        return "besitzer".equals(role) || "team".equals(role) || "mitglied".equals(role);
    }

    static boolean team() {
        return "besitzer".equals(Members.role()) || "team".equals(Members.role());
    }

    /** Anlegen und inhaltlich ändern. */
    static boolean helper() {
        return team() || member() && Members.helper();
    }

    static String me() {
        return Mail.key(Minecraft.getInstance().getUser().getProfileId().toString());
    }

    // ----- Einstellungen -----------------------------------------------------------------------------------------------------

    static boolean option(String key, boolean fallback) {
        return "on".equals(Settings.option(key, fallback ? "on" : "off"));
    }

    static void flip(String key, boolean fallback) {
        boolean now = !option(key, fallback);
        Settings.setOption(key, now == fallback ? null : now ? "on" : "off");
    }

    /** "off", "left", "right" oder "free". */
    static String pinned() {
        return Settings.option("tasksPinned", "off");
    }

    static void nextPinned() {
        String next = switch (pinned()) {
            case "off" -> "left";
            case "left" -> "right";
            case "right" -> "free";
            default -> null;
        };
        Settings.setOption("tasksPinned", next);
    }

    static double share(String key) {
        try {
            return Math.max(0, Math.min(1, Double.parseDouble(Settings.option(key, "0.5"))));
        } catch (NumberFormatException e) {
            return 0.5;
        }
    }

    // ----- Daten -------------------------------------------------------------------------------------------------------------

    private static final Cached<List<Tasks.Task>> TASKS = new Cached<>();

    static List<Tasks.Task> tasks() {
        return TASKS.get(() -> Tasks.list(Members.objects().of("task"), Members.world()), Members.objects().revision(), Members.world());
    }

    private static final Cached<Optional<Tasks.Event>> RUNNING = new Cached<>();
    private static final Cached<List<Tasks.Death>> DEATHS = new Cached<>();

    static Tasks.Event running() {
        return RUNNING.get(() -> Optional.ofNullable(Tasks.running(Members.objects().of("event"), Members.world())),
                Members.objects().revision(), Members.world()).orElse(null);
    }

    /** Die Todespunkte sammeln sich an; die Karte fragt sie in jedem Bild. */
    private static List<Tasks.Death> deaths() {
        return DEATHS.get(() -> Members.objects().of("death").stream().map(Tasks::death).filter(Objects::nonNull).toList(),
                Members.objects().revision());
    }

    static void claim(Tasks.Task task, Runnable done, java.util.function.Consumer<Component> failed) {
        String action = task.claimerId().equals(me()) && task.status().equals(Tasks.TAKEN) ? "freigeben" : "uebernehmen";
        Requests.send(Requests.request(action, "task", task.object()), answer -> done.run(), failed);
    }

    static void check(Tasks.Task task, Runnable done, java.util.function.Consumer<Component> failed) {
        JsonObject request = Requests.request("abhaken", "task", task.object());
        JsonObject data = new JsonObject();
        data.addProperty("erledigt", !task.status().equals(Tasks.DONE));
        request.add("daten", data);
        Requests.send(request, answer -> done.run(), failed);
    }

    static void say(Component words, ChatFormatting color) {
        HighResMapClient.chat(HighResMapClient.prefixed(words.copy().withStyle(color)));
    }

    static void head(GuiGraphicsExtractor g, String name, int x, int y, int size) {
        if (!name.isBlank()) PlayerFaceExtractor.extractRenderState(g, ResolvableProfile.createUnresolved(name), x, y, size);
    }

    // ----- Verbindung und Ereignisse -----------------------------------------------------------------------------------------

    @Override
    public void init() {
        InventoryList.register();
    }

    @Override
    public void tick(Minecraft mc) {
        if (++ticks % 20 != 0 || Members.role() == null || !Members.objects().complete()) return;
        Tasks.Event event = running();
        if (event != null && announced.add(event.id())) {
            say(Component.translatable(T + "event.running", event.name()), ChatFormatting.GOLD);
        }
        if (!loaded) {
            for (JsonObject o : Members.objects().of("death")) seenDeaths.add(o.get("id").getAsString());
            loaded = true;
        }
    }

    @Override
    public void connected(Sender.Welcome welcome) {
        loaded = false;
    }

    @Override
    public void disconnected() {
        announced.clear();
        seenDeaths.clear();
        loaded = false;
        selected = "";
    }

    @Override
    public void object(JsonObject event) {
        if (!loaded || !event.has("objekt") || !event.get("objekt").isJsonObject()) return;
        JsonObject object = event.getAsJsonObject("objekt");
        String type = object.has("typ") ? object.get("typ").getAsString() : "";
        if (type.equals("death")) {
            Tasks.Death death = Tasks.death(object);
            Tasks.Event running = running();
            // Nur im laufenden Event, und jeder Tod einmal.
            if (death != null && seenDeaths.add(death.id()) && running != null && Objects.equals(death.world(), Members.world())) {
                say(Component.translatable(T + "death.line", death.name(), death.x(), death.y(), death.z()), ChatFormatting.RED);
            }
        } else if (type.equals("notice") && team()) {
            // Der Server meldet Abgehaktes dem Team.
            JsonObject data = object.getAsJsonObject("daten");
            if (data != null && data.has("aktion") && "aufgaben_oeffnen".equals(data.get("aktion").getAsString())
                    && announced.add(object.get("id").getAsString() + "/" + object.get("rev").getAsInt())) {
                String who = data.has("text") ? io.github.josuam.highresmap.feature.Text.plain(data.get("text").getAsString(), 32) : "";
                String title = io.github.josuam.highresmap.feature.Text.plain(data.get("titel").getAsString(), 80);
                say(Component.literal(who.isBlank() ? title : title + " (" + who + ")"), ChatFormatting.GREEN);
            }
        }
    }

    // ----- Befehle und Einstellungen -----------------------------------------------------------------------------------------

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(Cmd.hidden("tasks", () -> Members.role() != null).executes(context -> {
            HighResMapClient.requestMap("tasks");
            return 1;
        }));
        map.then(Cmd.hidden("event", TaskFeature::team)
                .then(Cmd.literal("start").then(ClientCommands.argument("name", StringArgumentType.greedyString()).executes(context -> {
                    start(StringArgumentType.getString(context, "name"));
                    return 1;
                })))
                .then(Cmd.literal("stop").executes(context -> {
                    stop();
                    return 1;
                })));
    }

    private static void start(String name) {
        Integer world = Members.world();
        if (world == null) {
            say(Component.translatable(T + "event.no_world"), ChatFormatting.RED);
            return;
        }
        JsonObject request = Requests.request("anlegen", "event");
        JsonObject data = new JsonObject();
        data.addProperty("name", name);
        data.addProperty("welt", world);
        request.add("daten", data);
        Requests.send(request, answer -> {}, problem -> say(problem, ChatFormatting.RED));
    }

    private static void stop() {
        Tasks.Event event = running();
        if (event == null) {
            say(Component.translatable(T + "event.none"), ChatFormatting.YELLOW);
            return;
        }
        JsonObject request = Requests.request("aendern", "event", event.object());
        JsonObject data = new JsonObject();
        data.addProperty("zustand", "beendet");
        request.add("daten", data);
        Requests.send(request, answer -> say(Component.translatable(T + "event.stopped", event.name()), ChatFormatting.YELLOW),
                problem -> say(problem, ChatFormatting.RED));
    }

    @Override
    public void help(net.minecraft.network.chat.MutableComponent text) {
        text.append("\n").append(Component.translatable(T + "help"));
        if (team()) text.append("\n").append(Component.translatable(T + "help.event"));
    }

    @Override
    public void settings(SidePanel panel) {
        if (Members.role() == null) return;
        panel.toggle("tasks_layer", T + "set.layer", () -> option("taskLayer", true), () -> flip("taskLayer", true));
        panel.toggle("tasks_inventory", T + "set.inventory", () -> option("taskInventory", false), () -> flip("taskInventory", false));
        panel.button("tasks_pinned", "tasks", SidePanel.text(T + "set.pinned." + pinned()), () -> {
            nextPinned();
            panel.rebuild();
        });
        if (pinned().equals("free")) {
            panel.button("tasks_pin_move", null, T + "set.pin_move", () ->
                    Minecraft.getInstance().setScreenAndShow(new PinMoveScreen(panel.screen())));
        }
        if (member()) panel.toggle("tasks_deaths", T + "set.deaths", () -> option("deathLayer", true), () -> flip("deathLayer", true));
    }

    // ----- Karte -------------------------------------------------------------------------------------------------------------

    private static boolean shownHere(String dimension, Integer world, MapView view) {
        String shown = Points.dimensionOf(view.layer());
        return shown != null && shown.equals(dimension) && (world == null || Members.world() == null || Objects.equals(world, Members.world()));
    }

    private static boolean near(MapView view, int x, int z, double mouseX, double mouseY) {
        return Math.abs(view.screenX(x + 0.5) - mouseX) <= 7 && Math.abs(view.screenZ(z + 0.5) - mouseY) <= 7;
    }

    private Tasks.Task taskAt(MapView view, double x, double y) {
        if (Members.role() == null || !option("taskLayer", true)) return null;
        for (Tasks.Task t : tasks()) {
            if (t.status().equals(Tasks.DONE) || t.place() == null || !shownHere(t.dimension(), t.world(), view)) continue;
            if (near(view, t.place()[0], t.place()[1], x, y)) return t;
        }
        return null;
    }

    private Tasks.Death deathAt(MapView view, double x, double y) {
        if (!member() || !option("deathLayer", true)) return null;
        for (Tasks.Death d : deaths()) {
            if (shownHere(d.dimension(), d.world(), view) && near(view, d.x(), d.z(), x, y)) return d;
        }
        return null;
    }

    private static void marker(GuiGraphicsExtractor g, MapView view, int blockX, int blockZ, String symbol, boolean marked, int rim) {
        int x = (int) Math.round(view.screenX(blockX + 0.5)), y = (int) Math.round(view.screenZ(blockZ + 0.5));
        if (x < -10 || y < -10 || x > view.width() + 10 || y > view.height() + 10) return;
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(0.7f, 0.7f);
        g.fill(-8, -8, 8, 8, marked ? GuiStyle.WHITE : rim);
        g.fill(-7, -7, 7, 7, 0xFF202020);
        Icons.draw(g, symbol, -6, -6);
        g.pose().popMatrix();
    }

    @Override
    public void draw(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        if (Members.role() == null) return;
        Tasks.Death death = deathAt(view, mouseX, mouseY);
        if (member() && option("deathLayer", true)) {
            for (Tasks.Death d : deaths()) {
                if (shownHere(d.dimension(), d.world(), view)) {
                    marker(g, view, d.x(), d.z(), "skull", death != null && death.id().equals(d.id()), 0xFFB03030);
                }
            }
        }
        Tasks.Task hovered = taskAt(view, mouseX, mouseY);
        if (option("taskLayer", true)) {
            for (Tasks.Task t : tasks()) {
                if (t.status().equals(Tasks.DONE) || t.place() == null || !shownHere(t.dimension(), t.world(), view)) continue;
                marker(g, view, t.place()[0], t.place()[1], "tasks", hovered != null && hovered.id().equals(t.id()) || selected.equals(t.id()),
                        t.status().equals(Tasks.TAKEN) ? 0xFF3FA43F : 0xFFE0A030);
            }
        }
        String words = hovered != null ? hovered.title()
                : death != null ? death.name() + " · " + death.x() + " " + death.y() + " " + death.z() : null;
        if (words != null) GuiStyle.tooltip(g, view.font(), words, mouseX + 10, mouseY + 6, view.width(), view.height());
    }

    @Override
    public boolean mousePressed(MapView view, MouseButtonEvent event) {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
        Tasks.Task task = taskAt(view, event.x(), event.y());
        if (task == null) return false;
        GuiStyle.clickSound();
        selected = task.id();
        view.open("tasks");
        view.rebuild();
        return true;
    }

    @Override
    public void menu(MapMenu menu, MapPoint at, MapView view) {
        if (helper()) menu.add("task_here", Component.translatable(T + "menu.here"), () -> {
            Minecraft mc = Minecraft.getInstance();
            int y = mc.player == null ? 64 : mc.player.getBlockY();
            newPlace = new int[] {at.blockX(), y, at.blockZ()};
            wantsForm = true;
            view.open("tasks");
            view.rebuild();
        });
        Tasks.Death death = deathAt(view, at.screenX(), at.screenY());
        if (death != null && (team() || death.playerId().equals(me()))) {
            menu.danger("death_delete", Component.translatable(T + "menu.death_delete"), () ->
                    Requests.send(Requests.request("loeschen", "death", death.object()), answer -> {}, problem -> say(problem, ChatFormatting.RED)));
        }
    }

    // ----- Angepinnt ---------------------------------------------------------------------------------------------------------

    @Override
    public void hud(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        String side = pinned();
        if (side.equals("off") || Members.role() == null || mc.gui.screen() != null || open().isEmpty()) return;
        int height = pinnedHeight();
        int screenWidth = mc.getWindow().getGuiScaledWidth(), screenHeight = mc.getWindow().getGuiScaledHeight();
        int x = switch (side) {
            case "left" -> 2;
            case "right" -> screenWidth - PINNED_WIDTH - 2;
            default -> (int) Math.round(share("tasksPinX") * (screenWidth - PINNED_WIDTH));
        };
        int y = side.equals("free") ? (int) Math.round(share("tasksPinY") * (screenHeight - height)) : (screenHeight - height) / 2;
        drawPinned(g, x, y, false);
    }

    private static List<Tasks.Task> open() {
        return tasks().stream().filter(t -> !t.status().equals(Tasks.DONE)).toList();
    }

    /** Wie hoch die angepinnte Liste ist; ohne offene Aufgaben so hoch wie die Beispielzeilen beim Verschieben. */
    static int pinnedHeight() {
        int count = open().isEmpty() ? 3 : open().size(), rows = Math.min(PINNED_MOST, count);
        return 4 + rows * 11 + (count > rows ? 10 : 0);
    }

    /** {@code preview}: beim Verschieben; ohne offene Aufgaben stehen dann Beispielzeilen da. */
    static void drawPinned(GuiGraphicsExtractor g, int x, int y, boolean preview) {
        Minecraft mc = Minecraft.getInstance();
        List<Tasks.Task> open = open();
        g.fill(x, y, x + PINNED_WIDTH, y + pinnedHeight(), 0x60000000);
        if (open.isEmpty()) {
            if (!preview) return;
            for (int i = 0; i < 3; i++) {
                g.fill(x + 5, y + 5 + i * 11, x + 9, y + 9 + i * 11, 0xFFE0A030);
                g.text(mc.font, Component.translatable(T + "title").getString() + " " + (i + 1), x + 14, y + 3 + i * 11, GuiStyle.WHITE);
            }
            return;
        }
        int rows = Math.min(PINNED_MOST, open.size());
        for (int i = 0; i < rows; i++) {
            Tasks.Task t = open.get(i);
            int top = y + 3 + i * 11;
            boolean taken = t.status().equals(Tasks.TAKEN);
            if (taken) head(g, t.claimer(), x + 3, top, 8);
            else g.fill(x + 5, top + 2, x + 9, top + 6, 0xFFE0A030);
            g.text(mc.font, mc.font.plainSubstrByWidth(t.title(), PINNED_WIDTH - 17), x + 14, top, GuiStyle.WHITE);
        }
        if (open.size() > rows) g.text(mc.font, "+" + (open.size() - rows), x + 14, y + 3 + rows * 11, GuiStyle.MUTED);
    }
}
