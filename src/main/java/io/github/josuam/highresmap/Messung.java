package io.github.josuam.highresmap;

import com.google.gson.JsonObject;
import io.github.josuam.highresmap.share.core.NetStats;
import java.util.ArrayList;
import java.util.List;

/**
 * The measure of "fast": small counters and time rings, fed where the work happens (scanning, texture uploads, sharing),
 * read by the game test, the diagnostics display in the game and the report of the measuring milestone. Always on, but
 * cheap: a few longs per event, no strings, no objects in the hot path. The rings are safe to feed from any thread; the
 * report is read on the game thread.
 */
public final class Messung {
    /** How many seconds the per-second rings keep (same span as the network display). */
    private static final int SECONDS = NetStats.SECONDS;
    /** Latencies of the last so many visible pieces are kept for the middle/high percentiles. */
    private static final int STUECKE = 256;

    /** One second of a ring: sum and worst of a time, plus how often it happened. */
    private static final class Ring {
        final long[] second = new long[SECONDS], sum = new long[SECONDS], most = new long[SECONDS], count = new long[SECONDS];
        /** Der schlechteste Wert seit dem Start, auch lange nachdem seine Sekunde aus dem Ring gefallen ist. */
        volatile long ever;

        synchronized void add(long nanos, long now) {
            int i = (int) (now % SECONDS);
            if (second[i] != now) {
                second[i] = now;
                sum[i] = most[i] = count[i] = 0;
            }
            sum[i] += nanos;
            most[i] = Math.max(most[i], nanos);
            count[i]++;
            ever = Math.max(ever, nanos);
        }

        /** {sum, worst, count} over the last {@code span} seconds. */
        synchronized long[] window(long now, int span) {
            long s = 0, m = 0, c = 0;
            for (int ago = 0; ago < span; ago++) {
                long then = now - ago;
                int i = (int) (then % SECONDS);
                if (second[i] != then) continue;
                s += sum[i];
                m = Math.max(m, most[i]);
                c += count[i];
            }
            return new long[] {s, m, c};
        }
    }

    /** How long one tick of scanning takes (the whole scanning work of the tick). */
    private static final Ring scanTick = new Ring();
    /** How long reading one chunk takes, whether it changed or not. */
    private static final Ring scanChunk = new Ring();
    /** Das längste ununterbrochene Teilstück beim Lesen eines Chunks. */
    private static final Ring scanChunkPiece = new Ring();
    /** Der schnelle Fingerabdruck samt Kachelfund vor einem Chunk-Scan. */
    private static final Ring scanQuick = new Ring();
    /** Der erstmalige Aufbau einer Palette-Information (Cache-Treffer zählen nicht). */
    private static final Ring paletteCompute = new Ring();
    /** Wie lange das Zeichnen eines Kartenbilds den Spiel-Thread braucht. */
    private static final Ring karteBild = new Ring();
    /** Sichtbare Stellen des letzten Kartenbilds ganz ohne Bild, und solche ohne das scharfe Bild. */
    private static volatile int karteLeer, karteUnscharf;
    /** Uploads to the graphics memory, per second (their count, not a time). */
    private static final Ring uploads = new Ring();
    /** Changed columns of the background sharing, per second. */
    private static final Ring syncColumns = new Ring();
    /** Latencies (nanos) from asking for a visible piece to its upload, one ring per kind. */
    private static final long[][] latencies = {new long[STUECKE], new long[STUECKE], new long[STUECKE]};
    private static final int[] latencyPos = new int[3], latencyCount = new int[3];
    /** Uploads that were thrown away because the world had moved on meanwhile. */
    private static volatile long discarded;
    /** Rechenaufträge, die vor dem teuren Teil gestrichen wurden, weil ihr Kartenstück nicht mehr sichtbar ist. */
    private static volatile long cancelled;
    /** The answer of the map server to a sent part: nanos from noticing its oldest change, worst and average. */
    private static volatile long syncWorst, syncCount, syncSum;
    /** From starting the share connection to "connected". */
    private static volatile long connectStarted, connectLast = -1, connectBest = -1, connectWorst;
    /** From starting the watching connection to its first answer. */
    private static volatile long watchStarted, watchLast = -1;
    /** Filled by the texture memory tidy-up: pixels held and how many entries share them, and the most so far. */
    private static volatile long texPixels, texEntries, texPixelsMost, texEntriesMost;

    /** The kinds of visible pieces: overview tile, detail piece with block textures, website overview image. */
    public static final int KACHEL = 0, DETAIL = 1, UEBERSICHT = 2;

    private Messung() {}

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }

    /** The scanning work of one game tick took this long. */
    public static void scanTick(long nanos) {
        scanTick.add(nanos, now());
    }

    /** Reading one chunk took this long. */
    public static void scanChunk(long nanos) {
        scanChunk.add(nanos, now());
    }

    /** Das längste ununterbrochene Teilstück eines Chunk-Scans dauerte so lange. */
    public static void scanChunkPiece(long nanos) {
        scanChunkPiece.add(nanos, now());
    }

    /** Der schnelle Teil vor einem Chunk-Scan dauerte so lange. */
    public static void scanQuick(long nanos) {
        scanQuick.add(nanos, now());
    }

    /** Der erstmalige Aufbau einer Palette-Information dauerte so lange. */
    public static void paletteCompute(long nanos) {
        paletteCompute.add(nanos, now());
    }

    /** A visible piece stood this long after it was asked for; kind is {@link #KACHEL}, {@link #DETAIL} or {@link #UEBERSICHT}. */
    public static void stueck(int kind, long nanos) {
        synchronized (latencies) {
            latencies[kind][latencyPos[kind]] = nanos;
            latencyPos[kind] = (latencyPos[kind] + 1) % STUECKE;
            latencyCount[kind] = Math.min(latencyCount[kind] + 1, STUECKE);
        }
    }

    /** Ein Kartenbild war gezeichnet. */
    public static void karte(long nanos, int leer, int unscharf) {
        karteBild.add(nanos, now());
        karteLeer = leer;
        karteUnscharf = unscharf;
    }

    public static int karteLeer() { return karteLeer; }
    public static int karteUnscharf() { return karteUnscharf; }

    /** One upload to the graphics memory happened. */
    public static void upload() {
        uploads.add(1, now());
    }

    /** An upload was thrown away because the world had moved on meanwhile. */
    public static void verworfen() {
        discarded++;
    }

    /** Ein unsichtbar gewordener Rechenauftrag wurde vor dem teuren Teil gestrichen. */
    public static void gestrichen() {
        cancelled++;
    }

    /** The map server took {@code columns} changed columns; {@code millis} after the oldest of them was noticed. */
    public static void sync(int columns, long millis) {
        syncColumns.add(columns, now());
        if (millis >= 0) {
            syncCount++;
            syncSum += millis;
            syncWorst = Math.max(syncWorst, millis);
        }
    }

    /** A share connection is being started. */
    public static void connecting() {
        connectStarted = System.nanoTime();
    }

    /** The share connection stands; measures from {@link #connecting()}. */
    public static void connected() {
        if (connectStarted == 0) return;
        long ms = (System.nanoTime() - connectStarted) / 1_000_000;
        connectStarted = 0;
        connectLast = ms;
        connectBest = connectBest < 0 ? ms : Math.min(connectBest, ms);
        connectWorst = Math.max(connectWorst, ms);
    }

    /** A watching connection is being started. */
    public static void watching() {
        watchStarted = System.nanoTime();
    }

    /** The first data of the watching connection arrived. */
    public static void watched() {
        if (watchStarted == 0) return;
        watchLast = (System.nanoTime() - watchStarted) / 1_000_000;
        watchStarted = 0;
    }

    /** The texture memory holds this many pixels in this many entries (called by the tidy-up). */
    public static void texturen(long pixels, long entries) {
        texPixels = pixels;
        texEntries = entries;
        texPixelsMost = Math.max(texPixelsMost, pixels);
        texEntriesMost = Math.max(texEntriesMost, entries);
    }

    /** Milliseconds, one decimal for small values. */
    private static double ms(long nanos) {
        return Math.round(nanos / 100_000.0) / 10.0;
    }

    /** The latencies of one kind of piece as {middle, p95, worst} in milliseconds ({-1}: nothing measured yet). */
    private static double[] stueckWerte(int kind) {
        long[] copy;
        int n;
        synchronized (latencies) {
            n = latencyCount[kind];
            copy = new long[n];
            System.arraycopy(latencies[kind], 0, copy, 0, n);
        }
        if (n == 0) return new double[] {-1, -1, -1};
        java.util.Arrays.sort(copy);
        return new double[] {ms(copy[n / 2]), ms(copy[(int) Math.min(n - 1, Math.ceil(n * 0.95) - 1)]), ms(copy[n - 1])};
    }

    /** The report of everything measured, for the game test (JSON file) and for copying out of the game. */
    public static synchronized JsonObject bericht() {
        long now = now();
        JsonObject out = new JsonObject();
        long[] tick60 = scanTick.window(now, 60), chunk60 = scanChunk.window(now, 60), piece60 = scanChunkPiece.window(now, 60);
        out.addProperty("scan_tick_avg_ms", tick60[2] == 0 ? -1 : ms(tick60[0] / Math.max(1, tick60[2])));
        out.addProperty("scan_tick_max_ms", ms(tick60[1]));
        out.addProperty("scan_chunk_avg_ms", chunk60[2] == 0 ? -1 : ms(chunk60[0] / Math.max(1, chunk60[2])));
        out.addProperty("scan_chunk_max_ms", ms(chunk60[1]));
        out.addProperty("scan_chunk_piece_avg_ms", piece60[2] == 0 ? -1 : ms(piece60[0] / Math.max(1, piece60[2])));
        out.addProperty("scan_chunk_piece_max_ms", ms(piece60[1]));
        long[] quick60 = scanQuick.window(now, 60), palette60 = paletteCompute.window(now, 60);
        out.addProperty("scan_quick_avg_ms", quick60[2] == 0 ? -1 : ms(quick60[0] / Math.max(1, quick60[2])));
        out.addProperty("scan_quick_max_ms", ms(quick60[1]));
        out.addProperty("palette_neu_avg_ms", palette60[2] == 0 ? -1 : ms(palette60[0] / Math.max(1, palette60[2])));
        out.addProperty("palette_neu_max_ms", ms(palette60[1]));
        out.addProperty("scan_tick_max_gesamt_ms", ms(scanTick.ever));
        out.addProperty("scan_chunk_max_gesamt_ms", ms(scanChunk.ever));
        out.addProperty("scan_chunks_min", chunk60[2]); // über die letzte Minute gezählt
        for (int kind = 0; kind < 3; kind++) {
            String name = kind == KACHEL ? "kachel" : kind == DETAIL ? "detail" : "uebersicht";
            double[] w = stueckWerte(kind);
            out.addProperty("stueck_" + name + "_mitte_ms", w[0]);
            out.addProperty("stueck_" + name + "_p95_ms", w[1]);
            out.addProperty("stueck_" + name + "_max_ms", w[2]);
        }
        long[] bild60 = karteBild.window(now, 60);
        out.addProperty("karte_bild_avg_ms", bild60[2] == 0 ? -1 : ms(bild60[0] / Math.max(1, bild60[2])));
        out.addProperty("karte_bild_max_ms", ms(bild60[1]));
        long[] up60 = uploads.window(now, 60);
        out.addProperty("uploads_min", up60[2]);
        out.addProperty("uploads_verworfen", discarded);
        out.addProperty("auftraege_gestrichen", cancelled);
        out.addProperty("textur_mb", Math.round(texPixels * 4.0 / 1024 / 1024 * 10.0) / 10.0);
        out.addProperty("textur_eintraege", texEntries);
        out.addProperty("textur_spitze_mb", Math.round(texPixelsMost * 4.0 / 1024 / 1024 * 10.0) / 10.0);
        out.addProperty("textur_spitze_eintraege", texEntriesMost);
        long[] sync60 = syncColumns.window(now, 60);
        out.addProperty("sync_spalten_min", sync60[0]); // die Summe der Spalten, nicht die Zahl der Antworten
        out.addProperty("sync_antwort_avg_ms", syncCount == 0 ? -1 : Math.round(syncSum * 10.0 / syncCount) / 10.0);
        out.addProperty("sync_antwort_max_ms", syncWorst);
        long[] netto = NetStats.total();
        out.addProperty("netz_gesamt_bytes", netto[0] + netto[1]);
        out.addProperty("verbinden_ms", connectLast);
        out.addProperty("verbinden_best_ms", connectBest);
        out.addProperty("verbinden_worst_ms", connectWorst);
        out.addProperty("zusehen_ms", watchLast);
        return out;
    }

    /** The most important numbers as short lines for the diagnostics display in the game. */
    public static List<String> zeilen() {
        long now = now();
        List<String> lines = new ArrayList<>();
        long[] tick60 = scanTick.window(now, 60), chunk60 = scanChunk.window(now, 60);
        lines.add("Scan/Tick: " + (tick60[2] == 0 ? "–" : ms(tick60[0] / Math.max(1, tick60[2])) + " ms (max " + ms(tick60[1]) + ")"));
        lines.add("Scan/Chunk: " + (chunk60[2] == 0 ? "–" : ms(chunk60[0] / Math.max(1, chunk60[2])) + " ms, " + chunk60[2] + "/min"));
        double[] kachel = stueckWerte(KACHEL), detail = stueckWerte(DETAIL);
        lines.add("Kachel: " + (kachel[0] < 0 ? "–" : (int) kachel[0] + " ms (p95 " + (int) kachel[1] + ")")
                + "  Detail: " + (detail[0] < 0 ? "–" : (int) detail[0] + " ms (p95 " + (int) detail[1] + ")"));
        long[] bild60 = karteBild.window(now, 60);
        lines.add("Kartenbild: " + (bild60[2] == 0 ? "–" : ms(bild60[0] / Math.max(1, bild60[2])) + " ms (max " + ms(bild60[1]) + "), leer " + karteLeer));
        long[] up60 = uploads.window(now, 60);
        lines.add("Uploads: " + up60[2] + "/min (verworfen " + discarded + ", gestrichen " + cancelled + ")");
        lines.add("Texturen: " + Math.round(texPixels * 4.0 / 1024 / 1024 * 10.0) / 10.0 + " MB (" + texEntries + "), Spitze "
                + Math.round(texPixelsMost * 4.0 / 1024 / 1024 * 10.0) / 10.0 + " MB");
        long[] sync60 = syncColumns.window(now, 60);
        lines.add("Sync: " + sync60[0] + " Spalten/min, Antwort "
                + (syncCount == 0 ? "–" : Math.round(syncSum * 10.0 / syncCount) / 10.0 + " ms"));
        lines.add("Verbinden: " + (connectLast < 0 ? "–" : connectLast + " ms") + "  Zusehen: " + (watchLast < 0 ? "–" : watchLast + " ms"));
        return lines;
    }
}
