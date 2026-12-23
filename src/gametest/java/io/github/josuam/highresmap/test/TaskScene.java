package io.github.josuam.highresmap.test;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import io.github.josuam.highresmap.share.core.Identity;
import io.github.josuam.highresmap.share.core.Line;
import io.github.josuam.highresmap.share.core.Outbox;
import io.github.josuam.highresmap.share.core.Sender;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.resources.language.I18n;

/** -Pe2e -Pm6 with -PmapShareLine: Aufgaben, Inventarliste, Event und Todespunkte gegen den Kartenserver auf diesem Rechner. */
final class TaskScene {
    private static final UUID FRIEND = UUID.fromString("00000000-0000-4000-8000-000000000042");
    private static final String FRIEND_ID = FRIEND.toString().replace("-", "");

    private TaskScene() {}

    static void run(ClientGameTestContext ctx, Path lineFile) {
        String line, owner;
        try {
            line = Files.readString(lineFile).trim();
            owner = Files.readString(lineFile.resolveSibling(lineFile.getFileName() + ".owner")).trim();
        } catch (IOException e) {
            throw new AssertionError("Cannot read the line file");
        }
        URI map = URI.create(line.substring(0, line.indexOf('#')).replaceAll("/$", ""));
        ShareClient.keeping(false);
        ShareClient.comparing(false);
        Sender friend = null;
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            world.getServer().runCommand("gamemode survival @a");
            world.getServer().runCommand("difficulty peaceful");
            ctx.runOnClient(mc -> {
                Settings.view = true;
                Settings.mini = false;
                Settings.save();
                Settings.setOption("taskInventory", null);
                Settings.setOption("tasksPinned", null);
            });
            ctx.waitTicks(100);
            ctx.runOnClient(mc -> ShareClient.share(true, line));
            ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED && Members.role() != null, 1200);
            String me = ctx.computeOnClient(mc -> mc.getUser().getProfileId().toString().replace("-", ""));
            manage(map, owner, "{\"was\":\"besitzer\",\"uuid\":\"" + me + "\"}");
            manage(map, owner, "{\"was\":\"mitglied\",\"uuid\":\"" + FRIEND_ID + "\"}");
            ctx.runOnClient(mc -> ShareClient.stop());
            ctx.waitTicks(20);
            ctx.runOnClient(mc -> ShareClient.share(true, line));
            ctx.waitFor(mc -> "besitzer".equals(Members.role()) && Members.objects().complete(), 2400);

            String kennung = ctx.computeOnClient(mc -> ShareClient.currentWorld()), server = ctx.computeOnClient(mc -> ShareClient.currentServer());
            friend = new Sender(Line.parse(line), server, kennung, new Outbox(), () -> new Identity(FRIEND, "Testfreund", null), new Sender.Listener() {
                @Override
                public void state(Sender.State state, String detail) {}

                @Override
                public void sent(int columns, long millis) {}
            }).start();
            Sender other = friend;
            ctx.waitFor(mc -> other.extended() != 0, 1200);

            tasks(ctx, friend);
            inventory(ctx);
            event(ctx, world);
        } finally {
            if (friend != null) friend.close();
            ctx.runOnClient(mc -> {
                Settings.setOption("taskInventory", null);
                Settings.setOption("tasksPinned", null);
                ShareClient.stop();
            });
        }
        System.out.println("[MapTasks] Tasks, inventory list, event and death points work");
    }

    private static List<JsonObject> objects(ClientGameTestContext ctx, String type) {
        return ctx.computeOnClient(mc -> Members.objects().of(type));
    }

    private static JsonObject data(ClientGameTestContext ctx, String type, String title) {
        return objects(ctx, type).stream().map(o -> o.getAsJsonObject("daten")).filter(d -> title.equals(d.get("titel").getAsString())).findFirst()
                .orElseThrow(() -> new AssertionError("No " + type + " " + title));
    }

    private static String id(ClientGameTestContext ctx, String title) {
        return objects(ctx, "task").stream().filter(o -> title.equals(o.getAsJsonObject("daten").get("titel").getAsString())).findFirst()
                .orElseThrow(() -> new AssertionError("No task " + title)).get("id").getAsString();
    }

    private static void tasks(ClientGameTestContext ctx, Sender friend) {
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(20);
        int[] size = ctx.computeOnClient(mc -> new int[] {mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight()});
        cursor(ctx, size[0] / 2.0 - 90, size[1] / 2.0);
        ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        ctx.waitTicks(10);
        ctx.takeScreenshot("aufgabe-menue");
        press(ctx, "task_here");
        type(ctx, "hrmp_tasks.form.title", "Schienen zum Bahnhof legen");
        type(ctx, "hrmp_tasks.form.description", "Vom Spawn nach Norden.");
        ctx.takeScreenshot("aufgabe-neu");
        press(ctx, "task_save");
        ctx.waitFor(mc -> Members.objects().of("task").size() == 1, 600);

        // Eine zweite mit Material, wie sie die Webseite anlegt.
        ctx.runOnClient(mc -> {
            JsonObject data = new JsonObject(), at = new JsonObject();
            data.addProperty("titel", "Lager bauen");
            data.addProperty("welt", Members.world());
            data.addProperty("dimension", "overworld");
            at.addProperty("x", mc.player.getBlockX() + 60);
            at.addProperty("y", -60);
            at.addProperty("z", mc.player.getBlockZ() + 30);
            data.add("ort", at);
            JsonArray material = new JsonArray();
            for (String[] m : new String[][] {{"Eichenholz", "128"}, {"Stein", "64"}}) {
                JsonObject item = new JsonObject();
                item.addProperty("text", m[0]);
                item.addProperty("anzahl", m[1]);
                item.addProperty("done", false);
                material.add(item);
            }
            data.add("material", material);
            JsonObject request = io.github.josuam.highresmap.feature.Requests.request("anlegen", "task");
            request.add("daten", data);
            io.github.josuam.highresmap.feature.Requests.send(request, answer -> {}, problem -> {
                throw new AssertionError(problem.getString());
            });
        });
        ctx.waitFor(mc -> Members.objects().of("task").size() == 2, 600);
        ctx.waitTicks(10);
        ctx.takeScreenshot("aufgabe-liste");

        String store = id(ctx, "Lager bauen");
        press(ctx, "task_" + store);
        ctx.takeScreenshot("aufgabe-offen");
        press(ctx, "task_item0");
        ctx.waitFor(mc -> data(ctx, "task", "Lager bauen").getAsJsonArray("material").get(0).getAsJsonObject().get("done").getAsBoolean(), 600);

        // Der Freund übernimmt die Schienen.
        JsonObject rails = objects(ctx, "task").stream().filter(o -> o.get("id").getAsString().equals(id(ctx, "Schienen zum Bahnhof legen"))).findFirst().orElseThrow();
        JsonObject request = new JsonObject();
        request.addProperty("aktion", "uebernehmen");
        request.addProperty("typ", "task");
        request.addProperty("objektId", rails.get("id").getAsString());
        request.addProperty("rev", rails.get("rev").getAsInt());
        var answer = friend.object(request);
        ctx.waitFor(mc -> answer.isDone(), 600);
        need(answer.join().get("ok").getAsBoolean(), "claim by the friend: " + answer.join());
        ctx.waitFor(mc -> "uebernommen".equals(data(ctx, "task", "Schienen zum Bahnhof legen").get("status").getAsString()), 600);
        press(ctx, "task_taken");
        ctx.waitTicks(10);
        ctx.takeScreenshot("aufgabe-uebernommen");
        press(ctx, "task_open");
        press(ctx, "task_" + store);
        press(ctx, "task_claim");
        ctx.waitFor(mc -> "uebernommen".equals(data(ctx, "task", "Lager bauen").get("status").getAsString()), 600);
        ctx.setScreen(() -> null);
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(20);
        ctx.takeScreenshot("aufgabe-karte");
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).open("settings"));
        ctx.waitTicks(10);
        cursor(ctx, size(ctx)[0] - 100, size(ctx)[1] / 2.0);
        for (int i = 0; i < 12; i++) ctx.getInput().scroll(-1);
        ctx.waitTicks(10);
        ctx.takeScreenshot("aufgabe-einstellungen");
        ctx.setScreen(() -> null);
    }

    private static int[] size(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> new int[] {mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight()});
    }

    private static void inventory(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> Settings.setOption("taskInventory", "on"));
        ctx.setScreen(() -> new InventoryScreen(net.minecraft.client.Minecraft.getInstance().player));
        ctx.waitTicks(20);
        ctx.takeScreenshot("inventar");
        int[] size = ctx.computeOnClient(mc -> new int[] {mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight()});
        // Wie in InventoryList: rechtsbündig vier Punkte vor dem Inventar, zwei Zeilen.
        int left = (size[0] - 176) / 2, width = Math.min(130, left - 8), x = left - width - 4, y = (size[1] - (14 + 2 * 24 + 2)) / 2;
        cursor(ctx, x + 40, y + 14 + 3);
        ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        ctx.waitTicks(5);
        ctx.takeScreenshot("inventar-loeschen");
        ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        ctx.waitTicks(5);
        // Das Kästchen der ersten Zeile.
        click(ctx, x + 8, y + 14 + 6);
        ctx.waitFor(mc -> Members.objects().of("task").stream().anyMatch(o -> "erledigt".equals(o.getAsJsonObject("daten").get("status").getAsString())), 600);
        ctx.waitTicks(10);
        ctx.takeScreenshot("inventar-abgehakt");
        need(ctx.computeOnClient(mc -> mc.gui.screen() instanceof InventoryScreen), "the click closed the inventory");
        ctx.setScreen(() -> null);
        ctx.runOnClient(mc -> Settings.setOption("tasksPinned", "left"));
        ctx.waitTicks(20);
        ctx.takeScreenshot("angepinnt");
    }

    private static void event(ClientGameTestContext ctx, TestSingleplayerContext world) {
        ctx.runOnClient(mc -> {
            Settings.setOption("taskInventory", null);
            Settings.setOption("tasksPinned", null);
            mc.player.connection.sendCommand("map event start Burgbau");
        });
        ctx.waitFor(mc -> !Members.objects().of("event").isEmpty(), 600);
        ctx.waitTicks(60);
        ctx.takeScreenshot("event-start");
        ctx.setScreen(() -> new InventoryScreen(net.minecraft.client.Minecraft.getInstance().player));
        ctx.waitTicks(20);
        ctx.takeScreenshot("event-inventar");
        ctx.setScreen(() -> null);

        world.getServer().runCommand("kill @a");
        ctx.waitFor(mc -> !Members.objects().of("death").isEmpty(), 600);
        ctx.waitTicks(20);
        ctx.runOnClient(mc -> mc.player.respawn());
        ctx.waitTicks(60);
        ctx.setScreen(() -> null);
        ctx.waitTicks(10);
        ctx.takeScreenshot("event-tod");
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(20);
        ctx.takeScreenshot("tod-karte");
        double[] at = ctx.computeOnClient(mc -> {
            JsonObject d = Members.objects().of("death").getFirst().getAsJsonObject("daten");
            MapScreen screen = (MapScreen) mc.gui.screen();
            return new double[] {screen.screenX(d.get("x").getAsInt() + 0.5), screen.screenZ(d.get("z").getAsInt() + 0.5)};
        });
        cursor(ctx, at[0], at[1]);
        ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        ctx.waitTicks(10);
        ctx.takeScreenshot("tod-menue");
        press(ctx, "death_delete");
        ctx.waitFor(mc -> Members.objects().of("death").isEmpty(), 600);
        ctx.setScreen(() -> null);
        ctx.runOnClient(mc -> mc.player.connection.sendCommand("map event stop"));
        ctx.waitFor(mc -> Members.objects().of("event").stream().allMatch(o -> "beendet".equals(o.getAsJsonObject("daten").get("zustand").getAsString())), 600);
        ctx.waitTicks(10);
        ctx.takeScreenshot("event-ende");
    }

    private static void need(boolean right, String what) {
        if (!right) throw new AssertionError("Task scene: " + what);
    }

    private static void manage(URI map, String owner, String command) {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(map + "/verwalten")).header("Authorization", "Bearer " + owner)
                    .POST(HttpRequest.BodyPublishers.ofString(command)).build(), HttpResponse.BodyHandlers.ofString());
            need(answer.statusCode() == 200, "manage: " + answer.statusCode() + " " + answer.body());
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
        ctx.waitTicks(3);
    }

    private static void cursor(ClientGameTestContext ctx, double x, double y) {
        double scale = ctx.computeOnClient(mc -> (double) mc.getWindow().getGuiScale());
        ctx.getInput().setCursorPos(x * scale, y * scale);
        ctx.waitTicks(2);
    }

    private static void click(ClientGameTestContext ctx, double x, double y) {
        cursor(ctx, x, y);
        ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
    }
}
