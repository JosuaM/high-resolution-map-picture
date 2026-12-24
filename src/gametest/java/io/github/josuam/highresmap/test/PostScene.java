package io.github.josuam.highresmap.test;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.highresmap.HighResMapClient;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.resources.language.I18n;

/**
 * -Pe2e -Pm5 with -PmapShareLine: Postfach, Zeichnen, Tag/Nacht und Tickets gegen einen Kartenserver auf diesem Rechner. Ein
 * zweiter Spieler ist ein zweiter {@link Sender} (die Testkarte prüft keine Ausweise). Neben der Datei mit der Zeile liegen
 * {@code .owner} (Betreiberschlüssel) und {@code .ticket} (Ticket-Geheimnis) des Testservers.
 */
final class PostScene {
    private static final UUID FRIEND = UUID.fromString("00000000-0000-4000-8000-000000000042");
    private static final String FRIEND_ID = FRIEND.toString().replace("-", "");

    private PostScene() {}

    static void run(ClientGameTestContext ctx, Path lineFile) {
        String line, owner, secret;
        try {
            line = Files.readString(lineFile).trim();
            owner = Files.readString(lineFile.resolveSibling(lineFile.getFileName() + ".owner")).trim();
            secret = Files.readString(lineFile.resolveSibling(lineFile.getFileName() + ".ticket")).trim();
        } catch (IOException e) {
            throw new AssertionError("Cannot read the line file");
        }
        URI map = URI.create(line.substring(0, line.indexOf('#')).replaceAll("/$", ""));
        ShareClient.keeping(false);
        ShareClient.comparing(false);
        Sender friend = null;
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            world.getServer().runCommand("gamemode creative @a");
            world.getServer().runCommand("time set 1000");
            ctx.runOnClient(mc -> {
                Settings.view = true;
                Settings.mini = false;
                Settings.save();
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

            mail(ctx, friend, me);
            ticket(ctx, map, secret);
            drawing(ctx, friend);
            night(ctx, world);
        } finally {
            if (friend != null) friend.close();
            ctx.runOnClient(mc -> ShareClient.stop());
        }
        System.out.println("[MapMail] Messages, mute, ticket, drawing and night work");
    }

    // ----- Postfach ----------------------------------------------------------------------------------------------------------

    private static void mail(ClientGameTestContext ctx, Sender friend, String me) {
        need(say(ctx, friend, "Hallo! Treffen wir uns heute Abend am Bahnhof? Ich bringe Schienen mit.", me), "message from the friend");
        ctx.waitFor(mc -> !Members.objects().of("inbox").isEmpty(), 600);
        ctx.waitTicks(60);
        ctx.setScreen(() -> null);
        ctx.takeScreenshot("post-hinweis");

        ctx.runOnClient(mc -> HighResMapClient.requestMap("inbox"));
        ctx.waitFor(mc -> mc.gui.screen() instanceof MapScreen, 100);
        ctx.waitTicks(20);
        ctx.takeScreenshot("post-eingang");
        String id = ctx.computeOnClient(mc -> Members.objects().of("inbox").getFirst().get("id").getAsString());
        press(ctx, "mail_" + id);
        ctx.waitFor(mc -> !Members.objects().of("inbox").getFirst().getAsJsonObject("daten").get("gelesenAm").isJsonNull(), 600);
        ctx.waitTicks(10);
        ctx.takeScreenshot("post-offen");
        press(ctx, "mail_reply");
        ctx.waitTicks(10);
        type(ctx, "hrmp_inbox.text", "Gern, um 20 Uhr. Bis dann!");
        ctx.waitTicks(10);
        ctx.takeScreenshot("post-schreiben");
        press(ctx, "mail_send");
        ctx.waitFor(mc -> Members.objects().of("inbox").size() == 2, 600);
        ctx.waitTicks(10);
        ctx.takeScreenshot("post-gesendet-meldung");
        press(ctx, "mail_sent");
        ctx.takeScreenshot("post-gesendet");

        press(ctx, "mail_write");
        ctx.waitTicks(20);
        ctx.takeScreenshot("post-schreiben-empfaenger");

        press(ctx, "mail_inbox");
        press(ctx, "mail_" + id);
        press(ctx, "mail_mute");
        ctx.waitTicks(40);
        ctx.takeScreenshot("post-stumm");
        need(!say(ctx, friend, "Noch eine Nachricht", me), "a muted sender still got through");
        press(ctx, "mail_unmute_" + FRIEND_ID);
        ctx.waitTicks(40);
        need(say(ctx, friend, "Wieder da", me), "after unmuting");

        press(ctx, "mail_all");
        ctx.takeScreenshot("post-alle-vorher");
        press(ctx, "mail_load");
        ctx.waitTicks(40);
        ctx.takeScreenshot("post-alle");
        ctx.setScreen(() -> null);
    }

    /** Der zweite Spieler schreibt; {@code false}, wenn der Server es ablehnt. */
    private static boolean say(ClientGameTestContext ctx, Sender friend, String text, String to) {
        JsonObject data = new JsonObject();
        data.addProperty("empfaenger", to);
        data.addProperty("text", text);
        JsonObject request = new JsonObject();
        request.addProperty("aktion", "anlegen");
        request.addProperty("typ", "inbox");
        request.add("daten", data);
        var answer = friend.object(request);
        ctx.waitFor(mc -> answer.isDone(), 600);
        return answer.join().get("ok").getAsBoolean();
    }

    // ----- Tickets ---------------------------------------------------------------------------------------------------------

    private static void ticket(ClientGameTestContext ctx, URI map, String secret) {
        String id = "test-" + System.currentTimeMillis();
        long now = System.currentTimeMillis();
        JsonObject pass = new JsonObject();
        pass.addProperty("name", "Inselbot");
        pass.addProperty("t", "dienst");
        pass.addProperty("karte", "probe");
        pass.addProperty("iat", now);
        pass.addProperty("exp", now + 60_000);
        JsonObject body = new JsonObject();
        body.addProperty("was", "ticket");
        body.addProperty("ticketId", id);
        body.addProperty("art", "Frage");
        body.addProperty("discordId", "123456789012345678");
        body.addProperty("discordName", "DiscordGast");
        body.addProperty("text", "Wie komme ich auf die Karte?\nIch sehe nur Schwarz.");
        body.addProperty("erstellt", Instant.now().toString().substring(0, 19) + "Z");
        body.addProperty("minecraftName", "GastSpieler");
        try (HttpClient http = HttpClient.newHttpClient()) {
            Base64.Encoder base = Base64.getUrlEncoder().withoutPadding();
            String payload = base.encodeToString(pass.toString().getBytes(StandardCharsets.UTF_8));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String token = payload + "." + base.encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
            HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(map + "/dienst")).header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
            need(answer.body().contains("angenommen"), "ticket: " + answer.statusCode() + " " + answer.body());
        } catch (Exception e) {
            throw new AssertionError("Cannot post the ticket: " + e);
        }
        Path told = FabricLoader.getInstance().getGameDir().resolve("high-resolution-map-picture").resolve("tickets-gemeldet.txt");
        ctx.waitFor(mc -> {
            try {
                return Files.exists(told) && Files.readAllLines(told).contains(id);
            } catch (IOException e) {
                return false;
            }
        }, 600);
        ctx.waitTicks(10);
        ctx.takeScreenshot("post-ticket");
    }

    // ----- Zeichnen ----------------------------------------------------------------------------------------------------------

    private static int drawings(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> Members.objects().of("drawing").size());
    }

    private static void drawing(ClientGameTestContext ctx, Sender friend) {
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(20);
        ctx.takeScreenshot("zeichnen-knopf");
        tool(ctx, 0);
        stroke(ctx, new double[][] {{150, 90}, {175, 70}, {200, 95}, {225, 70}, {250, 90}});
        ctx.waitFor(mc -> Members.objects().of("drawing").size() == 1, 600);
        tool(ctx, 2);
        stroke(ctx, new double[][] {{140, 160}, {200, 160}, {260, 160}});
        ctx.waitFor(mc -> Members.objects().of("drawing").size() == 2, 600);
        tool(ctx, 5);
        swatch(ctx, 4);
        tool(ctx, 3);
        stroke(ctx, new double[][] {{270, 100}, {300, 130}, {330, 150}});
        ctx.waitFor(mc -> Members.objects().of("drawing").size() == 3, 600);
        ctx.waitTicks(10);
        ctx.takeScreenshot("zeichnen-drei");

        JsonObject data = new JsonObject();
        Integer world = ctx.computeOnClient(mc -> Members.world());
        data.addProperty("welt", world);
        data.addProperty("dimension", "overworld");
        data.addProperty("form", "freihand");
        data.addProperty("farbe", "#ffff55");
        data.addProperty("breite", 2);
        int[] at = ctx.computeOnClient(mc -> new int[] {mc.player.getBlockX(), mc.player.getBlockZ()});
        var points = new com.google.gson.JsonArray();
        for (int i = 0; i < 6; i++) {
            var point = new com.google.gson.JsonArray();
            point.add(at[0] - 60 + i * 12);
            point.add(at[1] + 40 + (i % 2) * 10);
            points.add(point);
        }
        data.add("punkte", points);
        JsonObject request = new JsonObject();
        request.addProperty("aktion", "anlegen");
        request.addProperty("typ", "drawing");
        request.add("daten", data);
        var answer = friend.object(request);
        ctx.waitFor(mc -> answer.isDone(), 600);
        need(answer.join().get("ok").getAsBoolean(), "drawing of the friend: " + answer.join());
        ctx.waitFor(mc -> Members.objects().of("drawing").size() == 4, 600);
        ctx.waitTicks(10);
        ctx.takeScreenshot("zeichnen-zweiter");

        tool(ctx, 4);
        // Rechts vom Strich des Freundes, damit nur die Linie getroffen wird.
        click(ctx, 240, 160);
        ctx.waitFor(mc -> Members.objects().of("drawing").size() == 3, 600);
        ctx.waitTicks(10);
        ctx.takeScreenshot("zeichnen-radiert");
        tool(ctx, 6);
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitTicks(5);
        ctx.takeScreenshot("zeichnen-ausgeblendet");
        need(ctx.computeOnClient(mc -> mc.gui.screen() instanceof MapScreen), "Esc closed the map instead of the tools");
        need(drawings(ctx) == 3, "drawings left: " + drawings(ctx));
        tool(ctx, 0);
        tool(ctx, 6);
        ctx.setScreen(() -> null);
    }

    private static void night(ClientGameTestContext ctx, TestSingleplayerContext world) {
        world.getServer().runCommand("time set 15000");
        ctx.waitTicks(40);
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(10);
        int[] size = ctx.computeOnClient(mc -> new int[] {mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(),
                (int) mc.getWindow().getGuiScale()});
        ctx.getInput().setCursorPos((size[0] - 15) * size[2], (size[1] - 31) * size[2]);
        ctx.waitTicks(5);
        ctx.takeScreenshot("nacht");
        ctx.setScreen(() -> null);
    }

    // ----- Bedienen --------------------------------------------------------------------------------------------------------

    private static void need(boolean right, String what) {
        if (!right) throw new AssertionError("Mail scene: " + what);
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

    private static void stroke(ClientGameTestContext ctx, double[][] path) {
        cursor(ctx, path[0][0], path[0][1]);
        ctx.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitTicks(2);
        for (int i = 1; i < path.length; i++) cursor(ctx, path[i][0], path[i][1]);
        ctx.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
    }

    /** Knopf {@code i} des Zeichnens: die Spalte rechts, die Werkzeuge links daneben. */
    private static void tool(ClientGameTestContext ctx, int i) {
        int[] at = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).rail("draw"));
        click(ctx, at[0] - i * 22 + 10, at[1] + 10);
    }

    /** Farbe {@code i}: über dem Farbknopf. */
    private static void swatch(ClientGameTestContext ctx, int i) {
        int[] at = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).rail("draw"));
        int width = ctx.computeOnClient(mc -> mc.getWindow().getGuiScaledWidth());
        click(ctx, Math.min(at[0] - 5 * 22, width - 8 * 16 - 6) + i * 16 + 7, at[1] - 10);
    }
}
