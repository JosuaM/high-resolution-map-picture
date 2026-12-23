package io.github.josuam.highresmap.test;

import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Messung;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Region;
import io.github.josuam.highresmap.panel.SearchPanel;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareConfig;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/**
 * Wie scharf die Karte je Zoomstufe ist: feines Gelände (Wege, Häuser mit Dachkanten), angesehen auf den Stufen zwischen
 * „nah“ und „ganz weit“. Aufruf: {@code ./gradlew runClientGameTest -Pzoom}.
 */
final class ZoomScene {
    private static final String LAYER = "minecraft_overworld";

    static void run(ClientGameTestContext ctx) {
        ctx.getInput().resizeWindow(1920, 1080);
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            ctx.setScreen(() -> null);
            ctx.waitTicks(40);
            ctx.runOnClient(mc -> { Settings.enabled = true; Settings.view = true; Settings.lighting = true; Settings.save(); });
            ctx.waitFor(mc -> HighResMapClient.store() != null && HighResMapClient.scannedChunks() > 50, 2400);
            try {
                generate(ctx.computeOnClient(mc -> HighResMapClient.store()));
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            ctx.setScreen(MapScreen::new);
            ctx.waitTick();
            ctx.runOnClient(mc -> {
                try {
                    var show = MapScreen.class.getDeclaredMethod("showLayer", String.class);
                    show.setAccessible(true);
                    show.invoke(mc.gui.screen(), LAYER + MapStore.SHARED);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            });
            double scale = ctx.computeOnClient(mc -> (double) mc.getWindow().getGuiScale());
            // Bildschirmpunkte je Block, in den Schritten des Mausrads (1,32) von knapp unter „nah“ bis weit draußen.
            double[] pixels = {1.3, 0.98, 0.56, 0.32, 0.18, 0.08};
            for (int i = 0; i < pixels.length; i++) {
                double zoom = pixels[i] / scale;
                ctx.runOnClient(mc -> MapScreen.lookAt(300, -300, zoom));
                ctx.waitTick();
                int done = 0, waited = 0;
                while (done < 5 && waited < 600) {
                    ctx.waitTick();
                    waited++;
                    done = ctx.computeOnClient(mc -> Messung.karteUnscharf()) == 0 ? done + 1 : 0;
                }
                var report = ctx.computeOnClient(mc -> Messung.bericht());
                System.out.println("[Zoom] " + pixels[i] + " Punkte je Block: scharf nach " + waited + " Ticks, Kachel "
                        + report.get("stueck_kachel_mitte_ms").getAsString() + " ms, Texturen " + report.get("textur_mb").getAsString() + " MB");
                ctx.takeScreenshot("zoom-" + i);
            }
            menues(ctx);
        }
    }

    /**
     * Die Seitenfelder: „Teilen“ (ein Knopf zeigt nach dem Klick seine neue Beschriftung) und die Suche mit Kopf und Clan-Tag
     * gegen einen nachgestellten Kartenserver auf diesem Rechner.
     */
    private static void menues(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).open("share"));
        ctx.waitTicks(5);
        ctx.takeScreenshot("teilen-1");
        ctx.runOnClient(mc -> ((MapScreen) mc.gui.screen()).press("tempo", 0.5));
        ctx.waitTicks(5);
        ctx.takeScreenshot("teilen-2-anderes-tempo");
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        byte[] answer = ("{\"treffer\":[{\"name\":\"JosuaM\",\"uuid\":null,\"clan\":{\"tag\":\"INSL\",\"farbe\":\"#7ee04a\"},\"insel\":true,\"gespielt\":true},"
                + "{\"name\":\"Josua_2\",\"uuid\":null,\"clan\":{\"tag\":\"GOLD\",\"farbe\":\"#a878ff\"},\"insel\":false,\"gespielt\":null},"
                + "{\"name\":\"xJosuaLangerName\",\"uuid\":null,\"clan\":null,\"insel\":false,\"gespielt\":null}],\"quelle\":\"ok\"}")
                .getBytes(StandardCharsets.UTF_8);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(exchange.getRequestURI().getPath().endsWith("/spielersuche") ? 200 : 404, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            ctx.runOnClient(mc -> {
                try {
                    // Die Suche gibt es nur für Angemeldete: eine Anmeldung und eine Zeile nur für dieses Bild.
                    ShareConfig.line = "http://127.0.0.1:" + port + "/s26/#test";
                    var access = Members.class.getDeclaredField("access");
                    access.setAccessible(true);
                    access.set(null, new Members.Access("s26", "test"));
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
                SearchPanel.ask("josua");
                ((MapScreen) mc.gui.screen()).open("search");
            });
            ctx.waitTicks(60);
            ctx.takeScreenshot("suche");
        } finally {
            server.stop(0);
            // Die folgenden Tests beginnen ohne Zeile.
            ctx.runOnClient(mc -> ShareConfig.line = "");
        }
    }

    private static void generate(MapStore store) throws IOException {
        short grass = block(store, "grass", 0xFF5B8C3A), path = block(store, "path", 0xFFC8B478), roof = block(store, "roof", 0xFFA0432F),
                wall = block(store, "wall", 0xFFB8B8B8), leaves = block(store, "leaves", 0xFF2F5F25);
        for (int rz = -5; rz < 4; rz++) {
            for (int rx = -6; rx < 7; rx++) {
                Region region = new Region(rx, rz);
                short[] id = new short[3], height = new short[3];
                int[] tint = new int[3];
                for (int z = 0; z < Region.SIZE; z++) {
                    for (int x = 0; x < Region.SIZE; x++) {
                        int wx = rx * Region.SIZE + x, wz = rz * Region.SIZE + z;
                        int y = 70 + (int) (Math.sin(wx / 97.0) * Math.cos(wz / 131.0) * 6);
                        Arrays.fill(id, (short) 0);
                        short top = grass;
                        // Wege zwei Blöcke breit, dazwischen Häuser mit hellem Rand und Bäume.
                        int hx = Math.floorMod(wx, 48), hz = Math.floorMod(wz, 48);
                        if (hx < 2 || hz < 2) top = path;
                        else if (hx >= 8 && hx < 24 && hz >= 8 && hz < 20) {
                            boolean rim = hx == 8 || hx == 23 || hz == 8 || hz == 19;
                            top = rim ? wall : roof;
                            y += rim ? 4 : hz < 14 ? 6 : 5;
                        } else if (((wx >> 2) * 31 + (wz >> 2) * 17) % 13 == 0) {
                            top = leaves;
                            y += 5;
                        }
                        id[2] = top;
                        height[2] = (short) y;
                        tint[2] = 0xFFFFFF;
                        region.set(Region.index(x, z), id, height, tint);
                    }
                }
                region.write(store.root().resolve(MapStore.sharedLayer(LAYER)).resolve("r." + rx + "." + rz + ".hrm"));
            }
        }
        store.saveAll();
    }

    private static short block(MapStore store, String name, int argb) throws IOException {
        Path file = store.textureFile("zoom/" + name);
        Files.createDirectories(file.getParent());
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) image.setRGB(x, y, argb);
        ImageIO.write(image, "png", file.toFile());
        return (short) store.palette.idFor("zoom/" + name, 1, argb, name);
    }
}
