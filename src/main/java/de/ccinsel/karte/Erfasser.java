package de.ccinsel.karte;

import de.ccinsel.karte.kern.Region;
import de.ccinsel.karte.kern.Speicher;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Merkt sich beim Spielen, was man von oben sieht. Neu geladene Chunks kommen sofort an die Reihe, in der Nähe des Spielers
 * werden Chunks reihum erneut gelesen (damit neue Bauten auf die Karte kommen). Pro Spieltakt gibt es ein knappes Zeitbudget.
 */
final class Erfasser {
    private static final long BUDGET_RUHIG = 1_000_000L;  // 1 ms je Takt für das stille Durchsehen
    private static final long BUDGET_NEU = 2_500_000L;    // 2,5 ms je Takt, solange neue Chunks warten
    private static final long BUDGET_STAU = 6_000_000L;   // 6 ms je Takt bei großem Stau (etwa beim Teleportieren)
    private static final int STAU_AB = 24;                // so viele wartende Chunks gelten als Stau
    private static final int DURCHSICHT_RADIUS = 32;      // Chunks um den Spieler, die ständig auf Veränderung geprüft werden
    private static final int DURCHSICHT_TAKT = 100;       // Liste alle 5 Sekunden neu aufbauen
    private static final int VOLL_NACH_TAKTEN = 3600;     // spätestens alle 3 Minuten ein Chunk komplett neu lesen

    private final Speicher speicher;
    private final PaletteBauer palette;
    private final ArrayDeque<ChunkPos> neu = new ArrayDeque<>();
    private final Set<Long> inWarteschlange = new HashSet<>();
    private List<ChunkPos> auffrischen = new ArrayList<>();
    private int auffrischPos;
    private ChunkPos listeMitte;
    private int letzterBau;
    /** Je Chunk: Fingerabdruck der Oberfläche beim letzten Lesen und der Takt dieses Lesens. Nur im Spiel-Thread. */
    private final Map<Long, long[]> stand = new HashMap<>();
    private int takte;
    private String dimension = "";
    private long erfasst;

    Erfasser(Speicher speicher) {
        this.speicher = speicher;
        this.palette = new PaletteBauer(speicher);
    }

    long erfasst() { return erfasst; }

    String dimension() { return dimension; }

    void dimensionWechsel(String dim) {
        if (dim.equals(dimension)) return;
        dimension = dim;
        neu.clear();
        inWarteschlange.clear();
        auffrischen = new ArrayList<>();
        auffrischPos = 0;
        takte = 0;
        letzterBau = 0;
        listeMitte = null;
        stand.clear();
    }

    void chunkGeladen(ChunkPos pos) {
        stand.remove(pos.pack()); // ein frisch geladener Chunk wird immer ganz gelesen
        if (inWarteschlange.add(pos.pack())) neu.add(pos);
    }

    /**
     * Wird einmal je Spieltakt aufgerufen. Neue Chunks kommen zuerst dran (bei großem Stau mit mehr Zeit), mit dem Rest wird
     * ruhig reihum nachgesehen, ob sich in den geladenen Chunks etwas geändert hat. Unveränderte Chunks kosten dabei fast nichts.
     */
    void takt(Minecraft mc, ClientLevel level) {
        if (mc.player == null) return;
        takte++;
        ChunkPos hier = mc.player.chunkPosition();
        boolean fertig = auffrischPos >= auffrischen.size();
        boolean weg = listeMitte == null || Math.abs(hier.x() - listeMitte.x()) >= 4 || Math.abs(hier.z() - listeMitte.z()) >= 4;
        // Eine neue Runde beginnt erst nach einer Pause; wer weit gelaufen ist, bekommt sofort eine Liste um den neuen Ort.
        if (weg || (fertig && takte - letzterBau >= DURCHSICHT_TAKT) || takte - letzterBau >= 6 * DURCHSICHT_TAKT) auffrischlisteBauen(mc, level);

        long start = System.nanoTime();
        long budget = neu.size() >= STAU_AB ? BUDGET_STAU : neu.isEmpty() ? BUDGET_RUHIG : BUDGET_NEU;
        long ende = start + budget;
        while (System.nanoTime() < ende && !neu.isEmpty()) {
            ChunkPos p = neu.poll();
            inWarteschlange.remove(p.pack());
            sicherLesen(mc, level, p, true);
        }
        // Mit dem Rest des Budgets reihum nachsehen (nah vor fern).
        while (System.nanoTime() < ende && auffrischPos < auffrischen.size()) {
            sicherLesen(mc, level, auffrischen.get(auffrischPos++), false);
        }
    }

    /** Ein Fehler bei einem Chunk darf nie den Spieltakt (und damit das Spiel) abstürzen lassen. */
    private void sicherLesen(Minecraft mc, ClientLevel level, ChunkPos p, boolean frisch) {
        try {
            chunkLesen(mc, level, p, frisch);
        } catch (RuntimeException e) {
            if (fehlerGemeldet++ < 5) KarteMod.LOG.warn("Chunk {} konnte nicht erfasst werden", p, e);
        }
    }

    private int fehlerGemeldet;

    private void auffrischlisteBauen(Minecraft mc, ClientLevel level) {
        ChunkPos mitte = mc.player.chunkPosition();
        List<ChunkPos> liste = new ArrayList<>();
        Set<Long> da = new HashSet<>();
        for (int dz = -DURCHSICHT_RADIUS; dz <= DURCHSICHT_RADIUS; dz++) {
            for (int dx = -DURCHSICHT_RADIUS; dx <= DURCHSICHT_RADIUS; dx++) {
                ChunkPos p = new ChunkPos(mitte.x() + dx, mitte.z() + dz);
                ChunkAccess c = level.getChunk(p.x(), p.z(), ChunkStatus.FULL, false);
                if (c instanceof LevelChunk) { liste.add(p); da.add(p.pack()); }
            }
        }
        liste.sort(Comparator.comparingInt(p -> (p.x() - mitte.x()) * (p.x() - mitte.x()) + (p.z() - mitte.z()) * (p.z() - mitte.z())));
        stand.keySet().retainAll(da); // entladene Chunks vergessen
        auffrischen = liste;
        auffrischPos = 0;
        listeMitte = mitte;
        letzterBau = takte;
    }

    private void chunkLesen(Minecraft mc, ClientLevel level, ChunkPos p, boolean frisch) {
        ChunkAccess c = level.getChunk(p.x(), p.z(), ChunkStatus.FULL, false);
        if (!(c instanceof LevelChunk chunk)) return;
        int minY = level.getMinY();
        int maxY = minY + level.getHeight() - 1;
        boolean decke = level.dimensionType().hasCeiling();
        int spielerY = mc.player != null ? (int) mc.player.getY() : maxY;
        int obergrenze = decke ? Math.min(maxY, spielerY + 6) : maxY; // Nether: Boden unter dem Spieler, nicht die Decke
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        // Schnellprüfung: Oberfläche (Höhe und oberster Block je Spalte) wie beim letzten Lesen? Dann hat sich nichts geändert.
        long fingerabdruck = 1125899906842597L;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int start = Math.min(obergrenze, Math.min(maxY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz)));
                pos.set(p.x() * 16 + lx, Math.max(minY, start - 1), p.z() * 16 + lz);
                fingerabdruck = fingerabdruck * 31 + start;
                fingerabdruck = fingerabdruck * 31 + chunk.getBlockState(pos).hashCode();
            }
        }
        long[] alt = stand.get(p.pack());
        boolean voll = alt == null || frisch || takte - alt[1] > VOLL_NACH_TAKTEN;
        if (!voll && alt[0] == fingerabdruck) return;

        // Zu lesen: Ein Chunk, der schon in der Karte steht, behält seine Farbtöne (Biome ändern sich nicht), solange Block und
        // Höhe gleich sind. Das Einfärben nach Biom ist der teuerste Schritt. Ein frisch geladener Chunk rechnet alles neu.
        boolean toeneNeu = alt == null || frisch;
        Region region = speicher.region(dimension, Math.floorDiv(p.x(), 32), Math.floorDiv(p.z(), 32), true);
        short[] pal = new short[Region.EBENEN];
        short[] hoehe = new short[Region.EBENEN];
        int[] farbe = new int[Region.EBENEN];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int wx = p.x() * 16 + lx, wz = p.z() * 16 + lz;
                int idx = Region.index(wx, wz);
                java.util.Arrays.fill(pal, (short) 0);
                java.util.Arrays.fill(hoehe, (short) 0);
                java.util.Arrays.fill(farbe, 0);
                // WORLD_SURFACE liefert die erste freie Höhe über dem obersten Block.
                int start = Math.min(obergrenze, Math.min(maxY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, lx, lz)));
                int offene = 0;
                for (int y = start; y >= minY; y--) {
                    pos.set(wx, y, wz);
                    BlockState st = chunk.getBlockState(pos);
                    PaletteBauer.Info info = palette.info(mc, st);
                    if (info == null) continue;
                    int ebene;
                    if (info.undurchsichtig()) {
                        ebene = Region.EBENEN - 1;
                    } else {
                        if (offene >= Region.EBENEN - 1) continue;
                        // Wasser unter Wasser (und gleiche Pflanze in Folge) zählt nur einmal.
                        if (offene > 0 && pal[offene - 1] == info.pal()) continue;
                        ebene = offene;
                    }
                    int ton;
                    if (info.tint() == null) {
                        ton = 0xFFFFFF;
                    } else if (!toeneNeu && region.pal[ebene][idx] == info.pal() && region.hoehe[ebene][idx] == y) {
                        ton = region.farbton[ebene][idx];
                    } else {
                        ton = info.tint().colorInWorld(st, level, pos) & 0xFFFFFF;
                    }
                    pal[ebene] = (short) info.pal();
                    hoehe[ebene] = (short) y;
                    farbe[ebene] = ton;
                    if (info.undurchsichtig()) break;
                    offene++;
                }
                region.setzen(idx, pal, hoehe, farbe);
            }
        }
        stand.put(p.pack(), new long[] {fingerabdruck, takte});
        erfasst++;
    }
}
