package io.github.josuam.milosmap.test;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.milosmap.AutoJoin;
import io.github.josuam.milosmap.AutoJoinScreen;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.MapScreen;
import io.github.josuam.milosmap.Settings;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.resources.language.I18n;

/** Das Mod-Gerüst (M4a): Symbolleiste, Rechtsklick-Menü, Mini, ohne Welt, Sprachdateien je Paket, Beim Start verbinden. */
final class GeruestScene {
    /** Je Paket ein eigener Namensraum: der Nachweis, dass Minecraft alle liest. */
    private static final String[][] WORDS = {
            {"milosmap_waypoints.title", "Waypoints", "Wegpunkte"}, {"milosmap_admin.title", "Management", "Verwaltung"},
            {"milosmap_admin.search.title", "Search", "Suche"}, {"milosmap_report.title", "Bug report", "Fehlerbericht"},
            {"milosmap_friends.show", "Show Xaero friends", "Xaero-Freunde zeigen"}, {"milosmap_inbox.title", "Inbox", "Postfach"},
            {"milosmap_drawing.title", "Draw", "Zeichnen"}, {"milosmap_daynight.show", "Show day and night", "Tag und Nacht zeigen"},
            {"milosmap_tasks.title", "Tasks", "Aufgaben"}};

    private GeruestScene() {}

    static void run(ClientGameTestContext ctx) {
        words(ctx, 1);
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            ctx.runOnClient(mc -> { Settings.view = true; Settings.mini = false; Settings.save(); });
            ctx.waitFor(mc -> MilosMapClient.store() != null && MilosMapClient.scannedChunks() > 30, 1200);
            ctx.waitTicks(40);
            menu(ctx);
            mini(ctx, world);
            autoJoinSettings(ctx);
            // Eine Welt gesehen: danach wird beim Hauptmenü nie mehr verbunden.
            AutoJoin.restartForTest();
            ctx.waitTicks(5);
            ctx.runOnClient(mc -> AutoJoin.set("localhost:1"));
        }
        ctx.setScreen(() -> null);
        ctx.waitTicks(40);
        String after = ctx.computeOnClient(mc -> mc.gui.screen().getClass().getSimpleName());
        if (ctx.computeOnClient(mc -> mc.gui.screen() instanceof AutoJoinScreen)) throw new AssertionError("Joined after leaving a world: " + after);
        withoutWorld(ctx);
        autoJoinAtStart(ctx);
        language(ctx, "de_de");
        words(ctx, 2);
        ctx.setScreen(() -> MilosMapClient.homeScreen(null));
        ctx.waitTicks(10);
        ctx.takeScreenshot("geruest-ohne-welt-de");
        language(ctx, "en_us");
        System.out.println("[MapTest] Scaffold: menu, mini, no world, join at start and language files per part work");
    }

    private static void words(ClientGameTestContext ctx, int column) {
        ctx.runOnClient(mc -> {
            for (String[] word : WORDS) {
                String shown = I18n.get(word[0]);
                if (!shown.equals(word[column])) throw new AssertionError("Language file of a part not read: " + word[0] + " → " + shown);
            }
        });
    }

    private static void language(ClientGameTestContext ctx, String code) {
        ctx.setScreen(() -> null);
        var reload = ctx.computeOnClient(mc -> {
            mc.getLanguageManager().setSelected(code);
            mc.options.languageCode = code;
            return mc.reloadResourcePacks();
        });
        ctx.waitFor(mc -> reload.isDone(), 1200);
        ctx.waitTicks(60);
    }

    private static List<String> entries(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).menu());
    }

    private static void click(ClientGameTestContext ctx, int button, double x, double y) {
        double scale = ctx.computeOnClient(mc -> (double) mc.getWindow().getGuiScale());
        ctx.getInput().setCursorPos(x * scale, y * scale);
        ctx.waitTicks(2);
        ctx.getInput().pressMouse(button);
        ctx.waitTicks(3);
    }

    /** Die Leiste zeigt nur, was es gibt; ein Rechtsklick ohne Ziehen öffnet das Menü und lässt die Auswahl in Ruhe. */
    private static void menu(ClientGameTestContext ctx) {
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(10);
        List<String> tabs = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).tabs());
        if (!tabs.equals(List.of("trail", "share", "picture", "settings"))) throw new AssertionError("Buttons in the bar: " + tabs);
        int width = ctx.computeOnClient(mc -> mc.getWindow().getGuiScaledWidth());
        int height = ctx.computeOnClient(mc -> mc.getWindow().getGuiScaledHeight());
        int[] before = {1, 2, 30, 40};
        Settings.selection = before.clone();
        double x = width / 2.0, y = height / 2.0 + 20;
        click(ctx, InputConstants.MOUSE_BUTTON_RIGHT, x, y);
        if (!entries(ctx).equals(List.of("copy", "own_add"))) throw new AssertionError("Right click menu: " + entries(ctx));
        if (!java.util.Arrays.equals(Settings.selection, before)) throw new AssertionError("A right click changed the selection");
        ctx.takeScreenshot("geruest-menu");
        String clipboard = ctx.computeOnClient(mc -> mc.keyboardHandler.getClipboard());
        click(ctx, InputConstants.MOUSE_BUTTON_LEFT, x + 10, y + 8);
        String copied = ctx.computeOnClient(mc -> mc.keyboardHandler.getClipboard());
        ctx.runOnClient(mc -> mc.keyboardHandler.setClipboard(clipboard));
        if (!copied.matches("-?\\d+ -?\\d+")) throw new AssertionError("Coordinates not copied: " + copied);
        if (!entries(ctx).isEmpty()) throw new AssertionError("The menu stays open");
        click(ctx, InputConstants.MOUSE_BUTTON_RIGHT, x, y);
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitTicks(3);
        if (!entries(ctx).isEmpty() || !ctx.computeOnClient(mc -> mc.gui.screen() instanceof MapScreen)) throw new AssertionError("Esc does not close just the menu");
        Settings.selection = null;
        ctx.setScreen(() -> null);
    }

    private static void command(ClientGameTestContext ctx, String command) {
        ctx.runOnClient(mc -> mc.player.connection.sendCommand(command));
        ctx.waitTicks(5);
    }

    /** Mini: nichts Neues wird aufgezeichnet, nicht beleuchtet; die Karte sagt es. Danach geht alles wieder. */
    private static void mini(ClientGameTestContext ctx, TestSingleplayerContext world) {
        command(ctx, "map mini");
        if (!Settings.mini || Settings.lightingOn()) throw new AssertionError("/map mini does not switch mini on");
        ctx.waitTicks(20);
        long scanned = ctx.computeOnClient(mc -> MilosMapClient.scannedChunks());
        world.getServer().runCommand("tp @a 900 120 900");
        ctx.waitTicks(100);
        long later = ctx.computeOnClient(mc -> MilosMapClient.scannedChunks());
        if (later != scanned) throw new AssertionError("Mini still records the map: " + scanned + " → " + later);
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(10);
        ctx.takeScreenshot("geruest-mini");
        ctx.setScreen(() -> new MapScreen("share"));
        ctx.waitTicks(10);
        ctx.takeScreenshot("geruest-mini-teilen");
        ctx.setScreen(() -> null);
        command(ctx, "map mini off");
        if (Settings.mini || !Settings.lightingOn()) throw new AssertionError("/map mini off does not switch mini off");
        ctx.waitFor(mc -> MilosMapClient.scannedChunks() > later, 1200);
    }

    private static void autoJoinSettings(ClientGameTestContext ctx) {
        if (!Settings.autojoin.isEmpty()) throw new AssertionError("Join at start is not off by default: " + Settings.autojoin);
        ctx.runOnClient(mc -> {
            ServerList list = new ServerList(mc);
            list.load();
            list.add(new ServerData("Insel", "insel.example", ServerData.Type.OTHER), false);
            list.save();
        });
        ctx.setScreen(() -> new MapScreen("settings"));
        ctx.waitTicks(5);
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).press("autojoin", 0.5));
        ctx.waitTicks(5);
        ctx.takeScreenshot("geruest-autojoin");
        ctx.runOnClient(mc -> {
            if (!((MapScreen) mc.gui.screen()).press("autojoin_insel.example", 0.5)) throw new AssertionError("The server list is not offered");
        });
        if (!Settings.autojoin.equals("insel.example")) throw new AssertionError("Server not chosen: " + Settings.autojoin);
        ctx.setScreen(() -> null);
        command(ctx, "map autojoin off");
        if (!Settings.autojoin.isEmpty()) throw new AssertionError("/map autojoin off: " + Settings.autojoin);
        command(ctx, "map autojoin other.example:25570");
        if (!Settings.autojoin.equals("other.example:25570")) throw new AssertionError("/map autojoin <server>: " + Settings.autojoin);
        Settings.load();
        if (!Settings.autojoin.equals("other.example:25570")) throw new AssertionError("Join at start is not saved");
        command(ctx, "map autojoin off");
    }

    /** Ohne Welt (vom Mod Menu aus): Teilen, Einstellungen, Hilfe. */
    private static void withoutWorld(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> AutoJoin.set(""));
        ctx.setScreen(() -> MilosMapClient.homeScreen(null));
        ctx.waitTicks(10);
        List<String> tabs = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).tabs());
        if (!tabs.equals(List.of("share", "settings", "help"))) throw new AssertionError("Buttons without a world: " + tabs);
        ctx.takeScreenshot("geruest-ohne-welt");
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).open("help"));
        ctx.waitTicks(5);
        ctx.takeScreenshot("geruest-ohne-welt-hilfe");
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).open("share"));
        ctx.waitTicks(5);
        ctx.takeScreenshot("geruest-ohne-welt-teilen");
        ctx.setScreen(() -> null);
    }

    /** Nach dem Start einmal, abbrechbar; läuft der Zähler ab, wird verbunden (hier auf einen Port ohne Server). */
    private static void autoJoinAtStart(ClientGameTestContext ctx) {
        ctx.setScreen(() -> new TitleScreen());
        ctx.runOnClient(mc -> {
            AutoJoin.set("localhost:1");
            AutoJoin.restartForTest();
        });
        ctx.waitFor(mc -> mc.gui.screen() instanceof AutoJoinScreen, 200);
        ctx.takeScreenshot("geruest-autojoin-start");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitTicks(40);
        if (!ctx.computeOnClient(mc -> mc.gui.screen() instanceof TitleScreen)) throw new AssertionError("Cancelling does not lead back to the start screen");
        ctx.runOnClient(mc -> AutoJoin.set(""));
    }
}
