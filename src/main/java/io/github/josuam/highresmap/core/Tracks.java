package io.github.josuam.highresmap.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ruhige Bewegung der anderen Spieler aus einzelnen Meldungen: gezeichnet wird etwa einen Takt verzögert, zwischen zwei
 * Meldungen wird gerechnet. Nach einem Stillstand bleibt der Kopf stehen und zieht dann in einem Takt nach, statt langsam
 * hinüberzugleiten. Sprünge und Dimensionswechsel werden direkt gesetzt. Von zwei Fäden benutzt (Empfang und Zeichnen).
 */
public final class Tracks {
    public record Point(double x, double z) {}

    /** Längere Lücken zwischen zwei Meldungen heißen: stand still. */
    private static final long STILL_MS = 3000;
    /** Weiter als das (Blöcke) wird nicht geglitten. */
    private static final double JUMP = 64;
    private static final int KEPT = 6;

    private record Report(long at, double x, double z) {}

    private static final class Track {
        String dimension;
        final List<Report> reports = new ArrayList<>();
        /** Geschätzter Abstand der Meldungen; so weit hinkt das Bild hinterher. */
        double takt = 2000;
    }

    private final Map<String, Track> tracks = new HashMap<>();

    /** Eine Meldung; {@code at}: wann der Ort galt (Empfang minus Alter). Unveränderte Orte zählen nicht. */
    public synchronized void heard(String name, String dimension, double x, double z, long at) {
        Track t = tracks.computeIfAbsent(name, k -> new Track());
        Report last = t.reports.isEmpty() ? null : t.reports.getLast();
        if (last != null && dimension.equals(t.dimension) && last.x == x && last.z == z) return;
        if (last == null || !dimension.equals(t.dimension) || Math.hypot(x - last.x, z - last.z) > JUMP) {
            t.dimension = dimension;
            t.reports.clear();
            t.reports.add(new Report(at, x, z));
            return;
        }
        long when = Math.max(at, last.at + 1), gap = when - last.at;
        if (gap > STILL_MS) {
            // Bis kurz vor der neuen Meldung stand der Spieler am alten Ort.
            t.reports.add(new Report(when - (long) t.takt, last.x, last.z));
        } else {
            t.takt = Math.max(500, Math.min(STILL_MS, 0.6 * t.takt + 0.4 * gap));
        }
        t.reports.add(new Report(when, x, z));
        while (t.reports.size() > KEPT) t.reports.removeFirst();
    }

    /** Wo der Kopf jetzt gezeichnet wird, oder {@code null}, wenn es keine Meldung gibt. */
    public synchronized Point at(String name, long now) {
        Track t = tracks.get(name);
        if (t == null || t.reports.isEmpty()) return null;
        long then = now - (long) t.takt;
        Report before = t.reports.getFirst();
        for (Report after : t.reports) {
            if (after.at >= then) {
                if (after == before || after.at <= before.at) return new Point(after.x, after.z);
                double part = Math.max(0, Math.min(1, (then - before.at) / (double) (after.at - before.at)));
                return new Point(before.x + (after.x - before.x) * part, before.z + (after.z - before.z) * part);
            }
            before = after;
        }
        return new Point(before.x, before.z);
    }

    /** Wer nicht mehr gemeldet wird, ist weg. */
    public synchronized void keep(Set<String> names) {
        tracks.keySet().retainAll(names);
    }

    public synchronized void clear() {
        tracks.clear();
    }
}
