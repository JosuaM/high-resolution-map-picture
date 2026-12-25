package io.github.josuam.milosmap.test;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.milosmap.MapScreen;
import io.github.josuam.milosmap.Settings;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;

/**
 * Tempo und Zusammenspiel mit Xaero: derselbe Flug über neues Gelände, einmal mit abgeschalteter und einmal mit
 * eingeschalteter Mod; mit {@code -PfremdMods=<Ordner mit Xaero>} zusätzlich dasselbe neben Xaero, dazu dessen echte
 * Wegpunkte und doppelt belegte Tasten. Aufruf: {@code ./gradlew runClientGameTest -Pvergleich [-PfremdMods=…]}.
 */
final class XaeroScene {
    private XaeroScene() {}

    private static final List<Long> TICKS = new ArrayList<>();
    private static long started;
    private static boolean measuring;

    static void run(ClientGameTestContext ctx) {
        boolean xaero = FabricLoader.getInstance().isModLoaded("xaerominimap");
        ClientTickEvents.START_CLIENT_TICK.register(mc -> started = System.nanoTime());
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (measuring) TICKS.add(System.nanoTime() - started);
        });
        ctx.getInput().resizeWindow(1600, 900);
        try (TestSingleplayerContext world = ctx.worldBuilder().setUseConsistentSettings(false).create()) {
            var server = world.getServer();
            server.runCommand("gamemode spectator @a");
            ctx.setScreen(() -> null);
            ctx.waitTicks(200);
            // Abwechselnd und zweimal, damit Aufwärmen nicht einer Seite zugutekommt; jedes Mal neues Gelände.
            int strip = 1;
            for (int round = 0; round < 2; round++) {
                for (boolean on : new boolean[] {false, true}) {
                    ctx.runOnClient(mc -> { Settings.enabled = on; Settings.view = on; Settings.save(); });
                    flight(ctx, world, (xaero ? "mit Xaero" : "ohne Xaero") + ", Milo’s Map " + (on ? "an" : "aus"), strip++ * 2000);
                }
            }
            ctx.takeScreenshot("vergleich-hud");
            ctx.setScreen(() -> new MapScreen());
            ctx.waitTicks(100);
            ctx.takeScreenshot("vergleich-karte");
            ctx.setScreen(() -> null);
            keys(ctx);
            if (xaero) {
                ctx.getInput().pressKey(InputConstants.KEY_M);
                ctx.waitTicks(100);
                ctx.takeScreenshot("vergleich-xaero-karte");
                ctx.setScreen(() -> null);
                WaypointScene.realXaero(ctx, world);
            }
        }
    }

    private static void flight(ClientGameTestContext ctx, TestSingleplayerContext world, String name, int z) {
        world.getServer().runCommand("tp @a 0 140 " + z + " -90 40");
        ctx.waitTicks(100);
        TICKS.clear();
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        long cpu = os.getProcessCpuTime();
        measuring = true;
        for (int i = 1; i <= 120; i++) {
            world.getServer().runCommand("tp @a " + i * 8 + " 140 " + z + " -90 40");
            ctx.waitTicks(3);
        }
        measuring = false;
        long[] times = ctx.computeOnClient(mc -> TICKS.stream().mapToLong(Long::longValue).toArray());
        Arrays.sort(times);
        System.out.printf("[Vergleich] %s: %d Takte, Mittel %.2f ms, 95 %% %.2f ms, 99 %% %.2f ms, max %.1f ms, Rechenzeit %.1f s%n", name,
                times.length, Arrays.stream(times).average().orElse(0) / 1e6, times[times.length * 95 / 100] / 1e6,
                times[times.length * 99 / 100] / 1e6, times[times.length - 1] / 1e6, (os.getProcessCpuTime() - cpu) / 1e9);
    }

    private static void keys(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> {
            for (KeyMapping own : mc.options.keyMappings) {
                if (!own.getName().contains("milos") || own.isUnbound()) continue;
                for (KeyMapping other : mc.options.keyMappings) {
                    if (other != own && !other.getName().contains("milos") && other.saveString().equals(own.saveString()))
                        System.out.println("[Vergleich] Taste doppelt: " + own.getName() + " und " + other.getName() + " (" + own.saveString() + ")");
                }
            }
        });
    }
}
