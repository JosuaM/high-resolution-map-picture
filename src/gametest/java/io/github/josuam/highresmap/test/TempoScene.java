package io.github.josuam.highresmap.test;

import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Messung;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Region;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import java.util.function.IntConsumer;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/**
 * Tempo-Messung der Karte mit großen Daten: 80 Kartenkacheln Gemeinschaftskarte (5120 × 4096 Blöcke) und ein Band eigene
 * Karte, angesehen wie mit offener Leitung (Ebene „+shared“). Aufruf: {@code ./gradlew runClientGameTest -Ptempo}.
 * Die Bilder des Spieltests laufen im Takt von 50 ms; die Zeiten gelten zum Vergleich zweier Fassungen.
 */
final class TempoScene {
    private static final String OWN = "minecraft_overworld";

    static void run(ClientGameTestContext ctx) {
        ctx.getInput().resizeWindow(1920, 1080);
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            ctx.setScreen(() -> null);
            ctx.waitTicks(40);
            ctx.runOnClient(mc -> { Settings.enabled = true; Settings.view = true; Settings.lighting = System.getProperty("hrmp.ohnelicht") == null; Settings.save(); });
            ctx.waitFor(mc -> HighResMapClient.store() != null && HighResMapClient.scannedChunks() > 50, 2400);
            try {
                generate(ctx);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            System.out.println("[Tempo] Bildschirm " + ctx.computeOnClient(mc -> mc.getWindow().getGuiScaledWidth() + "×"
                    + mc.getWindow().getGuiScaledHeight() + " bei Skalierung " + mc.getWindow().getGuiScale()));
            open(ctx);
            double scale = ctx.computeOnClient(mc -> (double) mc.getWindow().getGuiScale());
            // Bildschirmpunkte je Block: 0,4 und 1,2 (Kacheln), 1,6 und 2,4 (kleine Stücke, sehr viele), 16 (nah)
            phase(ctx, "1 öffnen, weit", 0.4 / scale, 0, 0, 0, 0);
            phase(ctx, "2 schieben, weit", 0.4 / scale, -1500, 0, 32, 100);
            phase(ctx, "3 öffnen, mittel", 1.2 / scale, 0, -300, 0, 0);
            phase(ctx, "4 öffnen, viele Stücke", 1.6 / scale, 200, 100, 0, 0);
            phase(ctx, "5 schieben, viele Stücke", 1.6 / scale, 200, 100, 16, 100);
            phase(ctx, "6 öffnen, nah", 16 / scale, -700, 600, 0, 0);
            phase(ctx, "7 schieben, nah", 16 / scale, -700, 600, 4, 100);
            // Wie nach einem Neustart: alle Bilder weg, die Dateien bleiben.
            ctx.setScreen(() -> null);
            ctx.runOnClient(mc -> invoke("discardAll"));
            ctx.waitTicks(10);
            open(ctx);
            phase(ctx, "8 wieder öffnen, viele Stücke", 1.6 / scale, 200, 100, 0, 0);
            // Noch einmal wie nach einem Neustart, herausgezoomt: hier zählen die abgelegten Kachelbilder.
            ctx.setScreen(() -> null);
            ctx.runOnClient(mc -> invoke("discardAll"));
            ctx.waitTicks(10);
            open(ctx);
            phase(ctx, "9 wieder öffnen, mittel", 1.2 / scale, 0, -300, 0, 0);
            // Neustart, nachdem sich alle Kacheln geändert haben (neue Blöcke): die abgelegten Bilder sind veraltet.
            ctx.setScreen(() -> null);
            ctx.runOnClient(mc -> invoke("discardAll"));
            anfassen(ctx);
            ctx.waitTicks(10);
            open(ctx);
            phase(ctx, "A wieder öffnen nach Änderungen, weit", 0.4 / scale, 0, 0, 0, 0);
            // Einfach zu und wieder auf, ohne dass etwas verworfen ist.
            ctx.setScreen(() -> null);
            ctx.waitTicks(10);
            open(ctx);
            phase(ctx, "B zu und wieder auf", 0.4 / scale, 0, 0, 0, 0);
            // Was die Teile der Mod je Bild kosten: dieselbe Ansicht ohne und mit vielen Objekten der Karte.
            bildzeit(ctx, "10 Bild ohne Objekte", 1.2 / scale);
            objekte(ctx);
            bildzeit(ctx, "11 Bild mit Objekten", 1.2 / scale);
        }
    }

    private static void bildzeit(ClientGameTestContext ctx, String name, double zoom) {
        ctx.runOnClient(mc -> MapScreen.lookAt(0, -300, zoom));
        ctx.waitTicks(40);
        ctx.runOnClient(mc -> vergiss());
        long allocated = allocated(), gc = gcMillis();
        for (int i = 0; i < 100; i++) {
            int at = i * 2;
            ctx.runOnClient(mc -> MapScreen.lookAt(at, -300, zoom));
            ctx.waitTick();
        }
        var report = ctx.computeOnClient(mc -> Messung.bericht());
        ctx.takeScreenshot("tempo-" + name.substring(0, 2));
        System.out.println("[Tempo] " + name + ": Kartenbild Mittel " + report.get("karte_bild_avg_ms").getAsString() + " / max "
                + report.get("karte_bild_max_ms").getAsString() + " ms; GC " + (gcMillis() - gc) + " ms, " + (allocated() - allocated >> 20) + " MB angelegt");
    }

    /** Die Zeiten der bisherigen Kartenbilder vergessen. */
    private static void vergiss() {
        try {
            var ring = Messung.class.getDeclaredField("karteBild");
            ring.setAccessible(true);
            var second = ring.get(null).getClass().getDeclaredField("second");
            second.setAccessible(true);
            Arrays.fill((long[]) second.get(ring.get(null)), 0);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** Ein gut gefüllter Server: 600 Wegpunkte, 150 Zeichnungen zu je 150 Punkten, 100 Aufgaben, 500 sonstige Einträge. */
    private static void objekte(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> {
            try {
                var welcome = io.github.josuam.highresmap.share.Members.class.getDeclaredField("welcome");
                welcome.setAccessible(true);
                welcome.set(null, new io.github.josuam.highresmap.share.core.Sender.Welcome(false, new com.google.gson.JsonArray(), 1, "team", true, 0));
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            Random random = new Random(2);
            for (int i = 0; i < 10; i++) neu("waypoint_set", i, "{\"name\":\"Set " + i + "\"}");
            for (int i = 0; i < 600; i++) neu("waypoint", i, "{\"set\":\"waypoint_set" + i % 10 + "\",\"titel\":\"Punkt " + i + "\",\"positionen\":{\"overworld\":{\"x\":"
                    + (random.nextInt(3000) - 1500) + ",\"z\":" + (random.nextInt(1800) - 1200) + "}}}");
            for (int i = 0; i < 150; i++) {
                StringBuilder punkte = new StringBuilder("[");
                int x = random.nextInt(3000) - 1500, z = random.nextInt(1800) - 1200;
                for (int n = 0; n < 150; n++) punkte.append(n == 0 ? "" : ",").append('[').append(x += random.nextInt(9) - 4).append(',').append(z += random.nextInt(9) - 4).append(']');
                neu("drawing", i, "{\"form\":\"stift\",\"farbe\":\"#ff5555\",\"breite\":2,\"punkte\":" + punkte + "]}");
            }
            for (int i = 0; i < 100; i++) neu("task", i, "{\"titel\":\"Aufgabe " + i + "\",\"beschreibung\":\"\",\"status\":\"offen\",\"material\":[]}");
            for (int i = 0; i < 500; i++) neu("death", i, "{\"spieler\":{\"id\":\"" + "a".repeat(32) + "\",\"name\":\"Anna\"},\"x\":" + (random.nextInt(3000) - 1500)
                    + ",\"y\":64,\"z\":" + (random.nextInt(1800) - 1200) + "}");
        });
    }

    private static void neu(String type, int number, String data) {
        String id = type + number;
        io.github.josuam.highresmap.share.Members.objects().event(com.google.gson.JsonParser.parseString("{\"objektId\":\"" + id + "\",\"objekt\":{\"id\":\"" + id
                + "\",\"typ\":\"" + type + "\",\"rev\":1,\"welt\":1,\"dimension\":\"overworld\",\"sichtbarkeit\":\"geschuetzt\",\"erstelltAm\":\"2026-12-23T00:00:00Z\",\"ort\":{\"x\":"
                + (number * 37 % 2000 - 1000) + ",\"z\":" + (number * 53 % 1200 - 900) + "},\"daten\":" + data + "}}").getAsJsonObject());
    }

    private static void open(ClientGameTestContext ctx) {
        ctx.setScreen(MapScreen::new);
        ctx.waitTick();
        ctx.runOnClient(mc -> {
            try {
                var show = MapScreen.class.getDeclaredMethod("showLayer", String.class);
                show.setAccessible(true);
                show.invoke(mc.gui.screen(), OWN + MapStore.SHARED);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    /** Stellt die Karte hin (und schiebt sie), wartet auf alle Bilder und gibt aus, was das gekostet hat. */
    private static void phase(ClientGameTestContext ctx, String name, double zoom, int x, int z, int step, int ticks) {
        ctx.runOnClient(mc -> vergissStuecke());
        long gc = gcMillis(), allocated = allocated(), start = System.nanoTime();
        int blankFrames = 0, coarseFrames = 0, worst = 0;
        ctx.runOnClient(mc -> MapScreen.lookAt(x, z, zoom));
        ctx.waitTick();
        for (int i = 1; i <= ticks; i++) {
            int at = x + i * step;
            ctx.runOnClient(mc -> MapScreen.lookAt(at, z, zoom));
            ctx.waitTick();
            int blank = ctx.computeOnClient(mc -> Messung.karteLeer()), coarse = ctx.computeOnClient(mc -> Messung.karteUnscharf());
            if (blank > 0) blankFrames++;
            if (coarse > 0) coarseFrames++;
            worst = Math.max(worst, coarse);
        }
        // Bis alles scharf ist (dreimal hintereinander nichts mehr offen).
        int done = 0, waited = 0;
        while (done < 3 && waited < 600) {
            ctx.waitTick();
            waited++;
            done = ctx.computeOnClient(mc -> Messung.karteUnscharf()) == 0 ? done + 1 : 0;
        }
        var report = ctx.computeOnClient(mc -> Messung.bericht());
        ctx.takeScreenshot("tempo-" + name.substring(0, 1));
        System.out.println("[Tempo] " + name + ": " + (ticks == 0 ? "" : "beim Schieben " + blankFrames + "/" + ticks + " Bilder mit Lücken, "
                + coarseFrames + " unscharf (höchstens " + worst + " Stellen); ")
                + "alles scharf " + waited + " Ticks danach (" + (System.nanoTime() - start) / 1_000_000 + " ms gesamt); GC "
                + (gcMillis() - gc) + " ms, " + (allocated() - allocated >> 20) + " MB angelegt; Kartenbild Mittel "
                + report.get("karte_bild_avg_ms").getAsString() + " / max " + report.get("karte_bild_max_ms").getAsString() + " ms, Kachel "
                + report.get("stueck_kachel_mitte_ms").getAsString() + " / p95 " + report.get("stueck_kachel_p95_ms").getAsString()
                + " ms, Detail " + report.get("stueck_detail_mitte_ms").getAsString() + " / p95 " + report.get("stueck_detail_p95_ms").getAsString()
                + " ms, Texturen " + report.get("textur_eintraege").getAsString() + " / " + report.get("textur_mb").getAsString() + " MB");
    }

    /** Die Ladezeiten bisheriger Kartenstücke vergessen: jede Phase zählt für sich. */
    private static void vergissStuecke() {
        try {
            for (String name : new String[] {"latencyCount", "latencyPos"}) {
                var field = Messung.class.getDeclaredField(name);
                field.setAccessible(true);
                Arrays.fill((int[]) field.get(null), 0);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** Alle Kacheldateien bekommen einen neuen Zeitstempel, als wären sie neu geschrieben. */
    private static void anfassen(ClientGameTestContext ctx) {
        Path root = ctx.computeOnClient(mc -> HighResMapClient.store().root());
        try (var files = Files.walk(root)) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".hrm"))::iterator) {
                Files.setLastModifiedTime(p, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000));
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static long gcMillis() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(GarbageCollectorMXBean::getCollectionTime).sum();
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getTotalThreadAllocatedBytes();
    }

    private static void invoke(String name) {
        try {
            var method = Class.forName("io.github.josuam.highresmap.MapTextures").getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // ----- Die Daten -----------------------------------------------------------------------------------------------------

    private static void generate(ClientGameTestContext ctx) throws IOException {
        MapStore store = ctx.computeOnClient(mc -> HighResMapClient.store());
        short grass = block(store, "grass", 0xFF909090, 1), stone = block(store, "stone", 0xFF7F7F7F, 1),
                sand = block(store, "sand", 0xFFDBCFA3, 1), water = block(store, "water", 0xC03F76E4, 2),
                leaves = block(store, "leaves", 0xFF707070, 5), flower = block(store, "flower", 0x80D03030, 0);
        Random random = new Random(1);
        String shared = MapStore.sharedLayer(OWN);
        for (int rz = -4; rz < 4; rz++) {
            for (int rx = -5; rx < 5; rx++) {
                Region region = new Region(rx, rz);
                short[] id = new short[3], height = new short[3];
                int[] tint = new int[3];
                for (int z = 0; z < Region.SIZE; z++) {
                    for (int x = 0; x < Region.SIZE; x++) {
                        int wx = rx * Region.SIZE + x, wz = rz * Region.SIZE + z;
                        int y = 70 + (int) (Math.sin(wx / 97.0) * Math.cos(wz / 131.0) * 14 + Math.sin((wx + wz) / 41.0) * 6 + Math.sin(wx / 13.0 + wz / 17.0) * 2);
                        int biome = 0x50 + (int) (40 * (1 + Math.sin(wx / 300.0) * Math.cos(wz / 260.0)));
                        Arrays.fill(id, (short) 0);
                        Arrays.fill(height, (short) 0);
                        Arrays.fill(tint, 0);
                        if (y < 62) {
                            id[0] = water; height[0] = 62; tint[0] = 0x3F76E4;
                            id[2] = sand; height[2] = (short) y; tint[2] = 0xFFFFFF;
                        } else {
                            id[2] = y > 84 ? stone : grass; height[2] = (short) y; tint[2] = y > 84 ? 0xFFFFFF : (biome << 16) | 0xBD59;
                            if (((wx >> 3) * 31 + (wz >> 3) * 17) % 11 == 0) {
                                id[2] = leaves; height[2] = (short) (y + 5); tint[2] = (biome << 16) | 0x9030;
                            } else if (random.nextInt(40) == 0) {
                                id[0] = flower; height[0] = (short) (y + 1); tint[0] = 0xFFFFFF;
                            }
                        }
                        region.set(Region.index(x, z), id, height, tint);
                    }
                }
                region.write(store.root().resolve(shared).resolve("r." + rx + "." + rz + ".hrm"));
                if (rz == 1) region.write(store.root().resolve(OWN).resolve("r." + rx + "." + rz + ".hrm"));
            }
        }
        store.saveAll();
    }

    private static short block(MapStore store, String name, int argb, int flags) throws IOException {
        Path file = store.textureFile("tempo/" + name);
        Files.createDirectories(file.getParent());
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        Random random = new Random(name.hashCode());
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int noise = random.nextInt(30) - 15;
                int r = Math.max(0, Math.min(255, (argb >> 16 & 255) + noise)), g = Math.max(0, Math.min(255, (argb >> 8 & 255) + noise)),
                        b = Math.max(0, Math.min(255, (argb & 255) + noise));
                image.setRGB(x, y, (argb & 0xFF000000) | r << 16 | g << 8 | b);
            }
        }
        ImageIO.write(image, "png", file.toFile());
        return (short) store.palette.idFor("tempo/" + name, flags, argb, name);
    }
}
