package io.github.josuam.milosmap.test;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.milosmap.MapScreen;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.share.Members;
import io.github.josuam.milosmap.share.ShareClient;
import io.github.josuam.milosmap.share.core.Sender;
import io.github.josuam.milosmap.waypoints.Minimap;
import io.github.josuam.milosmap.waypoints.Waypoints;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.language.I18n;

/**
 * -Pe2e -Pwaypoints with -PmapShareLine: die Wegpunkte gegen einen Kartenserver auf diesem Rechner ({@code wrangler dev}),
 * mit einer nachgebildeten Minimap statt Xaero. Neben der Datei mit der Zeile liegt {@code <Datei>.owner} mit dem
 * Betreiberschlüssel des Testservers, damit der Spieler Besitzer wird.
 */
final class WaypointScene {
    private static final String SET = "Bahnhof von Vyt3xx";

    private WaypointScene() {}

    /** Je Welt und Set die eingetragenen Wegpunkte. */
    private static final class Fake implements Minimap {
        final ConcurrentHashMap<String, CopyOnWriteArrayList<Mark>> lists = new ConcurrentHashMap<>();

        List<Mark> list(String set) {
            return lists.computeIfAbsent("test/" + set, k -> new CopyOnWriteArrayList<>());
        }

        @Override public String world() { return "test"; }
        @Override public List<String> sets() { return List.of("gui.xaero_default", "Meins"); }
        @Override public boolean contains(String world, String set, Mark mark) { return list(set).contains(mark); }
        @Override public boolean add(String world, String set, Mark mark) { return list(set).add(mark); }
        @Override public boolean remove(String world, String set, Mark mark) { return list(set).remove(mark); }
        @Override public void save(String world) {}
    }

    static void run(ClientGameTestContext ctx, Path lineFile) {
        String line, owner;
        try {
            line = Files.readString(lineFile).trim();
            owner = Files.readString(lineFile.resolveSibling(lineFile.getFileName() + ".owner")).trim();
        } catch (IOException e) {
            throw new AssertionError("Cannot read the line file");
        }
        ShareClient.keeping(false);
        ShareClient.comparing(false);
        Fake xaero = new Fake();
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            world.getServer().runCommand("gamemode creative @a");
            ctx.runOnClient(mc -> {
                Settings.view = true;
                Settings.mini = false;
                Settings.save();
                Waypoints.useMinimap(xaero);
            });
            ctx.waitTicks(100);
            ctx.runOnClient(mc -> ShareClient.share(true, line));
            ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED && Members.role() != null, 1200);
            String uuid = ctx.computeOnClient(mc -> mc.getUser().getProfileId().toString().replace("-", ""));
            own(line, owner, uuid);
            ctx.runOnClient(mc -> ShareClient.stop());
            ctx.waitTicks(20);
            ctx.waitFor(mc -> "besitzer".equals(Members.role()) && Members.objects().complete(), 2400);
            ctx.waitTicks(20);
            steps(ctx, xaero);
            if (FabricLoader.getInstance().isModLoaded("xaerominimap")) realXaero(ctx, world);
        } finally {
            ctx.runOnClient(mc -> {
                Waypoints.useMinimap(null);
                ShareClient.stop();
            });
        }
        System.out.println("[MapWaypoints] Create, move, edit, fetch, live update and delete work");
    }

    /** Nur mit Xaero im Testlauf: eintragen, wiederfinden, aus der anderen Dimension erreichen, speichern, entfernen. */
    static void realXaero(ClientGameTestContext ctx, TestSingleplayerContext world) {
        ctx.setScreen(() -> null);
        ctx.runOnClient(mc -> Waypoints.useMinimap(null));
        world.getServer().runCommand("tp @a 0 100 0 0 20");
        ctx.waitFor(mc -> Waypoints.minimap().world() != null, 1200);
        Minimap.Mark high = new Minimap.Mark(0, 100, 12, "Testtor", 12), flat = new Minimap.Mark(-6, null, 16, "Ohne Hoehe", 14);
        String over = ctx.computeOnClient(mc -> Waypoints.minimap().world());
        List<String> sets = ctx.computeOnClient(mc -> Waypoints.minimap().sets());
        if (sets.isEmpty()) throw new AssertionError("Xaero: no sets");
        ctx.runOnClient(mc -> {
            Minimap map = Waypoints.minimap();
            need(map.add(over, sets.getFirst(), high), "add");
            need(map.add(over, "Milo’s Map Test", flat), "add into a new set");
            need(map.contains(over, sets.getFirst(), high) && map.contains(over, "Milo’s Map Test", flat), "find");
            need(!map.contains(over, sets.getFirst(), new Minimap.Mark(0, 100, 12, "Testtor", 3)), "a changed colour still counts");
            need(map.sets().contains("Milo’s Map Test"), "the new set is not listed");
            map.save(over);
        });
        ctx.waitTicks(40);
        ctx.takeScreenshot("wp-xaero");
        if (!saved("Testtor") || !saved("Ohne Hoehe")) throw new AssertionError("Xaero did not write the waypoints to its files");
        world.getServer().runCommand("execute in minecraft:the_nether run tp @a 0 100 0");
        ctx.waitFor(mc -> Waypoints.minimap().world() != null && !Waypoints.minimap().world().equals(over), 1200);
        ctx.waitTicks(40);
        ctx.runOnClient(mc -> {
            Minimap map = Waypoints.minimap();
            String nether = map.world();
            need(map.add(nether, sets.getFirst(), high) && map.contains(nether, sets.getFirst(), high), "add in the Nether");
            need(map.contains(over, sets.getFirst(), high), "the other dimension is not reachable");
            need(map.remove(over, sets.getFirst(), high) && !map.contains(over, sets.getFirst(), high), "remove from the other dimension");
            need(map.remove(over, "Milo’s Map Test", flat) && map.remove(nether, sets.getFirst(), high), "remove");
            map.save(over);
            map.save(nether);
        });
        if (saved("Testtor")) throw new AssertionError("Xaero still has the removed waypoint in its files");
        System.out.println("[MapWaypoints] Real Xaero: worlds " + over.replace('\n', '/') + ", sets " + sets + " - add, find, save and remove work");
    }

    private static void need(boolean right, String what) {
        if (!right) throw new AssertionError("Xaero: " + what);
    }

    private static boolean saved(String name) {
        try (var files = Files.walk(FabricLoader.getInstance().getGameDir().resolve("xaero"))) {
            return files.filter(f -> f.toString().endsWith(".txt")).anyMatch(f -> {
                try {
                    return Files.readString(f).contains(name);
                } catch (IOException e) {
                    return false;
                }
            });
        } catch (IOException e) {
            throw new AssertionError("No Xaero folder: " + e);
        }
    }

    private static void own(String line, String owner, String uuid) {
        URI map = URI.create(line.substring(0, line.indexOf('#')).replaceAll("/$", ""));
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(map + "/verwalten")).header("Authorization", "Bearer " + owner)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"was\":\"besitzer\",\"uuid\":\"" + uuid + "\"}")).build(), HttpResponse.BodyHandlers.ofString());
            if (!answer.body().contains("besitzer")) throw new AssertionError("Cannot become the owner: " + answer.statusCode() + " " + answer.body());
        } catch (IOException | InterruptedException e) {
            throw new AssertionError("The test map server does not answer: " + e);
        }
    }

    private static void press(ClientGameTestContext ctx, String id) {
        ctx.runOnClient(mc -> {
            if (!((MapScreen) mc.gui.screen()).press(id, 0.5)) throw new AssertionError("Nothing to press: " + id);
        });
        ctx.waitTicks(8);
    }

    private static void type(ClientGameTestContext ctx, String hint, String words) {
        ctx.runOnClient(mc -> {
            EditBox box = mc.gui.screen().children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                    .filter(b -> b.getMessage().getString().equals(I18n.get(hint))).findFirst()
                    .orElseThrow(() -> new AssertionError("No text field " + hint));
            box.setValue(words);
        });
    }

    private static List<JsonObject> points(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> new ArrayList<>(Members.objects().of("waypoint")));
    }

    private static JsonObject position(ClientGameTestContext ctx) {
        return points(ctx).getFirst().getAsJsonObject("daten").getAsJsonObject("positionen").getAsJsonObject("overworld");
    }

    private static void click(ClientGameTestContext ctx, int button, double x, double y) {
        double scale = ctx.computeOnClient(mc -> (double) mc.getWindow().getGuiScale());
        ctx.getInput().setCursorPos(x * scale, y * scale);
        ctx.waitTicks(2);
        ctx.getInput().pressMouse(button);
        ctx.waitTicks(5);
    }

    /** Wo der Marker des Punkts auf dem Schirm liegt. */
    private static double[] marker(ClientGameTestContext ctx) {
        JsonObject pos = position(ctx);
        return ctx.computeOnClient(mc -> {
            MapScreen map = (MapScreen) mc.gui.screen();
            return new double[] {map.screenX(pos.get("x").getAsInt() + 0.5), map.screenZ(pos.get("z").getAsInt() + 0.5)};
        });
    }

    private static void openMenu(ClientGameTestContext ctx) {
        double[] at = marker(ctx);
        click(ctx, InputConstants.MOUSE_BUTTON_RIGHT, at[0], at[1]);
        List<String> entries = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).menu().stream().filter(e -> !e.equals("task_here") && !e.equals("share") && !e.startsWith("own_")).toList()); // „Aufgabe hier“ prüft TaskScene, „Teilen“ ZoomScene
        if (!entries.equals(List.of("wp_xaero", "copy", "wp_edit", "wp_move", "wp_couple", "wp_delete"))) throw new AssertionError("Menu on a waypoint: " + entries);
    }

    private static void command(ClientGameTestContext ctx, String command) {
        ctx.runOnClient(mc -> mc.player.connection.sendCommand(command));
        ctx.waitTicks(10);
    }

    private static void steps(ClientGameTestContext ctx, Fake xaero) {
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(20);
        List<String> tabs = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).tabs());
        if (!tabs.contains("waypoints")) throw new AssertionError("No waypoints tab: " + tabs);
        double width = ctx.computeOnClient(mc -> mc.getWindow().getGuiScaledWidth());
        double height = ctx.computeOnClient(mc -> mc.getWindow().getGuiScaledHeight());

        // A new set and its first point, from the right click menu.
        click(ctx, InputConstants.MOUSE_BUTTON_RIGHT, width / 3, height / 2 + 30);
        List<String> entries = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).menu().stream().filter(e -> !e.equals("task_here") && !e.equals("share") && !e.startsWith("own_")).toList()); // „Aufgabe hier“ prüft TaskScene, „Teilen“ ZoomScene
        if (!entries.equals(List.of("wp_here", "copy"))) {
            ctx.takeScreenshot("wp-fehler");
            throw new AssertionError("Menu on the map: " + entries + ", " + ctx.computeOnClient(mc -> "store "
                    + (io.github.josuam.milosmap.MilosMapClient.store() != null) + ", layer " + io.github.josuam.milosmap.MilosMapClient.viewedLayer()));
        }
        press(ctx, "wp_here");
        type(ctx, "milosmap_waypoints.name", "Gleis 1");
        type(ctx, "milosmap_waypoints.new_set", SET);
        ctx.takeScreenshot("wp-neu");
        press(ctx, "wp_save");
        ctx.waitFor(mc -> Members.objects().of("waypoint").size() == 1, 600);
        ctx.waitTicks(20);
        ctx.takeScreenshot("wp-liste");

        // Move it with a click.
        openMenu(ctx);
        ctx.takeScreenshot("wp-menu");
        press(ctx, "wp_move");
        int before = position(ctx).get("x").getAsInt();
        double[] at = marker(ctx);
        click(ctx, InputConstants.MOUSE_BUTTON_LEFT, at[0] - 40, at[1] + 20);
        ctx.waitFor(mc -> overworldX() != before, 600);
        ctx.waitTicks(10);

        // Into Xaero, the whole set.
        press(ctx, "wp_fetch_" + SET);
        if (xaero.list("[Online] " + SET).size() != 1) throw new AssertionError("Not fetched: " + xaero.lists);
        ctx.takeScreenshot("wp-geholt");

        // Editing it: the Xaero waypoint follows.
        openMenu(ctx);
        press(ctx, "wp_edit");
        type(ctx, "milosmap_waypoints.name", "Gleis 2");
        press(ctx, "wp_save");
        ctx.waitFor(mc -> !xaero.list("[Online] " + SET).isEmpty() && xaero.list("[Online] " + SET).getFirst().name().equals("Gleis 2"), 600);

        // Unlink the Nether.
        openMenu(ctx);
        press(ctx, "wp_couple");
        ctx.waitFor(mc -> Members.objects().of("waypoint").getFirst().getAsJsonObject("daten").getAsJsonObject("positionen").size() == 2, 600);
        ctx.waitTicks(20);

        // One single point into a set of your choice.
        press(ctx, "wp_xaero_Gleis 2");
        ctx.takeScreenshot("wp-welches-set");
        press(ctx, "wp_into_1");
        if (xaero.list("Meins").size() != 1 || !xaero.list("[Online] " + SET).isEmpty()) throw new AssertionError("Not moved: " + xaero.lists);
        ctx.takeScreenshot("wp-live-frage");
        press(ctx, "wp_live_yes");

        ctx.setScreen(() -> null);
        command(ctx, "map coords");
        command(ctx, "map waypoints " + SET);
        ctx.takeScreenshot("wp-chat");
        if (xaero.list("Meins").size() != 1) throw new AssertionError("The set fetch doubled it: " + xaero.lists);

        // Delete with two clicks; the Xaero waypoint goes with it.
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(10);
        openMenu(ctx);
        press(ctx, "wp_delete");
        press(ctx, "wp_delete");
        press(ctx, "wp_delete");
        ctx.waitFor(mc -> Members.objects().of("waypoint").isEmpty() && xaero.list("Meins").isEmpty(), 600);
        ctx.setScreen(() -> null);
    }

    private static int overworldX() {
        return Members.objects().of("waypoint").getFirst().getAsJsonObject("daten").getAsJsonObject("positionen").getAsJsonObject("overworld").get("x").getAsInt();
    }
}
