package io.github.josuam.highresmap.core;

import java.io.BufferedInputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipInputStream;

/**
 * Fills the map from the files of Xaero's World Map (surface of the overworld). Only chunks the map has never seen are
 * filled, so nothing newer is overwritten. Works without Minecraft: which block gets which picture and colour comes from two
 * tables the mod writes while the game runs ({@code xaero-blocks.tsv}, {@code xaero-tints.tsv} in the folder of the world).
 */
public final class XaeroImport {
    public static final String BLOCKS = "xaero-blocks.tsv";
    public static final String TINTS = "xaero-tints.tsv";
    /** Setting of the mod: the name of the Xaero map to take; empty = the one that fits the map best. */
    public static final String MAP_SETTING = "xaero.map";
    private static final String DONE = "xaero-done.txt";
    private static final String LAYER = "minecraft_overworld";
    /** Chunks of the website maps per update packet, so the upload starts early and nothing huge is held. */
    private static final int PACKET = 20000;

    /** What happens: {@code done} of {@code total} steps and a sentence. */
    public interface Listener {
        void report(int done, int total, String text);
        default boolean cancelled() { return false; }
    }

    public record Result(int chunks, int unknownBlocks, int webChunks) {}

    /** Held while a world is open in the game, so that a run from outside never writes the same map at the same time. */
    public static final String LOCK = "in-use.lock";

    /** One column as Xaero saved it. Block names look like {@code minecraft:oak_log[axis=y]}. */
    record Column(String block, int height, int top, List<String> overlays, String biome) {}

    interface Sink {
        void column(int x, int z, Column column);
    }

    private record Look(int id, boolean opaque, boolean water, String tint) {}

    private XaeroImport() {}

    // ---- command line -------------------------------------------------------------------------------------------------

    /**
     * {@code XaeroImport <profile folder> <folder with all profiles>}: imports into the map of that profile from the
     * Xaero maps of all profiles and writes the data for the website.
     */
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: XaeroImport <profile> <profiles>");
            System.exit(2);
        }
        Path profile = Path.of(args[0]), profiles = Path.of(args[1]);
        Listener out = (done, total, text) -> System.out.println("PROGRESS\t" + done + "\t" + total + "\t" + text);
        try {
            Result r = run(profile, profiles, null, null, out);
            System.out.println("DONE\t" + r.chunks() + "\t" + r.webChunks() + "\t" + r.unknownBlocks());
        } catch (IOException | RuntimeException e) {
            System.out.println("FAILED\t" + e.getMessage());
            System.exit(1);
        }
    }

    /**
     * {@code open} and {@code openTimes}: the map that is in use right now (in the game), or {@code null} to open the maps of
     * the profile. Returns what was added.
     */
    public static Result run(Path profile, Path profiles, MapStore open, ChunkTimes openTimes, Listener listener) throws IOException {
        Path data = profile.resolve("high-resolution-map-picture");
        List<Path> worlds = new ArrayList<>();
        if (open != null) worlds.add(open.root());
        else if (Files.isDirectory(data)) {
            try (Stream<Path> s = Files.list(data)) {
                s.filter(p -> p.getFileName().toString().startsWith("server_") && Files.isRegularFile(p.resolve(BLOCKS))).forEach(worlds::add);
            }
        }
        if (worlds.isEmpty()) throw new IOException("Start Minecraft once with this version of the mod and join your server, then try again.");

        Properties settings = new Properties();
        Path config = profile.resolve("config").resolve("high-resolution-map-picture.properties");
        if (Files.isRegularFile(config)) {
            try (var in = Files.newInputStream(config)) {
                settings.load(in);
            }
        }
        int chunks = 0, web = 0;
        Set<String> unknown = new HashSet<>();
        for (Path world : worlds) {
            String key = world.getFileName().toString();
            try (FileChannel lock = open != null ? null : FileChannel.open(world.resolve(LOCK), StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                if (lock != null && lock.tryLock() == null) throw new IOException("Minecraft has this map open. Close the game or use the button in the game.");
                MapStore store = open != null ? open : new MapStore(world, 8);
                ChunkTimes times = openTimes != null ? openTimes : new ChunkTimes(store);
                Set<Long> added = importWorld(store, times, key, profiles, settings.getProperty(MAP_SETTING, ""), listener, unknown);
                chunks += added.size();
                web += writeWeb(store, data, key, settings, listener);
            }
        }
        return new Result(chunks, unknown.size(), web);
    }

    // ---- import ------------------------------------------------------------------------------------------------------

    /** One of Xaero's maps of this server: its name there and how many files it has. */
    public record XaeroMap(String name, int files) {}

    /** The maps Xaero has for this server, over all profiles, the biggest first (for the choice in the game). */
    public static List<XaeroMap> maps(Path profiles, String worldKey) {
        Map<String, Integer> found = new HashMap<>();
        try {
            for (var candidates : candidates(worldKey, profiles)) {
                for (var map : candidates.entrySet()) {
                    try (Stream<Path> files = Files.list(map.getKey())) {
                        int count = (int) files.filter(f -> f.getFileName().toString().endsWith(".zip")).count();
                        if (count > 0) found.merge(map.getValue(), count, Math::max);
                    }
                }
            }
        } catch (IOException e) {
            return List.of();
        }
        return found.entrySet().stream().map(e -> new XaeroMap(e.getKey(), e.getValue()))
                .sorted((a, b) -> a.files() != b.files() ? b.files() - a.files() : a.name().compareTo(b.name())).toList();
    }

    /** Per profile the overworld folders of this server with the name Xaero shows for each. */
    private static List<Map<Path, String>> candidates(String worldKey, Path profiles) throws IOException {
        List<Map<Path, String>> result = new ArrayList<>();
        String server = worldKey.substring("server_".length());
        List<Path> all = new ArrayList<>();
        all.add(profiles);
        try (Stream<Path> s = Files.list(profiles)) {
            s.sorted().forEach(all::add);
        }
        for (Path profile : all) {
            Path map = profile.resolve("xaero").resolve("world-map");
            if (!Files.isDirectory(map)) map = profile.resolve("XaeroWorldMap");
            if (!Files.isDirectory(map)) continue;
            Map<Path, String> here = new TreeMap<>();
            try (Stream<Path> servers = Files.list(map)) {
                for (Path folder : (Iterable<Path>) servers::iterator) {
                    String name = folder.getFileName().toString();
                    if (!name.startsWith("Multiplayer_") || !name.substring(12).replaceAll("[^A-Za-z0-9_.-]", "_").equalsIgnoreCase(server)) continue;
                    Path dimension = folder.resolve("null");
                    if (!Files.isDirectory(dimension)) continue;
                    Map<String, String> names = names(folder.resolve("dimension_config.txt"));
                    names.putAll(names(dimension.resolve("dimension_config.txt")));
                    try (Stream<Path> subs = Files.list(dimension)) {
                        for (Path sub : (Iterable<Path>) subs::iterator) {
                            if (!Files.isDirectory(sub)) continue;
                            String folderName = sub.getFileName().toString();
                            here.put(sub, names.getOrDefault(folderName, folderName));
                        }
                    }
                }
            }
            result.add(here);
        }
        return result;
    }

    /** Lines like {@code MWName:mw$793488921:Main}. */
    private static Map<String, String> names(Path config) {
        Map<String, String> result = new HashMap<>();
        if (!Files.isRegularFile(config)) return result;
        try {
            for (String line : Files.readAllLines(config, StandardCharsets.UTF_8)) {
                String[] p = line.split(":", 3);
                if (p.length == 3 && p[0].equals("MWName")) result.put(p[1], p[2].strip());
            }
        } catch (IOException e) {
            // without names the folders are listed
        }
        return result;
    }

    /** The overworld folders to take: in each profile the chosen map, or without a choice the one that fits best. */
    static List<Path> sources(MapStore store, String worldKey, Path profiles, String chosen) throws IOException {
        List<Path> result = new ArrayList<>();
        for (var candidates : candidates(worldKey, profiles)) {
            Path best = null;
            double bestShare = 0.5;
            for (var candidate : candidates.entrySet()) {
                if (!chosen.isEmpty()) {
                    if (candidate.getValue().equals(chosen)) result.add(candidate.getKey());
                    continue;
                }
                double share = fit(store, candidate.getKey());
                if (share > bestShare) { bestShare = share; best = candidate.getKey(); }
            }
            if (best != null) result.add(best);
        }
        return result;
    }

    /**
     * How well a Xaero folder fits the map: the share of columns, out of those both know, that show the same block. A server
     * with several worlds has one folder per world.
     */
    private static double fit(MapStore store, Path folder) throws IOException {
        int[] same = {0}, both = {0};
        int regions = 0;
        for (int[] r : store.regions(LAYER)) {
            Path file = folder.resolve(r[0] + "_" + r[1] + ".zip");
            if (!Files.isRegularFile(file)) continue;
            Region region = store.readRegion(LAYER, r[0], r[1]);
            if (region == null) continue;
            try {
                read(file, r[0], r[1], (x, z, c) -> {
                    int i = Region.index(x, z);
                    Palette.Entry ours = store.palette.get(region.paletteId[Region.LAYERS - 1][i]);
                    if (ours == null || c.block() == null) return;
                    both[0]++;
                    if (ours.blockName().equals(plain(c.block()))) same[0]++;
                });
            } catch (IOException e) {
                continue;
            }
            if (both[0] > 200_000 || ++regions >= 12) break;
        }
        return both[0] < 2000 ? 0 : same[0] / (double) both[0];
    }

    private static String plain(String state) {
        int bracket = state.indexOf('[');
        return bracket < 0 ? state : state.substring(0, bracket);
    }

    private static Set<Long> importWorld(MapStore store, ChunkTimes times, String worldKey, Path profiles, String chosen, Listener listener, Set<String> unknown) throws IOException {
        Map<String, Look> looks = looks(store.root().resolve(BLOCKS));
        Map<String, Integer> tints = tints(store.root().resolve(TINTS));
        listener.report(0, 1, "Looking for Xaero maps");
        List<Path> folders = sources(store, worldKey, profiles, chosen);
        if (folders.isEmpty() && !chosen.isEmpty()) throw new IOException("There is no Xaero map called " + chosen + " for " + worldKey + ".");
        if (folders.isEmpty()) throw new IOException("No Xaero map fits " + worldKey + ". Fly around once on this server with the mod, then try again.");

        // Per region the files of all folders, oldest first: a newer file overwrites an older one.
        TreeMap<String, List<Path>> regions = new TreeMap<>();
        for (Path folder : folders) {
            try (Stream<Path> files = Files.list(folder)) {
                for (Path file : (Iterable<Path>) files::iterator) {
                    String name = file.getFileName().toString();
                    if (name.matches("-?\\d+_-?\\d+\\.zip")) regions.computeIfAbsent(name, n -> new ArrayList<>()).add(file);
                }
            }
        }
        Path doneFile = store.root().resolve(DONE);
        Set<String> done = new HashSet<>(Files.isRegularFile(doneFile) ? Files.readAllLines(doneFile, StandardCharsets.UTF_8) : List.of());

        Set<Long> added = new LinkedHashSet<>();
        int number = 0;
        for (var entry : regions.entrySet()) {
            if (listener.cancelled()) break;
            number++;
            List<Path> files = entry.getValue();
            files.sort((a, b) -> Long.compare(modified(b), modified(a)));
            String[] at = entry.getKey().substring(0, entry.getKey().length() - 4).split("_");
            int rx = Integer.parseInt(at[0]), rz = Integer.parseInt(at[1]);
            Set<Long> here = new HashSet<>();
            for (Path file : files) { // newest first: it claims its chunks, older files only add the rest
                String mark = file + "\t" + modified(file);
                if (done.contains(mark)) continue;
                try {
                    fill(store, times, looks, tints, file, rx, rz, here, unknown);
                } catch (IOException | RuntimeException e) {
                    System.err.println("Skipped " + file + ": " + e);
                    continue;
                }
                done.add(mark);
                times.save();
                Files.writeString(doneFile, mark + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            added.addAll(here);
            listener.report(number, regions.size(), added.size() + " new chunks");
        }
        return added;
    }

    private static long modified(Path file) {
        try {
            return Files.getLastModifiedTime(file).toMillis() / 1000;
        } catch (IOException e) {
            return 0;
        }
    }

    private static void fill(MapStore store, ChunkTimes times, Map<String, Look> looks, Map<String, Integer> tints, Path file, int rx, int rz,
            Set<Long> claimed, Set<String> unknown) throws IOException {
        long time = modified(file);
        Region region = store.region(LAYER, rx, rz, true);
        int before = region.version;
        Map<Long, Boolean> free = new HashMap<>();
        short[] ids = new short[Region.LAYERS];
        short[] heights = new short[Region.LAYERS];
        int[] colors = new int[Region.LAYERS];
        Set<Long> filled = new HashSet<>();
        // Chests, banners and the like have no picture from above, and Xaero saved nothing below them: the ground next to them.
        Look[] ground = {null};
        read(file, rx, rz, (x, z, c) -> {
            int cx = x >> 4, cz = z >> 4;
            long key = ImageRenderer.chunkKey(cx, cz);
            if (!free.computeIfAbsent(key, k -> !claimed.contains(k) && times.seconds(LAYER, cx, cz) == 0)) return;
            Arrays.fill(ids, (short) 0);
            Arrays.fill(heights, (short) 0);
            Arrays.fill(colors, 0);
            int layer = 0;
            int surface = c.top();
            for (String overlay : c.overlays()) {
                Look look = looks.get(overlay);
                if (look == null) { unknown.add(overlay); continue; }
                if (layer >= Region.LAYERS - 1 || (layer > 0 && ids[layer - 1] == look.id())) continue;
                ids[layer] = (short) look.id();
                heights[layer] = (short) (surface - layer);
                colors[layer] = color(look, tints, c.biome());
                layer++;
            }
            if (c.block() != null && !c.block().equals("minecraft:air")) {
                Look look = looks.get(c.block());
                if (look == null) {
                    unknown.add(c.block());
                    look = ground[0];
                } else if (look.opaque()) {
                    ground[0] = look;
                }
                if (look != null) {
                    int at = look.opaque() ? Region.LAYERS - 1 : Math.min(layer, Region.LAYERS - 2);
                    // Flowers, grass, glass and the like: Xaero saved nothing below them, so the ground of this place goes there.
                    Look below = ground[0] != null ? ground[0] : looks.get("minecraft:grass_block[snowy=false]");
                    if (!look.opaque() && below != null) {
                        ids[Region.LAYERS - 1] = (short) below.id();
                        heights[Region.LAYERS - 1] = (short) (c.height() - 1);
                        colors[Region.LAYERS - 1] = color(below, tints, c.biome());
                    }
                    ids[at] = (short) look.id();
                    heights[at] = (short) c.height();
                    colors[at] = color(look, tints, c.biome());
                }
            }
            if (ids[0] == 0 && ids[1] == 0 && ids[2] == 0) return;
            region.set(Region.index(x, z), ids, heights, colors);
            filled.add(key);
        });
        for (long key : filled) {
            times.mark(LAYER, region, (int) (key >> 32), (int) key, Math.max(60, time));
            claimed.add(key);
        }
        if (region.version != before) store.keep(LAYER, region);
    }

    private static int color(Look look, Map<String, Integer> tints, String biome) {
        if (look.tint().equals("-")) return 0xFFFFFF;
        Integer c = tints.get(look.tint() + " " + biome);
        if (c == null) c = tints.get(look.tint() + " minecraft:plains");
        return c == null ? 0xFFFFFF : c;
    }

    private static Map<String, Look> looks(Path file) throws IOException {
        Map<String, Look> result = new HashMap<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] p = line.split("\t");
            if (p.length >= 5) result.put(p[0], new Look(Integer.parseInt(p[1]), p[2].equals("1"), p[3].equals("1"), p[4]));
        }
        return result;
    }

    private static Map<String, Integer> tints(Path file) throws IOException {
        Map<String, Integer> result = new HashMap<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] p = line.split("\t");
            if (p.length >= 3) result.put(p[0] + " " + p[1], Integer.parseInt(p[2]));
        }
        return result;
    }

    // ---- website -----------------------------------------------------------------------------------------------------

    /** Writes everything of the website areas that the website does not have yet; returns the number of chunks. */
    private static int writeWeb(MapStore store, Path data, String world, Properties settings, Listener listener) throws IOException {
        List<WebExport.Area> areas = areas(settings, world);
        if (areas.isEmpty()) return 0;
        Path web = data.resolve("web");
        String own = settings.getProperty("web.folder", "").strip();
        if (!own.isEmpty() && Path.of(own).isAbsolute()) web = Path.of(own);
        int shadow = number(settings, "shadowStrength", 40), length = number(settings, "shadowLength", 100);
        List<Map.Entry<String, Long>> all = new ArrayList<>();
        WebExport.recorded(store, areas).forEach((layer, keys) -> keys.forEach(key -> all.add(Map.entry(layer, key))));
        int written = 0;
        for (int from = 0; from < all.size() && !listener.cancelled(); from += PACKET) {
            Map<String, List<Long>> part = new HashMap<>();
            for (var e : all.subList(from, Math.min(all.size(), from + PACKET))) part.computeIfAbsent(e.getKey(), l -> new ArrayList<>()).add(e.getValue());
            written += WebExport.update(store, web, world, areas, part, shadow, length, true, null);
            listener.report(Math.min(all.size(), from + PACKET), all.size(), written + " chunks for the website");
        }
        return written;
    }

    private static int number(Properties p, String key, int fallback) {
        try {
            return Integer.parseInt(p.getProperty(key, "").trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static List<WebExport.Area> areas(Properties p, String world) {
        List<WebExport.Area> result = new ArrayList<>();
        if (!Boolean.parseBoolean(p.getProperty("web.enabled"))) return result;
        for (int i = 0; i < 64; i++) {
            String key = "preset." + i + ".";
            String area = p.getProperty(key + "area");
            if (area == null || !Boolean.parseBoolean(p.getProperty(key + "web"))) continue;
            String own = p.getProperty(key + "world", "");
            if (!own.isEmpty() && !own.equals(world)) continue;
            String[] c = area.split(",");
            if (c.length != 4) continue;
            int x1 = Integer.parseInt(c[0].trim()), z1 = Integer.parseInt(c[1].trim()), x2 = Integer.parseInt(c[2].trim()), z2 = Integer.parseInt(c[3].trim());
            result.add(new WebExport.Area(p.getProperty(key + "name", ""), WebExport.areaDimension(p.getProperty(key + "layer", LAYER)),
                    Math.min(x1, x2), Math.min(z1, z2), Math.max(x1, x2), Math.max(z1, z2)));
        }
        return result;
    }

    // ---- the files of Xaero's World Map ------------------------------------------------------------------------------

    /** Reads one region file ({@code <rx>_<rz>.zip}, save format 4 to 8) and hands over every saved column. */
    static void read(Path file, int rx, int rz, Sink sink) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(Files.newInputStream(file), 1 << 16))) {
            if (zip.getNextEntry() == null) throw new IOException("Empty file");
            DataInputStream in = new DataInputStream(new BufferedInputStream(zip, 1 << 16));
            int first = in.read();
            if (first != 255) throw new IOException("Old Xaero format");
            int version = in.readInt();
            int minor = version & 0xFFFF, major = version >>> 16;
            if (major < 4 || major > 8) throw new IOException("Unknown Xaero format " + major + "." + minor);
            if (major == 2 && minor >= 5) in.read();
            List<String> states = new ArrayList<>(), biomes = new ArrayList<>();
            for (int tileChunk = in.read(); tileChunk >= 0; tileChunk = in.read()) {
                int tcx = tileChunk >> 4, tcz = tileChunk & 15;
                for (int tx = 0; tx < 4; tx++) {
                    for (int tz = 0; tz < 4; tz++) {
                        int parameters = in.readInt();
                        if (parameters == -1) continue;
                        int x0 = rx * Region.SIZE + tcx * 64 + tx * 16, z0 = rz * Region.SIZE + tcz * 64 + tz * 16;
                        for (int bx = 0; bx < 16; bx++) {
                            for (int bz = 0; bz < 16; bz++) {
                                if (bx + bz > 0) parameters = in.readInt();
                                sink.column(x0 + bx, z0 + bz, column(in, parameters, minor, major, states, biomes));
                            }
                        }
                        if (minor >= 4) in.readByte();
                        if (minor >= 6) {
                            in.readInt();
                            if (minor >= 7) in.readByte();
                        }
                    }
                }
            }
        }
    }

    private static Column column(DataInputStream in, int p, int minor, int major, List<String> states, List<String> biomes) throws IOException {
        String block = (p & 1) == 0 ? "minecraft:grass_block[snowy=false]" : state(in, (p & 0x200000) != 0, states);
        int height;
        if ((p & 64) != 0) height = in.readUnsignedByte();
        else {
            int high = (p >> (minor >= 4 ? 25 : 24)) & 15;
            height = (((p >> 12) & 255) | (high << 8)) << 20 >> 20;
        }
        int top = height;
        if (minor >= 4 && (p & 0x1000000) != 0) top = in.readUnsignedByte();
        // Only one byte is saved; heights below 0 or above 255 continue from the block below.
        if (top != height) {
            top = (height & ~255) | top;
            if (top < height) top += 256;
        }
        List<String> overlays = List.of();
        if ((p & 2) != 0) {
            int count = in.readUnsignedByte();
            overlays = new ArrayList<>(count);
            for (int i = 0; i < count; i++) overlays.add(overlay(in, minor, major, states));
        }
        int colorType = minor < 5 ? (p >> 2) & 3 : 0;
        if (colorType == 3) in.readInt();
        String biome = "minecraft:plains";
        if ((colorType != 0 && colorType != 3) || (p & 0x100000) != 0) {
            if ((p & 0x400000) != 0) {
                String name = (p & 0x800000) != 0 ? "#" + in.readInt() : in.readUTF();
                biome = name.indexOf(':') < 0 ? "minecraft:" + name : name;
                biomes.add(biome);
            } else {
                biome = entry(biomes, in.readInt());
            }
        }
        if (minor == 2 && (p & 16) != 0) in.readByte();
        return new Column(block, height, top, overlays, biome);
    }

    private static String overlay(DataInputStream in, int minor, int major, List<String> states) throws IOException {
        int o = in.readInt();
        String block = (o & 1) == 0 ? "minecraft:water[level=0]" : state(in, (o & 1024) != 0, states);
        if (minor < 1 && (o & 2) != 0) in.readInt();
        int light = (o >> 8) & 3;
        if (light == 2 || (o & 4) != 0) in.readInt();
        if (minor < 8 && (o & 8) != 0) in.readInt();
        return block;
    }

    private static String state(DataInputStream in, boolean fresh, List<String> states) throws IOException {
        if (!fresh) return entry(states, in.readInt());
        String state = stateName(in);
        states.add(state);
        return state;
    }

    private static String entry(List<String> list, int i) throws IOException {
        if (i < 0 || i >= list.size()) throw new IOException("Broken Xaero file");
        return list.get(i);
    }

    /** A block state in the game's binary format, as {@code name[property=value,…]} with sorted properties. */
    private static String stateName(DataInput in) throws IOException {
        byte type = in.readByte();
        if (type != 10) throw new IOException("Broken block state");
        in.readUTF();
        Map<?, ?> root = (Map<?, ?>) tag(in, 10, 0);
        Object name = root.get("Name") != null ? root.get("Name") : root.get("id");
        Object properties = root.get("Properties") != null ? root.get("Properties") : root.get("properties");
        String text = String.valueOf(name);
        if (properties instanceof Map<?, ?> map && !map.isEmpty()) {
            TreeMap<String, String> sorted = new TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k), String.valueOf(v)));
            StringBuilder b = new StringBuilder(text).append('[');
            sorted.forEach((k, v) -> b.append(k).append('=').append(v).append(','));
            b.setCharAt(b.length() - 1, ']');
            text = b.toString();
        }
        return text;
    }

    private static Object tag(DataInput in, int type, int depth) throws IOException {
        if (depth > 16) throw new IOException("Broken block state");
        switch (type) {
            case 1: return in.readByte();
            case 2: return in.readShort();
            case 3: return in.readInt();
            case 4: return in.readLong();
            case 5: return in.readFloat();
            case 6: return in.readDouble();
            case 7: in.skipBytes(in.readInt()); return "";
            case 8: return in.readUTF();
            case 9: {
                int inner = in.readByte(), n = in.readInt();
                for (int i = 0; i < n; i++) tag(in, inner, depth + 1);
                return "";
            }
            case 10: {
                Map<String, Object> map = new LinkedHashMap<>();
                for (int t = in.readByte(); t != 0; t = in.readByte()) {
                    String key = in.readUTF();
                    map.put(key, tag(in, t, depth + 1));
                }
                return map;
            }
            case 11: in.skipBytes(4 * in.readInt()); return "";
            case 12: in.skipBytes(8 * in.readInt()); return "";
            default: throw new EOFException("Broken block state");
        }
    }
}
