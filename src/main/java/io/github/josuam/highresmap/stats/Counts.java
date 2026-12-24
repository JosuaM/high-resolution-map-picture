package io.github.josuam.highresmap.stats;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Was die Mod selbst gezählt hat, in Eimern von 5 Minuten. Ein Eimer wird immer mit seinem ganzen Stand hochgeladen und
 * ersetzt dort den vorigen: Wiederholen zählt nichts doppelt. Ohne Minecraft, damit der Selbsttest es prüfen kann.
 */
public final class Counts {
    public static final long BUCKET_MS = 300_000;
    /** Ältere Eimer nimmt der Server nicht mehr. */
    private static final long KEEP = 14 * 288;

    private static final class Bucket {
        final Map<String, Map<String, Integer>> things = new TreeMap<>();
        int time, active, xp, version, sent;
    }

    /** Je Spielstart ({@code lauf}) und Eimer; so überschreibt ein neuer Start nie, was ein früherer gezählt hat. */
    private final Map<String, TreeMap<Long, Bucket>> runs = new TreeMap<>();
    private final String run;

    public Counts(String run) {
        this.run = run;
    }

    private Bucket bucket(long now) {
        Bucket bucket = runs.computeIfAbsent(run, r -> new TreeMap<>()).computeIfAbsent(now / BUCKET_MS, t -> new Bucket());
        bucket.version++;
        return bucket;
    }

    /** {@code kind}: abgebaut, gesetzt, benutzt, erlegt oder weg (dann in cm). */
    public synchronized void add(long now, String kind, String id, int n) {
        if (n > 0) bucket(now).things.computeIfAbsent(kind, k -> new TreeMap<>()).merge(id, n, Integer::sum);
    }

    public synchronized void time(long now, int seconds, boolean active) {
        Bucket bucket = bucket(now);
        bucket.time = Math.min(300, bucket.time + seconds);
        if (active) bucket.active = Math.min(300, bucket.active + seconds);
    }

    public synchronized void xp(long now, int gained) {
        if (gained > 0) bucket(now).xp += gained;
    }

    /** Ein Paket zum Hochladen und welche Stände darin stehen. */
    public record Upload(String run, JsonObject body, Map<Long, Integer> versions) {}

    /**
     * Je Spielstart ein Paket mit allem, was sich seit dem letzten Erfolg geändert hat, aus Eimern vor {@code before} (Zeit
     * in ms). Der laufende Eimer wartet sonst: So geht jeder nur einmal über die Leitung.
     */
    public synchronized List<Upload> pending(long before) {
        List<Upload> uploads = new ArrayList<>();
        runs.forEach((id, buckets) -> {
            JsonArray list = new JsonArray();
            Map<Long, Integer> versions = new TreeMap<>();
            for (var entry : buckets.entrySet()) {
                if (entry.getValue().version == entry.getValue().sent || entry.getKey() * BUCKET_MS + BUCKET_MS > before
                        || list.size() >= 200) continue;
                list.add(json(entry.getKey(), entry.getValue()));
                versions.put(entry.getKey(), entry.getValue().version);
            }
            if (list.isEmpty()) return;
            JsonObject body = new JsonObject();
            body.addProperty("lauf", id);
            body.add("eimer", list);
            uploads.add(new Upload(id, body, versions));
        });
        return uploads;
    }

    public List<Upload> pending() {
        return pending(Long.MAX_VALUE);
    }

    /** Angekommen. Fertige, unveränderte Eimer werden vergessen. */
    public synchronized void sent(Upload upload, long now) {
        TreeMap<Long, Bucket> buckets = runs.get(upload.run());
        if (buckets != null) upload.versions().forEach((t, version) -> {
            Bucket bucket = buckets.get(t);
            if (bucket != null) bucket.sent = version;
        });
        clean(now);
    }

    private void clean(long now) {
        long current = now / BUCKET_MS;
        runs.values().forEach(buckets -> buckets.entrySet().removeIf(e -> e.getKey() < current - KEEP
                || e.getKey() < current && e.getValue().version == e.getValue().sent));
        runs.values().removeIf(Map::isEmpty);
    }

    public synchronized void clear() {
        runs.clear();
    }

    private static JsonObject json(long t, Bucket bucket) {
        JsonObject o = new JsonObject();
        o.addProperty("t", t);
        bucket.things.forEach((kind, ids) -> {
            JsonObject things = new JsonObject();
            ids.forEach(things::addProperty);
            o.add(kind, things);
        });
        if (bucket.time > 0) o.addProperty("zeit", bucket.time);
        if (bucket.active > 0) o.addProperty("aktiv", bucket.active);
        if (bucket.xp > 0) o.addProperty("xp", bucket.xp);
        return o;
    }

    /** Für die Datei: was noch nicht angekommen ist, übersteht einen Neustart. */
    public synchronized JsonObject save(long now) {
        clean(now);
        JsonObject all = new JsonObject();
        for (Upload upload : pending()) all.add(upload.run(), upload.body().get("eimer"));
        return all;
    }

    public synchronized void load(JsonObject all) {
        Set<String> kinds = new TreeSet<>(List.of("abgebaut", "gesetzt", "benutzt", "erlegt", "weg"));
        for (var run : all.entrySet()) {
            if (run.getKey().equals(this.run)) continue;
            for (var element : run.getValue().getAsJsonArray()) {
                JsonObject o = element.getAsJsonObject();
                Bucket bucket = new Bucket();
                bucket.version = 1;
                for (String kind : kinds) if (o.has(kind)) {
                    Map<String, Integer> ids = new TreeMap<>();
                    o.getAsJsonObject(kind).entrySet().forEach(e -> ids.put(e.getKey(), e.getValue().getAsInt()));
                    bucket.things.put(kind, ids);
                }
                bucket.time = o.has("zeit") ? o.get("zeit").getAsInt() : 0;
                bucket.active = o.has("aktiv") ? o.get("aktiv").getAsInt() : 0;
                bucket.xp = o.has("xp") ? o.get("xp").getAsInt() : 0;
                runs.computeIfAbsent(run.getKey(), r -> new TreeMap<>()).put(o.get("t").getAsLong(), bucket);
            }
        }
    }
}
