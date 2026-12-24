package io.github.josuam.highresmap.test;

import com.google.gson.JsonObject;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.friends.FriendsFeature;
import io.github.josuam.highresmap.report.ReportFeature;
import io.github.josuam.highresmap.report.ReportScreen;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/**
 * M4d: die Vorschau des Fehlerberichts (gesendet wird im Test nichts) und die Ebene „Xaero-Freunde“ mit nachgebildeten
 * Freunden. Der Bericht landet als {@code meldung.json} im Laufverzeichnis, zum Prüfen gegen den Kartenserver.
 */
final class MeldungScene {
    private MeldungScene() {}

    static void run(ClientGameTestContext ctx) {
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            world.getServer().runCommand("gamemode creative @a");
            ctx.runOnClient(mc -> { Settings.view = true; Settings.mini = false; Settings.save(); });
            ctx.waitFor(mc -> HighResMapClient.store() != null && HighResMapClient.scannedChunks() > 30, 1200);
            ctx.waitTicks(40);
            friends(ctx);
            report(ctx);
        }
        ctx.setScreen(() -> null);
        System.out.println("[MapTest] Report preview and friends layer work");
    }

    private static void friends(ClientGameTestContext ctx) {
        double[] at = ctx.computeOnClient(mc -> new double[]{mc.player.getX(), mc.player.getZ()});
        FriendsFeature.useSource(() -> List.of(
                new FriendsFeature.Friend(new UUID(1, 2), at[0] + 24, at[1] - 16, "minecraft:overworld"),
                new FriendsFeature.Friend(new UUID(3, 4), at[0] - 24, at[1] + 16, "minecraft:the_nether")));
        ctx.setScreen(MapScreen::new);
        ctx.waitTicks(40);
        // Nur der Freund in der gezeigten Dimension darf zu sehen sein.
        ctx.takeScreenshot("freunde-karte");
        // Der Schalter und der Knopf für den Fehlerbericht stehen am Ende der Einstellungen.
        ctx.setScreen(() -> null);
        ctx.runOnClient(mc -> HighResMapClient.requestMap("settings"));
        ctx.waitFor(mc -> mc.gui.screen() instanceof MapScreen, 100);
        ctx.waitTicks(5);
        int[] size = ctx.computeOnClient(mc -> new int[]{mc.getWindow().getGuiScaledWidth(), (int) mc.getWindow().getGuiScale()});
        ctx.getInput().setCursorPos((size[0] - 60) * size[1], 120 * size[1]);
        for (int i = 0; i < 30; i++) ctx.getInput().scroll(-4);
        ctx.waitTicks(10);
        ctx.takeScreenshot("freunde-einstellungen");
        ctx.setScreen(() -> null);
        FriendsFeature.useSource(null);
    }

    private static void report(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> ReportFeature.open(null));
        ctx.waitFor(mc -> mc.gui.screen() instanceof ReportScreen screen && screen.data() != null, 1200);
        ctx.waitTicks(10);
        ctx.takeScreenshot("meldung-vorschau");
        ctx.getInput().setCursorPos(200, 200);
        for (int i = 0; i < 12; i++) ctx.getInput().scroll(-4);
        ctx.waitTicks(10);
        ctx.takeScreenshot("meldung-vorschau-log");
        JsonObject data = ctx.computeOnClient(mc -> ((ReportScreen) mc.gui.screen()).data());
        String log = data.get("log").getAsString();
        String home = System.getProperty("user.home");
        if (data.getAsJsonArray("modliste").size() < 5) throw new AssertionError("Mod list missing: " + data.get("modliste"));
        // Ein langes Log wird vorn gekürzt; auf einem ausgelasteten Rechner ist es schon im Test so lang.
        if (!log.contains("Loading Minecraft") && log.length() < 100 * 1024) throw new AssertionError("Log missing: " + log.length());
        if (log.contains("[CHAT]")) throw new AssertionError("Chat lines in the report");
        if (data.toString().contains(home)) throw new AssertionError("The home folder is in the report");
        int bytes = data.toString().getBytes(StandardCharsets.UTF_8).length;
        if (bytes > 256 * 1024) throw new AssertionError("Report too large: " + bytes);
        try {
            Files.writeString(Path.of("meldung.json"), data.toString());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
