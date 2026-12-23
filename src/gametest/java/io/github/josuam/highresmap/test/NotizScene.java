package io.github.josuam.highresmap.test;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.ModLanguage;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SharedMap;
import io.github.josuam.highresmap.feature.Requests;
import io.github.josuam.highresmap.help.HelpFeature;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.network.chat.Component;

/** -Pnotizen: Namen beim Draufzeigen, Verfolgen per Klick, Trackpad-Zoom, feste Sprache und der Hilferuf nach AFK-Tod. */
final class NotizScene {
    private NotizScene() {}

    static void run(ClientGameTestContext ctx) {
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            ctx.runOnClient(mc -> { Settings.view = true; Settings.mini = false; Settings.save(); });
            ctx.waitTicks(100);
            double[] me = ctx.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getZ()});
            ctx.runOnClient(mc -> SharedMap.playersForTest(List.of(new SharedMap.Player("Richard__Batsbak", "overworld", me[0] + 60, me[1] + 30, false))));
            ctx.setScreen(MapScreen::new);
            ctx.waitTicks(40);
            // Die Karte geht bei dir auf; die andere Person steht 60 Blöcke östlich und 30 südlich.
            double[] spot = ctx.computeOnClient(mc -> {
                MapScreen map = (MapScreen) mc.gui.screen();
                double scale = mc.getWindow().getGuiScale();
                return new double[] {map.screenX(me[0] + 60) * scale, map.screenZ(me[1] + 30) * scale};
            });
            ctx.getInput().setCursorPos(spot[0], spot[1]);
            ctx.waitTicks(5);
            ctx.takeScreenshot("notiz-name");
            ctx.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
            ctx.waitTicks(5);
            double[] centre = MapScreen.center();
            if (Math.abs(centre[0] - (me[0] + 60)) > 2 || Math.abs(centre[1] - (me[1] + 30)) > 2) {
                throw new AssertionError("The map does not follow the clicked player: " + centre[0] + " " + centre[1]);
            }
            ctx.takeScreenshot("notiz-folgt");
            double before = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).zoom());
            ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).pinch(1.5f));
            double after = ctx.computeOnClient(mc -> ((MapScreen) mc.gui.screen()).zoom());
            if (after <= before) throw new AssertionError("Pinching does not zoom: " + before + " " + after);
            // Neu geöffnet steht wieder die eigene Stelle in der Mitte.
            ctx.setScreen(() -> null);
            ctx.setScreen(MapScreen::new);
            ctx.waitTicks(5);
            if (Math.abs(MapScreen.center()[0] - me[0]) > 2) throw new AssertionError("The map does not open on you");
            ctx.runOnClient(mc -> ModLanguage.choose("de_de"));
            ctx.runOnClient(mc -> {
                String words = Component.translatable("high_resolution_map_picture.screen.current").getString();
                if (!words.equals("(Aktuell)")) throw new AssertionError("The chosen language does not apply: " + words);
            });
            ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).open("settings"));
            ctx.waitTicks(10);
            ctx.takeScreenshot("notiz-einstellungen-deutsch");
            ctx.runOnClient(mc -> ModLanguage.choose(""));
            ctx.setScreen(() -> null);
            SharedMap.playersForTest(List.of());

            // Zehn Sekunden still, dann „sterben“: nach dem Countdown geht der Ruf für diesen Todespunkt an den Server.
            AtomicReference<JsonObject> asked = new AtomicReference<>();
            Requests.useServer(request -> {
                asked.set(request);
                JsonObject ok = new JsonObject();
                ok.addProperty("ok", true);
                return CompletableFuture.completedFuture(ok);
            });
            ctx.waitTicks(260);
            JsonObject object = new JsonObject();
            object.addProperty("id", "death_test");
            object.addProperty("rev", 1);
            JsonObject answer = new JsonObject();
            answer.add("objekt", object);
            ctx.runOnClient(mc -> HelpFeature.died(CompletableFuture.completedFuture(answer)));
            ctx.waitTicks(100);
            ctx.takeScreenshot("notiz-hilferuf-laeuft");
            ctx.waitFor(mc -> asked.get() != null, 1200);
            if (!"hilfe".equals(asked.get().get("aktion").getAsString())) throw new AssertionError("Wrong request: " + asked.get());
            // Mit Bewegung: kein Ruf.
            asked.set(null);
            ctx.waitTicks(260);
            ctx.runOnClient(mc -> HelpFeature.died(CompletableFuture.completedFuture(answer)));
            ctx.waitTicks(60);
            ctx.getInput().pressKey(InputConstants.KEY_W);
            ctx.waitTicks(600);
            if (asked.get() != null) throw new AssertionError("Moving does not cancel the call for help");
            System.out.println("[Notizen] Names, following, pinch, language and the call for help work");
        } finally {
            Requests.useServer(null);
            SharedMap.playersForTest(List.of());
            ctx.runOnClient(mc -> ModLanguage.choose(""));
        }
    }
}
