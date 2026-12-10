package de.ccinsel.karte;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import de.ccinsel.karte.kern.Bildrenderer;
import de.ccinsel.karte.kern.Speicher;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.platform.InputConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Insel Karte: sammelt beim Spielen, was man von oben sieht, zeigt es als Übersicht (Taste K) und rendert gewählte
 * Rechtecke als hochauflösendes Bild. Nur auf dem eigenen Rechner, ohne etwas an den Server zu senden.
 */
public final class KarteMod implements ClientModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("insel_karte");
    static KeyMapping oeffnen;

    private static volatile Speicher speicher;
    private static volatile Erfasser erfasser;
    private static volatile Thread letzterSicherer;
    private static String schluessel = "";
    private static int takte;

    /** Der laufende oder zuletzt beendete Bilder-Auftrag (für die Anzeige in der Karte). */
    public static volatile boolean rendertGerade;
    static volatile double renderAnteil;
    public static volatile String renderMeldung = "";
    public static volatile Path letzterExport;
    static volatile boolean renderAbbruch;

    @Override
    public void onInitializeClient() {
        Einstellungen.laden();
        KeyMapping.Category kategorie = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("insel_karte", "karte"));
        oeffnen = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.insel_karte.oeffnen", InputConstants.KEY_K, kategorie));

        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            Minecraft mc = Minecraft.getInstance();
            if (!vorbereiten(mc, level)) return;
            erfasser.chunkGeladen(chunk.getPos());
        });
        ClientTickEvents.END_CLIENT_TICK.register(KarteMod::takt);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> abmelden());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { if (speicher != null) speicher.alleSpeichern(); }, "insel-karte-speichern"));

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("karte")
                        .executes(ctx -> { oeffnenAnzeigen(); return 1; })
                        .then(ClientCommands.literal("ordner").executes(ctx -> { ordnerOeffnen(); return 1; }))
                        .then(ClientCommands.literal("rendern")
                                .then(ClientCommands.argument("x1", IntegerArgumentType.integer())
                                        .then(ClientCommands.argument("z1", IntegerArgumentType.integer())
                                                .then(ClientCommands.argument("x2", IntegerArgumentType.integer())
                                                        .then(ClientCommands.argument("z2", IntegerArgumentType.integer())
                                                                .executes(ctx -> befehlRendern(IntegerArgumentType.getInteger(ctx, "x1"), IntegerArgumentType.getInteger(ctx, "z1"),
                                                                        IntegerArgumentType.getInteger(ctx, "x2"), IntegerArgumentType.getInteger(ctx, "z2"), Einstellungen.pixelProBlock))
                                                                .then(ClientCommands.argument("px", IntegerArgumentType.integer(1, 128))
                                                                        .executes(ctx -> befehlRendern(IntegerArgumentType.getInteger(ctx, "x1"), IntegerArgumentType.getInteger(ctx, "z1"),
                                                                                IntegerArgumentType.getInteger(ctx, "x2"), IntegerArgumentType.getInteger(ctx, "z2"),
                                                                                IntegerArgumentType.getInteger(ctx, "px")))))))))));
    }

    public static Speicher speicher() { return speicher; }

    /** Wie viele Chunks bisher gelesen wurden (für Prüfungen). */
    public static long erfasst() { return erfasser == null ? 0 : erfasser.erfasst(); }

    public static String dimension() { return erfasser == null ? "minecraft:overworld" : erfasser.dimension(); }

    public static Path exportOrdner() {
        return FabricLoader.getInstance().getGameDir().resolve("insel-karte").resolve("exporte");
    }

    /** Öffnet (falls nötig) den Kartenordner der aktuellen Welt. Gibt {@code false} zurück, wenn gerade keine Welt offen ist. */
    private static boolean vorbereiten(Minecraft mc, ClientLevel level) {
        String neu = schluesselVon(mc);
        if (neu.isEmpty()) return false;
        if (speicher == null || !neu.equals(schluessel)) {
            if (speicher != null) speicher.alleSpeichern();
            warteAufSicherung();
            try {
                speicher = new Speicher(FabricLoader.getInstance().getGameDir().resolve("insel-karte").resolve(neu), 24);
            } catch (IOException e) {
                LOG.error("Kartenordner nicht nutzbar", e);
                speicher = null;
                erfasser = null;
                return false;
            }
            schluessel = neu;
            erfasser = new Erfasser(speicher);
            KartenTexturen.verwerfen();
        }
        erfasser.dimensionWechsel(level.dimension().identifier().toString());
        return true;
    }

    private static String schluesselVon(Minecraft mc) {
        ServerData sd = mc.getCurrentServer();
        String roh;
        if (sd != null && sd.ip != null && !sd.ip.isBlank()) {
            roh = "server_" + sd.ip.toLowerCase(java.util.Locale.ROOT);
        } else if (mc.getSingleplayerServer() != null) {
            roh = "welt_" + mc.getSingleplayerServer().getWorldData().getLevelName();
        } else {
            return "";
        }
        return roh.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    private static void takt(Minecraft mc) {
        while (oeffnen.consumeClick()) {
            if (mc.level != null && mc.gui.screen() == null) oeffnenAnzeigen();
        }
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;
        if (!vorbereiten(mc, level)) return;
        erfasser.takt(mc, level);
        if (++takte % 600 == 0) { // alle 30 Sekunden im Hintergrund sichern
            Speicher s = speicher;
            Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("insel-karte-sichern").start(s::alleSpeichern);
        }
    }

    /** Beim schnellen Wiedereintreten die Sicherung der alten Sitzung abwarten, sonst liest die neue veraltete Dateien. */
    private static void warteAufSicherung() {
        Thread t = letzterSicherer;
        if (t == null) return;
        try { t.join(10_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static void abmelden() {
        Speicher s = speicher;
        if (s != null) letzterSicherer = Thread.ofPlatform().name("insel-karte-sichern").start(s::alleSpeichern);
        speicher = null;
        erfasser = null;
        schluessel = "";
        KartenTexturen.verwerfen();
    }

    static void oeffnenAnzeigen() {
        Minecraft mc = Minecraft.getInstance();
        if (speicher == null || mc.level == null) {
            meldung("Insel Karte: Du bist gerade in keiner Welt.");
            return;
        }
        mc.setScreenAndShow(new KartenScreen());
    }

    static void ordnerOeffnen() {
        try {
            Path ordner = exportOrdner();
            Files.createDirectories(ordner);
            String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
            String[] befehl = os.contains("win") ? new String[] {"explorer.exe", ordner.toString()}
                    : os.contains("mac") ? new String[] {"open", ordner.toString()}
                    : new String[] {"xdg-open", ordner.toString()};
            new ProcessBuilder(befehl).start();
        } catch (IOException e) {
            meldung("Insel Karte: Ordner konnte nicht geöffnet werden: " + e.getMessage());
        }
    }

    static void meldung(String text) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> { if (mc.player != null) mc.player.sendSystemMessage(Component.literal(text)); });
    }

    private static int befehlRendern(int x1, int z1, int x2, int z2, int px) {
        if (speicher == null) { meldung("Insel Karte: Du bist gerade in keiner Welt."); return 0; }
        starteRendern(new Bildrenderer.Auftrag(x1, z1, x2, z2, px, Einstellungen.schattenStaerke, Einstellungen.schattenLaenge));
        return 1;
    }

    /** Startet den Bilder-Auftrag im Hintergrund. Das Ergebnis meldet das Spiel im Chat. */
    public static void starteRendern(Bildrenderer.Auftrag auftrag) {
        Speicher s = speicher;
        String dim = dimension();
        if (s == null) return;
        if (rendertGerade) { meldung("Insel Karte: Es läuft schon ein Bild. Warte, bis es fertig ist."); return; }
        String fehler = Bildrenderer.pruefen(auftrag);
        if (fehler != null) { meldung("Insel Karte: " + fehler); renderMeldung = fehler; return; }
        String name = schluessel + "_" + Speicher.ordnerName(dim.replace("minecraft:", "")) + "_" + auftrag.x1() + "_" + auftrag.z1() + "_"
                + auftrag.x2() + "_" + auftrag.z2() + "_" + auftrag.px() + "x_"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".png";
        Path ziel = exportOrdner().resolve(name);
        rendertGerade = true;
        renderAbbruch = false;
        renderAnteil = 0;
        renderMeldung = "Bild wird gezeichnet …";
        meldung("Insel Karte: Zeichne " + auftrag.pixelBreite() + " × " + auftrag.pixelHoehe() + " Pixel …");
        Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("insel-karte-bild").start(() -> {
            try {
                s.alleSpeichern();
                Bildrenderer.Ergebnis e = Bildrenderer.rendern(s, dim, auftrag, ziel, new Bildrenderer.Fortschritt() {
                    @Override public void melden(double anteil) { renderAnteil = anteil; }
                    @Override public boolean abgebrochen() { return renderAbbruch; }
                });
                letzterExport = e.bild();
                renderMeldung = "Fertig: " + e.bild().getFileName() + " (" + e.pixelBreite() + " × " + e.pixelHoehe() + ", " + (e.bytes() / 1024 / 1024) + " MB)";
                meldung("Insel Karte: Fertig. " + e.pixelBreite() + " × " + e.pixelHoehe() + " Pixel, " + (e.bytes() / 1024 / 1024) + " MB: " + e.bild());
            } catch (Exception | OutOfMemoryError ex) {
                String grund = ex instanceof OutOfMemoryError ? "Zu wenig Arbeitsspeicher für diesen Ausschnitt." : String.valueOf(ex.getMessage());
                renderMeldung = "Fehlgeschlagen: " + grund;
                meldung("Insel Karte: Bild fehlgeschlagen: " + grund);
                LOG.warn("Bild fehlgeschlagen", ex);
            } finally {
                rendertGerade = false;
            }
        });
    }
}
