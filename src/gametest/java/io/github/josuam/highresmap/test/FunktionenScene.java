package io.github.josuam.highresmap.test;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import com.sun.net.httpserver.HttpServer;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.feature.Requests;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareConfig;
import io.github.josuam.highresmap.share.core.Sender;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.language.I18n;

/**
 * Live-Zeichnen, Bilder an Aufgaben, Bearbeiten und die verschiebbare Liste gegen einen nachgestellten Kartenserver: Anfragen
 * gehen an {@link Requests#useServer}, das Bild kommt von einem kleinen Server auf diesem Rechner.
 * Aufruf: {@code ./gradlew runClientGameTest -Pfunktionen}.
 */
final class FunktionenScene {
    /** Was die Mod geschickt hat. */
    private static final List<JsonObject> SENT = new ArrayList<>();
    private static int made;

    static void run(ClientGameTestContext ctx) {
        ctx.getInput().resizeWindow(1280, 720);
        HttpServer server = pictures();
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            ctx.setScreen(() -> null);
            ctx.waitTicks(40);
            ctx.runOnClient(mc -> {
                Settings.enabled = true;
                Settings.view = true;
                Settings.save();
                Settings.setOption("tasksPinned", null);
            });
            ctx.waitFor(mc -> HighResMapClient.store() != null && HighResMapClient.scannedChunks() > 50, 2400);
            int port = server.getAddress().getPort();
            ctx.runOnClient(mc -> {
                ShareConfig.line = "http://127.0.0.1:" + port + "/s26/#test";
                member("welcome", new Sender.Welcome(true, new JsonArray(), null, "besitzer", true, 0));
                member("access", new Members.Access("s26", "test"));
                Requests.useServer(request -> CompletableFuture.completedFuture(answer(request.deepCopy())));
            });
            drawing(ctx);
            tasks(ctx);
        } finally {
            server.stop(0);
            ctx.runOnClient(mc -> {
                Requests.useServer(null);
                member("welcome", null);
                member("access", null);
                Members.objects().clear();
                ShareConfig.line = "";
                Settings.setOption("tasksPinned", null);
                Settings.setOption("tasksPinX", null);
                Settings.setOption("tasksPinY", null);
            });
        }
        System.out.println("[Funktionen] Live-Zeichnen, Bilder, Bearbeiten und Verschieben gehen");
    }

    private static void member(String name, Object value) {
        try {
            var field = Members.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** Wie der Kartenserver: neue Objekte bekommen Nummer und Stand, beim Fortschreiben kommt nur der Stand zurück. */
    private static JsonObject answer(JsonObject request) {
        SENT.add(request);
        JsonObject answer = new JsonObject();
        answer.addProperty("ok", true);
        String action = request.get("aktion").getAsString();
        if (action.equals("anlegen")) {
            JsonObject object = new JsonObject(), data = request.getAsJsonObject("daten").deepCopy();
            object.addProperty("id", "neu" + ++made);
            object.addProperty("typ", request.get("typ").getAsString());
            object.addProperty("rev", 1);
            object.add("dimension", data.get("dimension"));
            object.add("daten", data);
            answer.add("objekt", object);
        } else if (action.equals("fortschreiben") || action.equals("aendern")) {
            String id = request.get("objektId").getAsString();
            for (String type : new String[] {"drawing", "task"}) {
                for (JsonObject old : Members.objects().of(type)) {
                    if (!old.get("id").getAsString().equals(id)) continue;
                    JsonObject object = old.deepCopy();
                    object.addProperty("rev", old.get("rev").getAsInt() + 1);
                    answer.addProperty("rev", old.get("rev").getAsInt() + 1);
                    JsonObject data = object.getAsJsonObject("daten");
                    for (var entry : request.getAsJsonObject("daten").entrySet()) {
                        if (action.equals("fortschreiben") && entry.getKey().equals("punkte"))
                            data.getAsJsonArray("punkte").addAll(entry.getValue().getAsJsonArray());
                        else data.add(entry.getKey(), entry.getValue());
                    }
                    if (action.equals("aendern")) answer.add("objekt", object);
                    else Requests.keep(object);
                    return answer;
                }
            }
            throw new AssertionError("Changed an unknown object: " + request);
        }
        return answer;
    }

    private static void drawing(ClientGameTestContext ctx) {
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(20);
        // Der Zeichnen-Knopf in der Spalte rechts; danach ist der Stift gewählt.
        tool(ctx, 0);
        stroke(ctx, "zeichnen-live");
        List<String> actions = actions();
        need(actions.getFirst().equals("anlegen") && SENT.getFirst().getAsJsonObject("daten").get("zustand").getAsString().equals("offen"),
                "the stroke did not start as open: " + SENT);
        need(actions.size() > 2 && actions.stream().skip(1).allMatch("fortschreiben"::equals), "the stroke did not grow: " + actions);
        need(SENT.getLast().getAsJsonObject("daten").has("fertig"), "the stroke was not closed: " + SENT.getLast());
        need(ctx.computeOnClient(mc -> Members.objects().of("drawing").size()) == 1, "one stroke");
        System.out.println("[Funktionen] Freihand: " + actions);
        SENT.clear();
        // Linie (dritter Knopf).
        tool(ctx, 2);
        stroke(ctx, "zeichnen-linie");
        actions = actions();
        need(actions.getFirst().equals("anlegen") && actions.stream().skip(1).allMatch("aendern"::equals) && actions.size() > 1,
                "the line did not move with the mouse: " + actions);
        need("fertig".equals(SENT.getLast().getAsJsonObject("daten").get("zustand").getAsString()), "the line was not closed: " + SENT.getLast());
        System.out.println("[Funktionen] Linie: " + actions);
        SENT.clear();
        ctx.setScreen(() -> null);
    }

    /** Knopf {@code i} des Zeichnens: die Spalte rechts, die Werkzeuge links daneben. */
    private static void tool(ClientGameTestContext ctx, int i) {
        int[] at = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).rail("draw"));
        click(ctx, at[0] - i * 22 + 10, at[1] + 10);
    }

    /** Langsam ziehen; vor dem Loslassen muss schon etwas unterwegs sein. */
    private static void stroke(ClientGameTestContext ctx, String picture) {
        cursor(ctx, 120, 90);
        ctx.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
        for (int i = 1; i <= 12; i++) {
            cursor(ctx, 120 + i * 18, 90 + (i % 3) * 25 + i * 8);
            ctx.waitTicks(4);
        }
        int before = SENT.size();
        ctx.takeScreenshot(picture);
        ctx.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitTicks(20);
        need(before >= 2, "nothing was sent while dragging: " + before);
    }

    private static List<String> actions() {
        return SENT.stream().map(r -> r.get("aktion").getAsString()).toList();
    }

    private static void tasks(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> {
            JsonObject data = new JsonObject(), at = new JsonObject();
            data.addProperty("titel", "Lager am Bahnhof bauen");
            data.addProperty("beschreibung", "Wie auf dem Bild, Dach aus Eiche.");
            data.addProperty("status", "offen");
            data.addProperty("dimension", "overworld");
            at.addProperty("x", mc.player.getBlockX() + 30);
            at.addProperty("y", 64);
            at.addProperty("z", mc.player.getBlockZ() + 10);
            data.add("ort", at);
            JsonArray material = new JsonArray(), pictures = new JsonArray();
            for (String[] m : new String[][] {{"Eichenholz", "128"}, {"Stein", "64"}}) {
                JsonObject item = new JsonObject();
                item.addProperty("text", m[0]);
                item.addProperty("anzahl", m[1]);
                item.addProperty("done", false);
                material.add(item);
            }
            data.add("material", material);
            pictures.add("bild1");
            pictures.add("bild2");
            data.add("bilder", pictures);
            JsonObject object = new JsonObject();
            object.addProperty("id", "lager");
            object.addProperty("typ", "task");
            object.addProperty("rev", 1);
            object.addProperty("dimension", "overworld");
            object.add("daten", data);
            Requests.keep(object);
        });
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(10);
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).open("tasks"));
        ctx.waitTicks(5);
        press(ctx, "task_lager");
        ctx.takeScreenshot("aufgabe-offen");
        press(ctx, "task_pictures");
        ctx.waitTicks(40);
        ctx.takeScreenshot("aufgabe-bild");
        ctx.runOnClient(mc -> mc.gui.screen().onClose());
        ctx.waitTicks(10);
        ctx.takeScreenshot("aufgabe-zurueck");
        press(ctx, "task_edit");
        ctx.takeScreenshot("aufgabe-bearbeiten");
        ctx.runOnClient(mc -> {
            EditBox title = mc.gui.screen().children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                    .filter(b -> b.getMessage().getString().equals(I18n.get("hrmp_tasks.form.title"))).findFirst()
                    .orElseThrow(() -> new AssertionError("No title field"));
            title.setValue("Lager am Bahnhof fertig bauen");
        });
        ctx.waitTicks(5);
        press(ctx, "task_save");
        ctx.waitTicks(10);
        JsonObject change = SENT.stream().filter(r -> r.get("aktion").getAsString().equals("aendern")).findFirst()
                .orElseThrow(() -> new AssertionError("The edit was not sent: " + SENT));
        JsonObject data = change.getAsJsonObject("daten");
        need(data.get("titel").getAsString().equals("Lager am Bahnhof fertig bauen") && data.getAsJsonArray("material").size() == 2,
                "wrong edit: " + data);
        ctx.takeScreenshot("aufgabe-geaendert");
        // Die angepinnte Liste frei verschieben.
        ctx.runOnClient(mc -> Settings.setOption("tasksPinned", "free"));
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).open("settings"));
        ctx.waitTicks(5);
        press(ctx, "tasks_pin_move");
        ctx.takeScreenshot("liste-vorher");
        String before = ctx.computeOnClient(mc -> Settings.option("tasksPinX", "") + "/" + Settings.option("tasksPinY", ""));
        // Ohne gemerkte Stelle liegt die Liste in der Mitte.
        double[] size = ctx.computeOnClient(mc -> new double[] {mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight()});
        cursor(ctx, size[0] / 2, size[1] / 2);
        ctx.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
        cursor(ctx, size[0] / 4, size[1] / 4);
        ctx.waitTicks(3);
        ctx.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitTicks(5);
        ctx.takeScreenshot("liste-verschoben");
        String after = ctx.computeOnClient(mc -> Settings.option("tasksPinX", "") + "/" + Settings.option("tasksPinY", ""));
        need(!after.equals(before), "the list did not move: " + before + " -> " + after);
        System.out.println("[Funktionen] Liste: " + before + " -> " + after);
        ctx.setScreen(() -> null);
        ctx.waitTicks(5);
        ctx.takeScreenshot("liste-im-spiel");
    }

    private static HttpServer pictures() {
        try {
            BufferedImage image = new BufferedImage(800, 500, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            g.setColor(new Color(0x6FA8DC));
            g.fillRect(0, 0, 800, 500);
            g.setColor(new Color(0x5B8C3A));
            g.fillRect(0, 320, 800, 180);
            g.setColor(new Color(0xA0432F));
            g.fillPolygon(new int[] {220, 400, 580}, new int[] {220, 100, 220}, 3);
            g.setColor(new Color(0xC8B478));
            g.fillRect(250, 220, 300, 140);
            g.dispose();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(image, "png", bytes);
            byte[] png = bytes.toByteArray();
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                boolean right = exchange.getRequestURI().getPath().startsWith("/s26/blobs/bild")
                        && "Bearer test".equals(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.sendResponseHeaders(right ? 200 : 404, right ? png.length : -1);
                if (right) exchange.getResponseBody().write(png);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void press(ClientGameTestContext ctx, String id) {
        ctx.runOnClient(mc -> {
            if (!((MapScreen) mc.gui.screen()).press(id, 0.5)) throw new AssertionError("Nothing to press: " + id);
        });
        ctx.waitTicks(8);
    }

    private static void cursor(ClientGameTestContext ctx, double x, double y) {
        double scale = ctx.computeOnClient(mc -> (double) mc.getWindow().getGuiScale());
        ctx.getInput().setCursorPos(x * scale, y * scale);
        ctx.waitTick();
    }

    private static void click(ClientGameTestContext ctx, double x, double y) {
        cursor(ctx, x, y);
        ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
    }

    private static void need(boolean right, String what) {
        if (!right) throw new AssertionError("Function scene: " + what);
    }
}
