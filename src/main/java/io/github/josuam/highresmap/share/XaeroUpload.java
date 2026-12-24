package io.github.josuam.highresmap.share;

import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SharedMap;
import io.github.josuam.highresmap.biome.Biomes;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.XaeroImport;
import io.github.josuam.highresmap.share.core.Column;
import io.github.josuam.highresmap.share.core.Outbox;
import io.github.josuam.highresmap.share.core.Part;
import io.github.josuam.highresmap.share.core.Reconciler;
import io.github.josuam.highresmap.share.core.Sender;
import io.github.josuam.highresmap.core.SharedFormat;
import io.github.josuam.highresmap.share.core.Tex;
import io.github.josuam.highresmap.share.core.Web;
import io.github.josuam.highresmap.share.core.Worlds;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingDeque;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;

/**
 * „Mit Xaero synchronisieren“: was in Xaeros Weltkarte steht und auf der gemeinsamen Karte noch fehlt, geht dorthin. Was die
 * Grundkarte der Webseite schon hat, bleibt hier; was seither irgendwer mit der Mod gesehen hat, lässt der Kartenserver weg
 * (gemessene Daten gehen vor). Gesendet wird nur, wenn nichts Aktuelles wartet. Nur Oberwelt.
 */
public final class XaeroUpload implements Sender.Bulk {
    private static final String DONE = "xaero-upload.txt";
    /** So viele fertige Chunks liest der Leser höchstens voraus. */
    private static final int AHEAD = 192;

    private static volatile XaeroUpload running;

    private final Sender sender;
    private final MapStore store;
    /** Fertige Chunks, die auf den Sender warten; höchstens {@link #AHEAD}. */
    private final LinkedBlockingDeque<List<Outbox.Item>> chunks = new LinkedBlockingDeque<>();
    /** Je Gegend, wie viele Chunks noch nicht bestätigt sind; bei null wird sie gemerkt. */
    private final Map<String, Integer> open = new ConcurrentHashMap<>();
    private final Map<String, String> marks = new ConcurrentHashMap<>();
    private final Map<String, BlockLooks.Look> looks = new HashMap<>();
    private final BlockLooks blockLooks = new BlockLooks();
    private volatile int sent;

    private XaeroUpload(Sender sender, MapStore store) {
        this.sender = sender;
        this.store = store;
    }

    /** Ob der Knopf auch hochlädt. */
    public static boolean possible() {
        return ShareClient.oldMapSender() != null;
    }

    /** Nach dem Import auf dem Spielthread: hochladen, falls verbunden. */
    public static void start(MapStore store, Path profiles) {
        Sender sender = ShareClient.oldMapSender();
        Worlds.World world = ShareClient.currentMapWorld();
        String[] web = SharedMap.webSources();
        if (sender == null || world == null || web == null || running != null && running.sender == sender) return;
        XaeroUpload upload = new XaeroUpload(sender, store);
        running = upload;
        sender.bulk(upload);
        String key = store.root().getFileName().toString(), chosen = Settings.xaeroMap;
        String mapName = ShareClient.mapHere() == null ? "" : ShareClient.mapHere().map();
        Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("hrmp-xaero-up").start(() -> {
            try {
                upload.read(world, web[0], web[2], mapName, key, profiles, chosen);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception | OutOfMemoryError e) {
                HighResMapClient.LOG.warn("Xaero upload failed", e);
                upload.finish(Component.translatable("high_resolution_map_picture.status.failed", String.valueOf(e.getMessage())));
            }
        });
    }

    private void read(Worlds.World world, String basis, String prefix, String mapName, String worldKey, Path profiles, String chosen)
            throws IOException, InterruptedException {
        String dimension = prefix.isEmpty() ? "overworld" : prefix + "_overworld";
        Map<String, List<Path>> regions = XaeroImport.regionFiles(store, worldKey, profiles, chosen);
        Map<String, Integer> tints = XaeroImport.tintColors(store);
        Path doneFile = store.root().resolve(DONE);
        Set<String> done = new HashSet<>(Files.isRegularFile(doneFile) ? Files.readAllLines(doneFile, StandardCharsets.UTF_8) : List.of());
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()) {
            byte[] list = get(http, basis + "/index.js");
            if (list == null) throw new IOException("Die Grundkarte ist nicht erreichbar.");
            String text = new String(list, StandardCharsets.UTF_8);
            JsonObject dims = JsonParser.parseString(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1)).getAsJsonObject().getAsJsonObject("dims");
            JsonObject base = dims.has(dimension) ? dims.getAsJsonObject(dimension).getAsJsonObject("t") : new JsonObject();
            int number = 0;
            for (var region : regions.entrySet()) {
                number++;
                if (!alive()) return;
                String id = region.getKey(), mark = mapName + "\t" + dimension + "\t" + id + "\t" + XaeroImport.newest(region.getValue());
                if (done.contains(mark)) continue;
                int split = id.indexOf('_');
                int rx = Integer.parseInt(id.substring(0, split)), rz = Integer.parseInt(id.substring(split + 1));
                // Was die Grundkarte schon hat, ist gemessen und bleibt.
                SharedFormat.Tile[] under = new SharedFormat.Tile[4];
                for (int i = 0; i < 4; i++) {
                    int tx = rx * 2 + (i & 1), tz = rz * 2 + (i >> 1);
                    JsonElement version = base.get(tx + "_" + tz);
                    if (version == null) continue;
                    byte[] file = get(http, basis + "/" + dimension + "/" + tx + "_" + tz + ".bin?v=" + version.getAsString().replaceAll("[^A-Za-z0-9]", ""));
                    if (file == null || (under[i] = SharedFormat.base(file)) == null) throw new IOException("Die Grundkarte ist nicht erreichbar.");
                }
                Map<Long, XaeroImport.Column[]> found = XaeroImport.chunks(region.getValue(), rx, rz);
                found.keySet().removeIf(key -> covered(under, rx, rz, (int) (key >> 32), key.intValue()));
                learn(found);
                List<List<Outbox.Item>> ready = new ArrayList<>();
                long now = System.currentTimeMillis();
                for (var chunk : found.entrySet()) {
                    int cx = (int) (chunk.getKey() >> 32), cz = chunk.getKey().intValue();
                    String[] biomes = new String[16];
                    for (int i = 0; i < 16; i++) {
                        XaeroImport.Column saved = chunk.getValue()[((i & 3) * 4 + 2) << 4 | (i >> 2) * 4 + 2];
                        if (saved != null && !saved.biome().startsWith("minecraft:#")) biomes[i] = saved.biome();
                    }
                    Biomes.record("overworld", cx, cz, biomes);
                    List<Outbox.Item> items = new ArrayList<>(256);
                    for (int i = 0; i < 256; i++) {
                        XaeroImport.Column saved = chunk.getValue()[i];
                        if (saved == null) continue;
                        int x = cx << 4 | i >> 4, z = cz << 4 | i & 15;
                        Worlds.Area area = world.areaAt("overworld", x, z);
                        // In einem Höhlen-Ausschnitt zeigt die Karte nicht die Oberfläche, die Xaero kennt.
                        if (area != null && area.sliced()) continue;
                        Column column = column(saved, tints);
                        Tex[] textures = column.textures();
                        if (textures[0] != null || textures[1] != null || textures[2] != null) items.add(new Outbox.Item("overworld", x, z, column, now, true));
                    }
                    if (!items.isEmpty()) ready.add(items);
                }
                if (ready.isEmpty()) {
                    remember(mark);
                    continue;
                }
                open.put(id, ready.size());
                marks.put(id, mark);
                for (List<Outbox.Item> items : ready) {
                    while (chunks.size() > AHEAD) {
                        if (!alive()) return;
                        Thread.sleep(200);
                    }
                    chunks.add(items);
                    show(Component.translatable("high_resolution_map_picture.xaero.upload", number, regions.size(), sent));
                }
            }
        }
        while (!open.isEmpty()) {
            if (!alive()) return;
            Thread.sleep(500);
        }
        finish(Component.translatable("high_resolution_map_picture.xaero.uploaded", sent));
    }

    /** Die Blocknamen, die Xaero nennt und noch niemand nachgesehen hat: das geht nur auf dem Spielthread. */
    private void learn(Map<Long, XaeroImport.Column[]> found) {
        Set<String> unknown = new HashSet<>();
        unknown.add("minecraft:grass_block[snowy=false]");
        for (XaeroImport.Column[] columns : found.values()) {
            for (XaeroImport.Column c : columns) {
                if (c == null) continue;
                if (c.block() != null) unknown.add(c.block());
                unknown.addAll(c.overlays());
            }
        }
        unknown.removeAll(looks.keySet());
        if (unknown.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        Map<String, BlockLooks.Look> learned = mc.submit(() -> {
            Map<String, BlockLooks.Look> result = new HashMap<>();
            for (String name : unknown) {
                try {
                    BlockState state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, name, false).blockState();
                    result.put(name, blockLooks.of(mc, state));
                } catch (Exception e) {
                    result.put(name, null); // ein Block, den dieses Spiel nicht (mehr) kennt
                }
            }
            return result;
        }).join();
        looks.putAll(learned);
    }

    /** Wie {@link ChangeWatcher#read}: oben das Durchsichtige (höchstens zwei), darunter der erste Block, der alles verdeckt. */
    private Column column(XaeroImport.Column saved, Map<String, Integer> tints) {
        Column column = Column.empty();
        int see = 0;
        for (String overlay : saved.overlays()) {
            BlockLooks.Look look = looks.get(overlay);
            if (look == null || look.opaque() || see >= Column.LAYERS - 1 || see > 0 && column.textures()[see - 1] == look.texture()) continue;
            put(column, see, look, overlay, saved.top() - see, saved.biome(), tints);
            see++;
        }
        BlockLooks.Look look = saved.block() == null ? null : looks.get(saved.block());
        if (look == null) return column;
        if (look.opaque()) {
            put(column, Column.LAYERS - 1, look, saved.block(), saved.height(), saved.biome(), tints);
            return column;
        }
        if (see < Column.LAYERS - 1) put(column, see, look, saved.block(), saved.height(), saved.biome(), tints);
        // Unter Blume, Glas und dergleichen hat Xaero nichts gespeichert: dort liegt Wiese.
        String grass = "minecraft:grass_block[snowy=false]";
        BlockLooks.Look ground = looks.get(grass);
        if (ground != null) put(column, Column.LAYERS - 1, ground, grass, saved.height() - 1, saved.biome(), tints);
        return column;
    }

    private static void put(Column column, int layer, BlockLooks.Look look, String state, int height, String biome, Map<String, Integer> tints) {
        column.textures()[layer] = look.texture();
        column.heights()[layer] = (short) height;
        int colour = 0xFFFFFF;
        if (look.tint() != null) {
            int bracket = state.indexOf('[');
            String block = bracket < 0 ? state : state.substring(0, bracket);
            colour = tints.getOrDefault(block + " " + biome, tints.getOrDefault(block + " minecraft:plains", 0xFFFFFF));
        }
        column.colors()[layer] = colour;
    }

    private static boolean covered(SharedFormat.Tile[] under, int rx, int rz, int cx, int cz) {
        int x = (cx << 4) - rx * 512, z = (cz << 4) - rz * 512;
        SharedFormat.Tile tile = under[(x >= SharedFormat.SIDE ? 1 : 0) + (z >= SharedFormat.SIDE ? 2 : 0)];
        if (tile == null) return false;
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int at = (z % SharedFormat.SIDE + dz) * SharedFormat.SIDE + x % SharedFormat.SIDE + dx;
                for (int layer = 0; layer < Column.LAYERS; layer++) if (tile.id()[layer * SharedFormat.CELLS + at] != 0) return true;
            }
        }
        return false;
    }

    private static byte[] get(HttpClient http, String address) throws IOException, InterruptedException {
        HttpResponse<byte[]> response = Web.get(http, HttpRequest.newBuilder(URI.create(address)).build(), 16 << 20, 60);
        return response.statusCode() == 200 ? response.body() : null;
    }

    /**
     * Endet, wenn die Verbindung eine andere ist (Server verlassen, Welt gewechselt): dann gehört nichts mehr dorthin. Reißt sie nur
     * kurz ab, wartet der Upload, bis der Sender wieder da ist.
     */
    private boolean alive() {
        if (running != this) return false;
        if (ShareClient.current(sender)) return true;
        finish(Component.translatable("high_resolution_map_picture.xaero.upload_stopped"));
        return false;
    }

    private void finish(Component line) {
        if (running != this) return;
        running = null;
        sender.bulk(null);
        chunks.clear();
        show(line);
        HighResMapClient.chat(Component.translatable("high_resolution_map_picture.msg.prefixed", line));
    }

    private static void show(Component line) {
        HighResMapClient.renderStatus = line;
    }

    private synchronized void remember(String mark) {
        try {
            Files.writeString(store.root().resolve(DONE), mark + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not note the uploaded Xaero region", e);
        }
    }

    // ----- Der Sender holt sich die Teile (sein Thread) ------------------------------------------------------------------

    @Override
    public List<Outbox.Item> next(Map<String, Integer> known) {
        List<Outbox.Item> part = new ArrayList<>(4000);
        for (List<Outbox.Item> chunk; (chunk = chunks.peek()) != null;) {
            int before = part.size();
            part.addAll(chunk);
            if (Part.fits(part, known) < part.size()) {
                // Nur ganze Chunks: der Rest käme beim Kartenserver zu spät.
                if (before == 0) part.subList(Part.fits(part, known), part.size()).clear();
                else {
                    part.subList(before, part.size()).clear();
                    break;
                }
            }
            chunks.poll();
        }
        return part;
    }

    @Override
    public void done(List<Outbox.Item> items) {
        Map<String, Set<Long>> perRegion = new HashMap<>();
        for (Outbox.Item item : items) {
            perRegion.computeIfAbsent((item.x() >> 9) + "_" + (item.z() >> 9), k -> new HashSet<>())
                    .add((long) (item.x() >> 4) << 32 | (item.z() >> 4) & 0xFFFFFFFFL);
        }
        perRegion.forEach((region, confirmed) -> {
            sent += confirmed.size();
            if (open.computeIfPresent(region, (k, left) -> left - confirmed.size() > 0 ? left - confirmed.size() : null) == null) {
                String mark = marks.remove(region);
                if (mark != null) remember(mark);
            }
        });
    }

    @Override
    public void back(List<Outbox.Item> items) {
        // Chunk für Chunk: Nach einem Abriss passt womöglich weniger in einen Teil als vorher.
        Map<Long, List<Outbox.Item>> perChunk = new LinkedHashMap<>();
        for (Outbox.Item item : items) perChunk.computeIfAbsent(Reconciler.key(item.x() >> 4, item.z() >> 4), k -> new ArrayList<>()).add(item);
        perChunk.values().forEach(chunks::addFirst);
    }
}
