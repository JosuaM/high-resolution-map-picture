package io.github.josuam.highresmap.test;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import io.github.josuam.highresmap.share.core.Sender;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.network.chat.Component;

/**
 * Verwaltung und Suche (M4c) gegen einen Kartenserver auf diesem Rechner: {@code HRMP_SZENE=verwaltung HRMP_BETREIBER=…
 * ./gradlew runClientGameTest -Pe2e -PmapShareLine=<Datei mit der Zeile>}. Die Karte {@code probe} dort ist offen (ohne
 * Mojang-Prüfung), hat die Welt „test“ und eine Spielerquelle. Geprüft wird jeweils, was auf dem Server ankam.
 */
final class VerwaltungScene {
    private static final String ANNA = "a".repeat(32);

    private VerwaltungScene() {}

    static void run(ClientGameTestContext ctx, Path lineFile) {
        String line, operator = System.getenv("HRMP_BETREIBER");
        try {
            line = Files.readString(lineFile).trim();
        } catch (IOException e) {
            throw new AssertionError("Cannot read the line file");
        }
        URI manage = URI.create(line.substring(0, line.indexOf('#')) + "verwalten");
        ShareClient.keeping(false);
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            world.getServer().runCommand("gamemode creative @a");
            world.getServer().runCommand("tp @a 100 120 100");
            ctx.runOnClient(mc -> { Settings.view = true; Settings.mini = false; Settings.save(); });
            ctx.waitFor(mc -> HighResMapClient.store() != null && HighResMapClient.scannedChunks() > 30, 1200);

            String me = ctx.computeOnClient(mc -> mc.getUser().getProfileId().toString().replace("-", ""));
            ask(manage, operator, "{\"was\":\"besitzer\",\"uuid\":\"" + me + "\"}");
            ask(manage, operator, "{\"was\":\"mitglied\",\"uuid\":\"" + ANNA + "\",\"name\":\"Anna\"}");
            String set = ask(manage, operator, "{\"was\":\"objekt\",\"aktion\":\"anlegen\",\"typ\":\"waypoint_set\",\"daten\":{\"name\":\"Probe\",\"welt\":1,\"sichtbarkeit\":\"oeffentlich\"}}")
                    .getAsJsonObject("objekt").get("id").getAsString();
            ask(manage, operator, "{\"was\":\"objekt\",\"aktion\":\"anlegen\",\"typ\":\"waypoint\",\"daten\":{\"set\":\"" + set
                    + "\",\"titel\":\"Testbasis\",\"welt\":1,\"positionen\":{\"overworld\":{\"x\":130,\"z\":90}}}}");

            ctx.runOnClient(mc -> ShareClient.share(true, line));
            connected(ctx);

            // ----- Reiter, Übersicht, Spieler
            ctx.setScreen(MapScreen::new);
            ctx.waitTicks(10);
            expect(ctx.computeOnClient(mc -> screen(mc).tabs()).containsAll(java.util.List.of("search", "admin")), "Both tabs in the bar");
            ctx.runOnClient(mc -> screen(mc).open("admin"));
            press(ctx, "admin_players");
            ctx.takeScreenshot("verwaltung-1-spieler");
            press(ctx, "admin_mitglieder0");
            box(ctx, "hrmp_admin.basis", "Dorf am Fluss");
            press(ctx, "admin_member_save");
            server(manage, operator, "base saved", s -> "Dorf am Fluss".equals(field(s, "mitglieder", ANNA, "basis")));
            press(ctx, "admin_helper_add");
            server(manage, operator, "helper", s -> field(s, "helfer", ANNA, "uuid") != null);
            press(ctx, "admin_ban");
            press(ctx, "admin_ban");
            server(manage, operator, "banned", s -> flag(s, ANNA));
            press(ctx, "admin_unban");
            server(manage, operator, "unbanned", s -> !flag(s, ANNA));
            press(ctx, "admin_overview");
            ctx.waitTicks(20);
            ctx.takeScreenshot("verwaltung-2-uebersicht");

            // ----- Ein Rechteck auf der Karte: Sperrzone
            fromMap(ctx, "zone_lock", new int[] {60, 60, 91, 91});
            box(ctx, "hrmp_admin.area_name", "Baustelle");
            press(ctx, "admin_create");
            ctx.waitFor(mc -> Members.objects().of("zone").size() == 1, 400);
            ctx.waitTicks(20);
            ctx.takeScreenshot("verwaltung-3-sperrzone");
            press(ctx, "admin_remove_lock0");
            press(ctx, "admin_remove_lock0");
            ctx.waitFor(mc -> Members.objects().of("zone").isEmpty(), 400);

            // ----- Löschzone (mit Rückfrage) und wieder aufheben
            fromMap(ctx, "zone_delete", new int[] {200, 200, 231, 231});
            press(ctx, "admin_create");
            ctx.waitTicks(40);
            expect(areas(ask(manage, operator, "{\"was\":\"stand\"}")) == 0, "One click does not delete");
            press(ctx, "admin_create");
            server(manage, operator, "delete zone", s -> areas(s) == 1);
            ctx.waitTicks(20);
            press(ctx, "admin_remove_delete0");
            press(ctx, "admin_remove_delete0");
            server(manage, operator, "delete zone removed", s -> areas(s) == 0);

            // ----- Ein öffentliches Gebiet dazu: der Server trennt und die Mod verbindet sich neu
            connected(ctx);
            fromMap(ctx, "area_public", new int[] {320, 320, 351, 351});
            box(ctx, "hrmp_admin.area_name", "Markt");
            box(ctx, "hrmp_admin.from", "60");
            box(ctx, "hrmp_admin.to", "120");
            press(ctx, "admin_create");
            server(manage, operator, "public area", s -> {
                JsonArray list = s.getAsJsonArray("welten").get(0).getAsJsonObject().getAsJsonArray("gebiete");
                if (list.size() != 2) return false;
                JsonObject added = list.get(1).getAsJsonObject();
                return "Markt".equals(added.get("name").getAsString()) && added.getAsJsonObject("hoehe").get("bis").getAsInt() == 120;
            });
            ctx.setScreen(() -> null);
            connected(ctx);

            // ----- Suche: über den Befehl, Profil mit Rückfrage, Wegpunkt
            ctx.runOnClient(mc -> mc.player.connection.sendCommand("map player Ann"));
            ctx.waitFor(mc -> mc.gui.screen() instanceof MapScreen, 200);
            ctx.waitTicks(40);
            ctx.takeScreenshot("verwaltung-4-suche");
            press(ctx, "player0");
            ctx.waitFor(mc -> mc.gui.screen() instanceof ConfirmLinkScreen, 100);
            ctx.waitTicks(5);
            ctx.takeScreenshot("verwaltung-5-profil");
            ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
            ctx.waitFor(mc -> mc.gui.screen() instanceof MapScreen, 100);
            ctx.runOnClient(mc -> screen(mc).open("search"));
            box(ctx, "hrmp_admin.search.hint", "Testb");
            ctx.waitTicks(10);
            press(ctx, "point0");
            ctx.waitTicks(10);
            ctx.takeScreenshot("verwaltung-6-wegpunkt");
            ctx.setScreen(() -> null);
            ctx.runOnClient(mc -> mc.player.connection.sendCommand("map admin"));
            ctx.waitFor(mc -> mc.gui.screen() instanceof MapScreen, 200);
            ctx.waitTicks(20);
            press(ctx, "admin_access");
            ctx.takeScreenshot("verwaltung-7-zugang");
            ctx.setScreen(() -> null);
            ctx.runOnClient(mc -> ShareClient.share(false, null));
            ctx.waitTicks(20);
        }
        System.out.println("[MapAdmin] Management and search work against the map server");
    }

    private static MapScreen screen(net.minecraft.client.Minecraft mc) {
        return (MapScreen) mc.gui.screen();
    }

    private static void connected(ClientGameTestContext ctx) {
        ctx.waitTicks(40);
        ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED && Members.access() != null && "besitzer".equals(ShareClient.rights()), 2400);
        ctx.waitTicks(20);
    }

    /** Wartet, bis der Knopf da ist, und drückt ihn einmal. */
    private static void press(ClientGameTestContext ctx, String id) {
        ctx.waitFor(mc -> mc.gui.screen() instanceof MapScreen screen && screen.press(id, 0.5), 400);
        ctx.waitTicks(10);
    }

    /** Ein Rechteck auswählen, rechts hineinklicken und den Eintrag wählen. */
    private static void fromMap(ClientGameTestContext ctx, String entry, int[] rect) {
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(10);
        ctx.runOnClient(mc -> {
            MapScreen screen = screen(mc);
            screen.centerOn((rect[0] + rect[2]) / 2.0, (rect[1] + rect[3]) / 2.0);
            Settings.selection = rect.clone();
            screen.openMenu(screen.screenX((rect[0] + rect[2]) / 2.0), screen.screenZ((rect[1] + rect[3]) / 2.0), false);
        });
        ctx.waitTicks(5);
        expect(ctx.computeOnClient(mc -> screen(mc).menu()).contains(entry), "Menu entry " + entry);
        press(ctx, entry);
    }

    private static void box(ClientGameTestContext ctx, String hint, String value) {
        ctx.waitFor(mc -> mc.gui.screen() instanceof MapScreen screen && find(screen, Component.translatable(hint).getString()) != null, 400);
        ctx.runOnClient(mc -> find(screen(mc), Component.translatable(hint).getString()).setValue(value));
        ctx.waitTicks(5);
    }

    private static EditBox find(MapScreen screen, String hint) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof EditBox box && box.getMessage().getString().equals(hint)) return box;
        }
        return null;
    }

    private static JsonObject ask(URI manage, String operator, String body) {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = client.send(HttpRequest.newBuilder(manage).header("Authorization", "Bearer " + operator)
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() != 200) throw new AssertionError("Map server: " + answer.statusCode() + " " + answer.body());
            return JsonParser.parseString(answer.body()).getAsJsonObject();
        } catch (IOException | InterruptedException e) {
            throw new AssertionError("Map server not reachable: " + e);
        }
    }

    private static void server(URI manage, String operator, String what, Predicate<JsonObject> holds) {
        for (int i = 0; i < 100; i++) {
            if (holds.test(ask(manage, operator, "{\"was\":\"stand\"}"))) return;
            sleep();
        }
        throw new AssertionError("Not on the map server: " + what);
    }

    private static void sleep() {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            throw new AssertionError("Interrupted");
        }
    }

    private static String field(JsonObject stand, String list, String uuid, String field) {
        for (JsonElement e : stand.getAsJsonArray(list)) {
            JsonObject o = e.getAsJsonObject();
            if (o.get("uuid").getAsString().equals(uuid)) return o.has(field) ? o.get(field).getAsString() : null;
        }
        return null;
    }

    private static boolean flag(JsonObject stand, String uuid) {
        for (JsonElement e : stand.getAsJsonArray("spieler")) {
            JsonObject o = e.getAsJsonObject();
            if (o.get("uuid").getAsString().equals(uuid)) return o.get("gesperrt").getAsBoolean();
        }
        return false;
    }

    private static int areas(JsonObject stand) {
        return stand.getAsJsonArray("gebiete").size();
    }

    private static void expect(boolean good, String what) {
        if (!good) throw new AssertionError(what);
    }
}
