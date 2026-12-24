package io.github.josuam.highresmap.biome;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.share.core.Sender;
import io.github.josuam.highresmap.share.core.Web;
import io.github.josuam.highresmap.share.core.Worlds;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Die Biome der Karte: je Gegend (512 × 512 Blöcke) ein Wert je 4 × 4 Blöcke, so wie das Spiel sie an der Oberfläche ohnehin
 * kennt. Gemerkt im Ordner der Welt ({@code biome/<Dimension>/<rx>_<rz>.bin}); was andere gesehen haben, kommt vom Kartenserver
 * dazu. Dimensionen heißen wie auf dem Kartenserver: {@code overworld}, {@code nether}, {@code end}.
 */
public final class Biomes {
    public static final int SIDE = 128;
    private static final int CELLS = SIDE * SIDE;

    /** Eine Gegend. {@code cells[i]}: 0 unbekannt, sonst Stelle in {@code names} + 1. */
    private static final class Tile {
        final byte[] cells = new byte[CELLS];
        final List<String> names = new ArrayList<>();
        /** Chunks, die der Kartenserver schon bekommen hat. */
        final BitSet sent = new BitSet(1024);
        /** Über alle Welten verschieden: sonst hielte jemand ein Bild der vorigen Welt für das dieser Gegend. */
        int revision = ++changes;
        boolean dirty;

        int number(String name) {
            int i = names.indexOf(name);
            if (i < 0) {
                if (names.size() >= 250) return 0;
                names.add(name);
                i = names.size() - 1;
            }
            return i + 1;
        }
    }

    /** Zählt jede Änderung an irgendeiner Gegend; nur unter der Sperre dieser Klasse. */
    private static int changes;

    /** Was für eine Gegend bekannt ist, zum Zeichnen. */
    public record Grid(List<String> names, byte[] cells, long revision) {
        public String at(int cellX, int cellZ) {
            int n = cells[cellZ * SIDE + cellX] & 0xFF;
            return n == 0 ? null : names.get(n - 1);
        }
    }

    /** Ein Treffer der Suche. */
    public record Hit(String biome, int x, int z) {}

    private static MapStore store;
    private static final Map<String, Tile> local = new LinkedHashMap<>(64, 0.75f, true);
    private static final Map<String, Tile> remote = new HashMap<>();
    private static final Map<String, Grid> grids = new HashMap<>();
    private static final LinkedHashSet<Long> fresh = new LinkedHashSet<>();
    private static ClientLevel freshLevel;
    /** Gegenden mit Chunks, die noch zum Kartenserver sollen. */
    private static final LinkedHashSet<String> unsent = new LinkedHashSet<>();
    private static ExecutorService worker;
    private static long saveAt;
    private static int sharedConnection;
    /** Die Karte, für die {@link Tile#sent} gilt. */
    private static String sharedMap = "";
    /** Die letzten Nachrichten: Reißt die Leitung ab, weiß niemand, ob sie noch ankamen. */
    private record Said(String key, BitSet chunks) {}
    private static final ArrayDeque<Said> lastSaid = new ArrayDeque<>();
    private static long shareAt;

    private Biomes() {}

    public static void init() {
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            if (level != freshLevel) {
                fresh.clear();
                freshLevel = level;
            }
            if (fresh.size() < 4000) fresh.add((long) chunk.getPos().getMinBlockX() >> 4 << 32 | (chunk.getPos().getMinBlockZ() >> 4) & 0xFFFFFFFFL);
        });
    }

    public static String dimension(String minecraft) {
        return switch (minecraft) {
            case "minecraft:the_nether" -> "nether";
            case "minecraft:the_end" -> "end";
            default -> "overworld";
        };
    }

    /** Je Spieltick: ein paar geladene Chunks ansehen, ab und zu sichern. */
    public static void tick(ClientLevel level, MapStore current) {
        if (current != store) open(current);
        if (current == null || level == null) return;
        if (level == freshLevel) {
            String dim = dimension(level.dimension().identifier().toString());
            Iterator<Long> it = fresh.iterator();
            for (int n = 0; n < 6 && it.hasNext(); n++) {
                long key = it.next();
                it.remove();
                int cx = (int) (key >> 32), cz = (int) key;
                if (level.getChunkSource().getChunkNow(cx, cz) instanceof LevelChunk chunk) record(dim, cx, cz, read(level, chunk, dim));
            }
        }
        long now = System.currentTimeMillis();
        if (now >= saveAt) {
            saveAt = now + 30_000;
            save();
        }
    }

    private static String[] read(ClientLevel level, LevelChunk chunk, String dim) {
        String[] names = new String[16];
        int baseX = chunk.getPos().getMinBlockX(), baseZ = chunk.getPos().getMinBlockZ();
        for (int i = 0; i < 16; i++) {
            int x = baseX + (i & 3) * 4 + 2, z = baseZ + (i >> 2) * 4 + 2;
            // Im Nether ist oben nur die Decke: dort zählt, was auf halber Höhe ist.
            int y = dim.equals("nether") ? 64 : chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
            names[i] = level.getBiome(new BlockPos(x, y, z))
                    .unwrapKey().map(k -> k.identifier().toString()).orElse(null);
        }
        return names;
    }

    /** 16 Werte eines Chunks, Zeile für Zeile (z) und darin nach x; {@code null}: unbekannt. Von jedem Thread. */
    public static synchronized void record(String dim, int cx, int cz, String[] names) {
        if (store == null) return;
        String key = dim + "/" + (cx >> 5) + "_" + (cz >> 5);
        Tile tile = local(key, true);
        boolean changed = false;
        for (int i = 0; i < 16; i++) {
            if (names[i] == null) continue;
            int n = tile.number(names[i]);
            int at = ((cz & 31) * 4 + (i >> 2)) * SIDE + (cx & 31) * 4 + (i & 3);
            if (n != 0 && (tile.cells[at] & 0xFF) != n) {
                tile.cells[at] = (byte) n;
                changed = true;
            }
        }
        int chunk = (cz & 31) << 5 | cx & 31;
        if (changed) {
            tile.revision = ++changes;
            tile.dirty = true;
            tile.sent.clear(chunk);
        }
        if (!tile.sent.get(chunk)) unsent.add(key);
    }

    private static synchronized void open(MapStore next) {
        save();
        store = next;
        local.clear();
        unsent.clear();
        lastSaid.clear();
        source = "";
        forgetOthers();
    }

    /** Was andere gesehen haben, gehört zu einer Karte des Kartenservers. */
    private static void forgetOthers() {
        remote.clear();
        grids.clear();
        versions.clear();
        loaded.clear();
        serverNames = List.of();
        indexAt = pauseUntil = 0;
    }

    private static Tile local(String key, boolean create) {
        Tile tile = local.get(key);
        if (tile != null) return tile;
        tile = load(store.root().resolve("biome").resolve(key + ".bin"));
        if (tile == null) {
            if (!create) return null;
            tile = new Tile();
        }
        local.put(key, tile);
        // Lange nicht Gebrauchtes wieder vergessen.
        for (Iterator<Map.Entry<String, Tile>> it = local.entrySet().iterator(); local.size() > 600 && it.hasNext();) {
            var old = it.next();
            if (!old.getValue().dirty && old.getValue() != tile) it.remove();
        }
        return tile;
    }

    private static Tile load(Path file) {
        if (!Files.isRegularFile(file)) return null;
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(Files.newInputStream(file)))) {
            Tile tile = new Tile();
            for (int n = in.readInt(); n > 0 && tile.names.size() < 250; n--) tile.names.add(in.readUTF());
            in.readFully(tile.cells);
            for (byte b : tile.cells) if ((b & 0xFF) > tile.names.size()) return null;
            return tile;
        } catch (IOException e) {
            return null; // neu ansehen
        }
    }

    public static synchronized void save() {
        if (store == null) return;
        for (var entry : local.entrySet()) {
            Tile tile = entry.getValue();
            if (!tile.dirty) continue;
            Path file = store.root().resolve("biome").resolve(entry.getKey() + ".bin");
            try {
                Files.createDirectories(file.getParent());
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(temp)))) {
                    out.writeInt(tile.names.size());
                    for (String name : tile.names) out.writeUTF(name);
                    out.write(tile.cells);
                }
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                tile.dirty = false;
            } catch (IOException e) {
                HighResMapClient.LOG.warn("Could not keep the biomes: {}", e.toString());
            }
        }
    }

    /** Was über eine Gegend bekannt ist (selbst gesehen geht vor), oder {@code null}. */
    public static synchronized Grid grid(String dim, int rx, int rz) {
        if (store == null) return null;
        String key = dim + "/" + rx + "_" + rz;
        Tile mine = local(key, false), theirs = remote.get(key);
        if (mine == null && theirs == null) return null;
        long revision = (long) (mine == null ? 0 : mine.revision) << 32 | (theirs == null ? 0 : theirs.revision);
        Grid grid = grids.get(key);
        if (grid != null && grid.revision() == revision) return grid;
        List<String> names = new ArrayList<>(mine == null ? List.of() : mine.names);
        byte[] cells = mine == null ? new byte[CELLS] : mine.cells.clone();
        if (theirs != null) {
            int[] as = new int[theirs.names.size() + 1];
            for (int i = 0; i < theirs.names.size(); i++) {
                int at = names.indexOf(theirs.names.get(i));
                if (at < 0 && names.size() < 250) {
                    names.add(theirs.names.get(i));
                    at = names.size() - 1;
                }
                as[i + 1] = at + 1;
            }
            for (int i = 0; i < CELLS; i++) if (cells[i] == 0) cells[i] = (byte) as[theirs.cells[i] & 0xFF];
        }
        grid = new Grid(List.copyOf(names), cells, revision);
        if (grids.size() > 700) grids.clear();
        grids.put(key, grid);
        return grid;
    }

    /**
     * Die nächste Stelle je passendem Biom (höchstens {@code most}), die nächste zuerst. {@code matches} bekommt den Namen des
     * Bioms ({@code minecraft:plains}). Liest von der Platte: nicht auf dem Spielthread aufrufen.
     */
    public static List<Hit> find(String dim, Predicate<String> matches, int fromX, int fromZ, int most) {
        List<String> keys = new ArrayList<>();
        Path folder;
        synchronized (Biomes.class) {
            if (store == null) return List.of();
            folder = store.root().resolve("biome").resolve(dim);
            for (String key : local.keySet()) if (key.startsWith(dim + "/")) keys.add(key.substring(dim.length() + 1));
            for (String key : remote.keySet()) if (key.startsWith(dim + "/")) keys.add(key.substring(dim.length() + 1));
        }
        try (Stream<Path> files = Files.isDirectory(folder) ? Files.list(folder) : Stream.empty()) {
            files.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(".bin")).forEach(n -> keys.add(n.substring(0, n.length() - 4)));
        } catch (IOException e) {
            // dann nur, was im Speicher ist
        }
        Map<String, Hit> best = new HashMap<>();
        Map<String, Double> distance = new HashMap<>();
        for (String key : new LinkedHashSet<>(keys)) {
            String[] at = key.split("_");
            int rx = Integer.parseInt(at[0]), rz = Integer.parseInt(at[1]);
            Grid grid = grid(dim, rx, rz);
            if (grid == null) continue;
            boolean[] wanted = new boolean[grid.names().size() + 1];
            boolean any = false;
            for (int i = 0; i < grid.names().size(); i++) any |= wanted[i + 1] = matches.test(grid.names().get(i));
            if (!any) continue;
            for (int i = 0; i < CELLS; i++) {
                int n = grid.cells()[i] & 0xFF;
                if (!wanted[n]) continue;
                int x = rx * 512 + i % SIDE * 4 + 2, z = rz * 512 + i / SIDE * 4 + 2;
                double d = Math.hypot(x - fromX, z - fromZ);
                String name = grid.names().get(n - 1);
                if (d < distance.getOrDefault(name, Double.MAX_VALUE)) {
                    distance.put(name, d);
                    best.put(name, new Hit(name, x, z));
                }
            }
        }
        return best.values().stream().sorted((a, b) -> Double.compare(distance.get(a.biome()), distance.get(b.biome()))).limit(most).toList();
    }

    // ----- Zum Kartenserver ---------------------------------------------------------------------------------------------

    /**
     * Ab und zu eine Nachricht mit Chunks, die der Kartenserver noch nicht hat. {@code map}: seine Karte, {@code scope}: was sie nimmt,
     * ohne die Sperrzonen. Spielthread.
     */
    public static synchronized void share(Sender sender, String map, Worlds.World scope, String dim) {
        long now = System.currentTimeMillis();
        int connection = sender.biomes();
        if (connection == 0 || now < shareAt || store == null) return;
        shareAt = now + 3000;
        if (!map.equals(sharedMap)) {
            // Eine andere Karte hat noch nichts davon.
            sharedMap = map;
            lastSaid.clear();
            local.forEach((key, tile) -> {
                tile.sent.clear();
                unsent.add(key);
            });
        }
        if (connection != sharedConnection) {
            sharedConnection = connection;
            for (Said said : lastSaid) {
                Tile tile = local.get(said.key());
                if (tile != null) tile.sent.andNot(said.chunks());
                unsent.add(said.key());
            }
            lastSaid.clear();
        }
        for (String key : unsent) {
            if (!key.startsWith(dim + "/")) continue;
            Tile tile = local(key, false);
            String[] at = key.substring(dim.length() + 1).split("_");
            int rx = Integer.parseInt(at[0]), rz = Integer.parseInt(at[1]);
            List<String> names = new ArrayList<>();
            JsonArray chunks = new JsonArray();
            BitSet said = new BitSet(1024);
            boolean full = false;
            for (int chunk = 0; tile != null && chunk < 1024; chunk++) {
                if (tile.sent.get(chunk) || !scope.touchesChunk(dim, rx * 32 + (chunk & 31), rz * 32 + (chunk >> 5))) continue;
                StringBuilder values = new StringBuilder(16);
                for (int i = 0; i < 16; i++) {
                    int n = tile.cells[((chunk >> 5) * 4 + (i >> 2)) * SIDE + (chunk & 31) * 4 + (i & 3)] & 0xFF;
                    if (n == 0) break;
                    String name = tile.names.get(n - 1);
                    int index = names.indexOf(name);
                    if (index < 0 && names.size() < 36) {
                        names.add(name);
                        index = names.size() - 1;
                    }
                    if (index < 0) {
                        full = true; // der Rest kommt mit der nächsten Nachricht
                        break;
                    }
                    values.append(Character.forDigit(index, 36));
                }
                if (values.length() < 16) continue;
                if (chunks.size() == 300) {
                    full = true;
                    break;
                }
                JsonArray entry = new JsonArray();
                entry.add(rx * 32 + (chunk & 31));
                entry.add(rz * 32 + (chunk >> 5));
                entry.add(values.toString());
                chunks.add(entry);
                tile.sent.set(chunk);
                said.set(chunk);
            }
            if (!full) unsent.remove(key);
            if (chunks.isEmpty()) return;
            lastSaid.add(new Said(key, said));
            if (lastSaid.size() > 10) lastSaid.removeFirst();
            JsonObject body = new JsonObject();
            body.addProperty("d", dim);
            JsonArray list = new JsonArray();
            names.forEach(list::add);
            body.add("n", list);
            body.add("c", chunks);
            JsonObject message = new JsonObject();
            message.add("biome", body);
            sender.say(message.toString());
            return;
        }
    }

    // ----- Vom Kartenserver ---------------------------------------------------------------------------------------------

    private static final Map<String, Integer> versions = new HashMap<>();
    private static final Map<String, Integer> loaded = new HashMap<>();
    private static List<String> serverNames = List.of();
    private static long indexAt;
    /** Nach einem Fehler erst einmal nicht wieder fragen. */
    private static long pauseUntil;
    /** Woher {@link #remote} stammt. */
    private static String source = "";
    private static volatile boolean fetching;
    private static HttpClient http;

    /**
     * Holt, was andere gesehen haben, für die Gegenden im Blick. {@code base}: die Adresse {@code /<karte>/biome},
     * {@code token}: Ausweis eines Mitglieds oder {@code null}, {@code serverDim}: die Dimension auf dem Server.
     */
    public static synchronized void fetch(URI base, String token, String serverDim, String dim, List<int[]> regions) {
        if (store == null || fetching) return;
        long now = System.currentTimeMillis();
        String from = base + " " + serverDim.substring(0, serverDim.length() - dim.length());
        if (!from.equals(source)) {
            forgetOthers();
            source = from;
        }
        if (now < pauseUntil) return;
        List<String> wanted = new ArrayList<>();
        for (int[] r : regions) {
            String key = r[0] + "_" + r[1];
            Integer version = versions.get(serverDim + "/" + key);
            if (version != null && !version.equals(loaded.get(serverDim + "/" + key)) && wanted.size() < 6) wanted.add(key);
        }
        boolean index = now - indexAt > 300_000;
        if (!index && wanted.isEmpty()) return;
        if (index) indexAt = now;
        fetching = true;
        if (worker == null) worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "hrmp-biome");
            t.setDaemon(true);
            return t;
        });
        MapStore current = store;
        CompletableFuture.runAsync(() -> {
            try {
                if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
                if (index) readIndex(current, from, get(base, token));
                for (String key : wanted) readTile(current, from, serverDim, dim, key, get(URI.create(base + "/" + serverDim + "/" + key), token));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException e) {
                failed(index, e.toString());
            } finally {
                fetching = false;
            }
        }, worker);
    }

    private static String lastFailure = "";

    private static synchronized void failed(boolean index, String why) {
        if (!why.equals(lastFailure)) HighResMapClient.LOG.warn("Biomes of the map server: {}", why);
        lastFailure = why;
        pauseUntil = System.currentTimeMillis() + 20_000;
        if (index) indexAt = 0;
    }

    /** {@code null}: Das gibt es dort nicht. */
    private static JsonObject get(URI address, String token) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(address);
        if (token != null) request.header("Authorization", "Bearer " + token);
        HttpResponse<byte[]> response = Web.get(http, request.build(), 4 << 20, 30);
        if (response.statusCode() == 404) return null;
        if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
        return JsonParser.parseString(new String(response.body(), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static synchronized void readIndex(MapStore current, String from, JsonObject answer) {
        if (answer == null || current != store || !from.equals(source)) return;
        List<String> names = new ArrayList<>();
        for (JsonElement e : answer.getAsJsonArray("n")) names.add(e.getAsString());
        serverNames = names;
        for (var dim : answer.getAsJsonObject("r").entrySet()) {
            for (var region : dim.getValue().getAsJsonObject().entrySet()) versions.put(dim.getKey() + "/" + region.getKey(), region.getValue().getAsInt());
        }
    }

    private static synchronized void readTile(MapStore current, String from, String serverDim, String dim, String key, JsonObject answer) {
        if (current != store || !from.equals(source)) return;
        int version = versions.getOrDefault(serverDim + "/" + key, 0);
        loaded.put(serverDim + "/" + key, version);
        if (answer == null) return;
        byte[] cells = Base64.getDecoder().decode(answer.get("c").getAsString());
        if (cells.length != CELLS) return;
        Tile tile = new Tile();
        tile.names.addAll(serverNames);
        for (int i = 0; i < CELLS; i++) tile.cells[i] = (cells[i] & 0xFF) <= serverNames.size() ? cells[i] : 0;
        remote.put(dim + "/" + key, tile);
    }
}
