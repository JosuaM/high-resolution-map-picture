package io.github.josuam.milosmap;

import java.util.function.IntPredicate;
import io.github.josuam.milosmap.share.core.Caves;
import io.github.josuam.milosmap.core.Names;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.josuam.milosmap.core.Tracks;
import io.github.josuam.milosmap.core.MapStore;
import io.github.josuam.milosmap.core.Region;
import io.github.josuam.milosmap.core.SharedFormat;
import io.github.josuam.milosmap.core.Textures;
import io.github.josuam.milosmap.share.Members;
import io.github.josuam.milosmap.share.ShareClient;
import io.github.josuam.milosmap.share.ShareConfig;
import io.github.josuam.milosmap.share.core.Line;
import io.github.josuam.milosmap.share.core.NetStats;
import io.github.josuam.milosmap.share.core.Web;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

/**
 * The shared map of the server in the game: the same data the website of the map shows. It is fetched only while the map is
 * open (the base tiles and the built-in tiles like pages of a website, and one open line for what changes meanwhile), kept on
 * disk, and written into the map folder as layers of their own, which lie on top of what you recorded yourself.
 */
public final class SharedMap {
    /**
     * Requests one player sends to the map server per day, at most. It runs on a free plan with a daily limit for everyone
     * together, so it is better to show what is already there than to use it up. The files of the website (base map, pictures
     * of the blocks) do not count: they are ordinary web files.
     */
    static final int DAILY_REQUESTS = 1500;
    /** With more map tiles than this in view, nothing new is fetched: only what is there is shown. */
    static final int MOST_TILES_IN_VIEW = 192;
    /** Weiter draußen zeigt die Karte die Übersichtsbilder der Webseite: so viele Kartenstücke davon höchstens. */
    static final int MOST_OVERVIEWS_IN_VIEW = 700;
    /** Files fetched at the same time, like a browser does. */
    private static final int MOST_AT_ONCE = 16;
    /** Bleibt eine Leitung mitten in einer Datei stehen, wird ihr Platz nach so vielen Sekunden wieder frei. */
    private static final int MOST_SECONDS = 60;
    /** So lange baut ein Schritt höchstens weitere Kacheln. */
    private static final long STEP_NANOS = 200_000_000L;
    /** How many map tiles were filled so far: the map screen looks for new ones when this grows. */
    private static volatile int builds;
    private static final long INDEX_MS = 10 * 60_000, IDLE_MS = 10_000, PING_MS = 50_000, FAILED_MS = 30_000;
    private static final int LAUB = 0x59AE30;

    /** A player of the map, where they are and whether their client reports them as afk. */
    public record Player(String name, String dimension, double x, double z, boolean afk) {}

    private static final Tracks TRACKS = new Tracks();
    /** Der Kartenserver hat ein „alter“ mitgeschickt: Er ist neu genug, um Positionen mit Nachkommastellen zu nehmen. */
    private static volatile boolean exactPlaces;

    /** Ob die eigene Position mit Nachkommastellen gemeldet werden darf; ältere Kartenserver trennen dafür die Leitung. */
    public static boolean exactPlaces() { return exactPlaces; }

    /** Wo dieser Spieler jetzt zu zeichnen ist: zwischen den Meldungen gerechnet. */
    static Tracks.Point position(Player player) {
        Tracks.Point point = TRACKS.at(player.name(), System.currentTimeMillis());
        return point != null ? point : new Tracks.Point(player.x(), player.z());
    }

    private record View(String layer, int fromX, int toX, int fromZ, int toZ, long at) {}

    private static volatile Session session;
    private static ScheduledExecutorService worker;
    /** What could not be fetched or is missing, for the map screen; {@code null} if all is well. */
    private static volatile String problem;

    private SharedMap() {}

    // ----- The heights of the cave map -------------------------------------------------------------------------------------

    /** Not a dimension of the map server: the cave map, put together from its bands. */
    private static final String CAVES = "overworld_h";
    /** A floor this far above the feet still counts: steps and slopes around you. */
    static final int ABOVE_FEET = 3;
    /** The picked height (map screen) and the one around you (minimap). */
    private static volatile int caveY = 40, nearCaveY = 40;

    public static int caveY() {
        return caveY;
    }

    public static void caveY(int y) {
        caveY = Math.max(Caves.LOWEST, Math.min(Caves.HIGHEST, y));
    }

    /** The minimap is not rebuilt for every single step up or down. */
    static void nearCaveY(int y) {
        if (Math.abs(y - nearCaveY) >= 3) nearCaveY = y;
    }

    // ----- What the game asks ----------------------------------------------------------------------------------------------

    /** The server dimension that belongs on top of a layer, or {@code null} (a height under the nether ceiling has none). */
    private static String dimensionFor(String layer) {
        if (layer.equals("minecraft_overworld")) return "overworld";
        if (io.github.josuam.milosmap.core.Names.isCave(layer)) return CAVES;
        if (layer.equals("minecraft_the_nether_roof")) return "nether";
        if (layer.equals("minecraft_the_end")) return "end";
        return null;
    }

    /** The dimension name of a layer of the shown map, with the world prefix during a session; plain as a fallback without one. */
    static String serverDimension(String layer) {
        Session s = session;
        // Ohne Verbindung gibt es auch keine Spielerliste. Die einfache Dimension trotzdem zu kennen,
        // hält die Anzeigelogik einfach und erlaubt dem Spieltest eine eingespeiste Liste.
        return s == null ? dimensionFor(layer) : s.serverDim(layer);
    }

    /** Die Dimension, in der die Spieler stehen, deren Orte zu dieser Ebene gehören: auch unter der Netherdecke. */
    static String positionDimension(String layer) {
        String dimension = io.github.josuam.milosmap.core.Names.dimensionOf(layer);
        return serverDimension(dimension.equals("minecraft_the_nether") ? "minecraft_the_nether_roof" : dimension);
    }

    /** The layer the map screen draws and exports: with the shared map on top, if there is one for this world. */
    static String shown(String layer) {
        return session != null && dimensionFor(layer) != null ? layer + MapStore.SHARED : layer;
    }

    static boolean active() {
        return session != null;
    }

    static int builds() {
        return builds;
    }

    /**
     * The overview image of the website for a map tile of 512 blocks of the shared map ({@code layer} may end in
     * {@link MapStore#SHARED}), or {@code null} while it is not there yet. For the map screen; may be called from any thread.
     */
    static Path overview(String layer, int rx, int rz) {
        Session s = session;
        if (s == null) return overviewForTest;
        String own = layer.endsWith(MapStore.SHARED) ? layer.substring(0, layer.length() - MapStore.SHARED.length()) : layer;
        String dimension = s.serverDim(own);
        return dimension == null ? null : s.overviews.get(dimension + "/" + rx + "_" + rz);
    }

    /** Nur für den Spieltest: ein Übersichtsbild ohne Verbindung zum Kartenserver. */
    private static volatile Path overviewForTest;

    public static List<Player> players() {
        Session s = session;
        if (s != null) return s.players;
        List<Player> test = playersForTest;
        return test == null ? List.of() : test;
    }

    private static volatile List<Player> playersForTest;

    /** Nur für den Spieltest: eine fremde Leitung kann so nicht verändert werden. */
    public static void playersForTest(List<Player> players) {
        if ("true".equals(System.getProperty("milosmap.test"))) playersForTest = List.copyOf(players);
    }

    /** A translation key, or {@code null}. */
    static String problem() {
        return session == null ? null : problem;
    }

    public static boolean live() {
        Session s = session;
        return s != null && s.greeted;
    }

    /**
     * Called by the map screen while it is open: what it shows, in tiles of 512 blocks. Only this is fetched.
     */
    static void look(String layer, int fromX, int toX, int fromZ, int toZ) {
        Session s = session;
        if (s != null) s.view = new View(layer, fromX, toX, fromZ, toZ, System.currentTimeMillis());
    }

    /**
     * Once per tick on the game thread. {@code line}: the line of the map, {@code null} if the shared map does not belong
     * here (no line, another server, the map switched off); {@code about}: what the server said about itself.
     */
    static void tick(MapStore store, Line line, String about) {
        String[] sources = line == null || store == null ? null : sources(about);
        Session s = session;
        if (sources == null) {
            if (s != null) { session = null; showTag(""); submit(s::end); }
            return;
        }
        if (s == null || s.store != store || !s.map.equals(line) || !s.basis.equals(sources[0]) || !s.blockList.equals(sources[1]) || !s.prefix.equals(sources[2])) {
            if (s != null) submit(s::end);
            problem = null;
            session = new Session(store, line, sources[0], sources[1], sources[2]);
            showTag(tag(line, sources[2]));
            worker();
        }
    }

    /** Eine andere Karte oder Welt liegt in anderen Ordnern: Die Bilder der vorigen dürfen nicht stehen bleiben. */
    private static void showTag(String tag) {
        if (tag.equals(MapStore.sharedTag)) return;
        MapStore.sharedTag = tag;
        MapTextures.discardAll();
    }

    /**
     * What stands before the layer names of the shared map in the map folder: nothing for the map of the own line in its
     * main world (the names it always had), otherwise map and world prefix, so two maps or two worlds never share a tile.
     */
    private static String tag(Line line, String prefix) {
        Line own = Line.parse(ShareConfig.line);
        boolean standard = own != null && own.map().equals(line.map()) && prefix.isEmpty();
        return standard ? "" : MapStore.folderName(line.map()) + "_" + MapStore.folderName(prefix) + "_";
    }

    /** The base map of the website and the world prefix of the map shown here: {@code {basis, blocks, prefix}} or {@code null}. */
    public static String[] webSources() {
        return sources(ShareClient.mapAbout());
    }

    /** Where the website of the map keeps its data, from the answer of the map server; only encrypted addresses. */
    private static String[] sources(String about) {
        if (about == null || about.isEmpty()) return null;
        // Gefragt wird je Spieltick und Bild, geantwortet hat der Kartenserver aber nur alle paar Minuten.
        SourcesOf of = new SourcesOf(about, ShareClient.currentWorld(), ShareClient.currentServer());
        if (!of.equals(sourcesOf)) {
            sourcesHere = readSources(about);
            sourcesOf = of;
        }
        return sourcesHere;
    }

    private record SourcesOf(String about, String world, String server) {}

    private static SourcesOf sourcesOf;
    private static String[] sourcesHere;

    private static String[] readSources(String about) {
        try {
            JsonObject root = JsonParser.parseString(about).getAsJsonObject();
            JsonObject o = root.getAsJsonObject("ansehen");
            String basis = o.get("basis").getAsString(), blocks = o.get("bloecke").getAsString();
            return safe(basis) && safe(blocks) && blocks.endsWith(".json")
                    ? new String[] {basis.replaceAll("/+$", ""), blocks, prefixOf(root)} : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * The prefix of the world the shared map is for, as the map server names it ({@code ""} for the main map, also while the
     * server does not say it yet): the world you are in if it is named, else the main world of the map, else the first that
     * is behind your server address.
     */
    private static String prefixOf(JsonObject root) {
        JsonElement welten = root.get("welten");
        if (welten == null || !welten.isJsonArray()) return "";
        String id = ShareClient.currentWorld(), address = ShareClient.currentServer();
        JsonObject chosen = null, plain = null, first = null;
        for (JsonElement e : welten.getAsJsonArray()) {
            if (!e.isJsonObject()) continue;
            JsonObject w = e.getAsJsonObject();
            if (!onAddress(w, address)) continue;
            if (first == null) first = w;
            String kennung = text(w, "kennung");
            if (id != null && !id.isEmpty() && id.equals(kennung)) { chosen = w; break; }
            if (plain == null && text(w, "praefix").isEmpty()) plain = w;
        }
        JsonObject w = chosen != null ? chosen : plain != null ? plain : first;
        return w == null ? "" : text(w, "praefix");
    }

    /** Whether a world of the answer may be behind this server address (same rule as the map server). */
    private static boolean onAddress(JsonObject w, String address) {
        JsonElement list = w.get("adressen");
        if (address == null || list == null || !list.isJsonArray() || list.getAsJsonArray().isEmpty()) return true;
        String here = bare(address);
        for (JsonElement e : list.getAsJsonArray()) {
            String allowed = bare(e.getAsString());
            if (here.equals(allowed) || here.endsWith("." + allowed)) return true;
        }
        return false;
    }

    private static String bare(String address) {
        return address.trim().toLowerCase(java.util.Locale.ROOT).replaceFirst(":\\d{1,5}$", "").replaceFirst("\\.+$", "");
    }

    private static String text(JsonObject object, String field) {
        JsonElement value = object.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static boolean safe(String address) {
        URI uri = URI.create(address);
        return "https".equals(uri.getScheme()) || "http".equals(uri.getScheme()) && ("127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost()));
    }

    // ----- The worker ------------------------------------------------------------------------------------------------------

    private static synchronized ScheduledExecutorService worker() {
        if (worker == null) {
            worker = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "milosmap-shared");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY + 1);
                return t;
            });
            worker.scheduleWithFixedDelay(() -> {
                Session s = session;
                if (s != null) s.safely(s::step);
            }, 100, 50, TimeUnit.MILLISECONDS);
        }
        return worker;
    }

    private static void submit(Runnable task) {
        worker().execute(task);
    }

    /** Everything about one map in one world. Fields that are not volatile belong to the worker thread. */
    private static final class Session {
        private final MapStore store;
        private final Line map;
        private final String basis, blockList;
        /** The world prefix of the map server ({@code ""} for the main map): its dimensions are {@code <prefix>_overworld} and so on. */
        private final String prefix;
        private final Path cache;
        volatile View view;
        volatile List<Player> players = List.of();
        volatile boolean greeted;

        private HttpClient http;
        private JsonObject index;
        private long indexAt, triedAt;
        private BufferedImage baseAtlas, blockAtlas;
        private JsonObject blocks;
        private final Map<String, Integer> blockPlaces = new HashMap<>();
        private final Map<Integer, SharedFormat.Named> named = new HashMap<>();
        /** Number of the atlas of the website → id of the palette of this map folder. */
        private final Map<Integer, Short> ids = new HashMap<>();
        /** Before the block numbers of the website in the palette names: nothing for the map of the own line, else its label. */
        private final String webPrefix;
        private final Map<Integer, Boolean> gray = new HashMap<>();
        /** Files on their way, by the place they will be kept at; and those that just could not be had. */
        private final Map<Path, CompletableFuture<HttpResponse<byte[]>>> fetching = new LinkedHashMap<>();
        private final Map<Path, Long> failed = new HashMap<>();
        private final Properties done = new Properties();
        private boolean doneChanged;

        // The open line and what it said
        private WebSocket socket;
        private long connectAt, pingedAt, pause = 2000;
        private boolean connecting;
        /**
         * What the map server holds: the layer everybody sees and, on the members' channel, the one for members only. They are
         * complementary; where they overlap, the public one wins.
         */
        private final Layer open = new Layer(), hidden = new Layer();
        /** The members' channel the open line was made for, {@code null}: the public line. */
        private Members.Access member;
        /** Overview images of the website (one per map tile of 512 blocks): "dimension/rx_rz" → file on disk. */
        private final Map<String, Path> overviews = new java.util.concurrent.ConcurrentHashMap<>();
        private final Map<String, String> overviewSeen = new HashMap<>();
        private final Map<Path, String> overviewFetching = new HashMap<>();

        Session(MapStore store, Line map, String basis, String blockList, String prefix) {
            this.store = store;
            this.map = map;
            this.basis = basis;
            this.blockList = blockList;
            this.prefix = prefix;
            Line own = Line.parse(ShareConfig.line);
            this.webPrefix = own != null && own.map().equals(map.map()) ? "" : MapStore.folderName(map.label()) + "/";
            this.cache = MilosMapClient.dataRoot().resolve("shared-cache").resolve(MapStore.folderName(map.label()));
            try (InputStream in = Files.newInputStream(store.root().resolve("shared.txt"))) {
                done.load(in);
            } catch (IOException | IllegalArgumentException e) {
                // Nothing fetched for this world yet.
            }
        }

        /** What was said about one layer of the map. */
        private static final class Layer {
            /** The map server numbers its map with an unsigned 32-bit number: it does not fit into an int. */
            long epoch;
            int removed, number;
            boolean greeted;
            /** dimension → "x_z" → version of the built-in tile. */
            final Map<String, Map<String, Integer>> built = new HashMap<>();
            final LinkedHashMap<Integer, SharedFormat.Part> parts = new LinkedHashMap<>();

            int version(String dimension, int tx, int tz) {
                return built.getOrDefault(dimension, Map.of()).getOrDefault(tx + "_" + tz, 0);
            }

            /** A greeting or a note about what is built in now. */
            void apply(JsonObject m) {
                long e = m.get("e").getAsLong();
                int r = m.has("r") ? m.get("r").getAsInt() : 0;
                if (e != epoch || r != removed) {
                    // Something was taken back by the owner of the map: what was passed on before is gone.
                    epoch = e;
                    removed = r;
                    number = 0;
                    parts.clear();
                    built.clear();
                }
                if (m.has("k")) {
                    for (Map.Entry<String, JsonElement> dim : m.getAsJsonObject("k").entrySet()) {
                        Map<String, Integer> tiles = built.computeIfAbsent(dim.getKey(), x -> new HashMap<>());
                        for (Map.Entry<String, JsonElement> t : dim.getValue().getAsJsonObject().entrySet()) tiles.put(t.getKey(), t.getValue().getAsInt());
                    }
                }
                int inside = m.has("b") ? m.get("b").getAsInt() : 0;
                parts.keySet().removeIf(nr -> nr <= inside);
                number = Math.max(number, inside);
                greeted = true;
            }

            /** "epoch.number.removed", to be told only what came since. */
            String state() {
                return epoch + "." + number + "." + removed;
            }
        }

        /** The dimension name the map server uses for a layer: with the world prefix, if the world has one. */
        String serverDim(String layer) {
            String base = dimensionFor(layer);
            return base == null ? null : prefix.isEmpty() ? base : prefix + "_" + base;
        }

        /** Whether a server dimension is a nether (the ceiling is all that is wanted there). */
        private static boolean isNether(String dimension) {
            return dimension.equals("nether") || dimension.endsWith("_nether");
        }

        void safely(Task task) {
            try {
                task.run();
            } catch (IOException e) {
                problem = "milos_map.shared.unreachable";
                MilosMapClient.LOG.warn("Shared map: {}", e.toString());
                triedAt = System.currentTimeMillis();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (java.io.UncheckedIOException e) {
                MilosMapClient.LOG.warn("Shared map: could not read a tile: {}", e.getMessage()); // gleich noch einmal
                triedAt = System.currentTimeMillis();
            } catch (RuntimeException e) {
                MilosMapClient.LOG.error("Shared map stopped", e);
                problem = "milos_map.shared.unreachable";
                triedAt = System.currentTimeMillis();
            }
        }

        /** One small step: connect, or fetch and build one tile. */
        void step() throws IOException, InterruptedException {
            if (session != this) return;
            long now = System.currentTimeMillis();
            View v = view;
            if (v == null || now - v.at > IDLE_MS) {
                if (socket != null) disconnect();
                save();
                return;
            }
            if (now - triedAt < FAILED_MS) return;
            if (!ready(now)) return;
            Members.Access access = Members.access();
            if (access != null && !access.map().equals(map.map())) access = null; // another map than the one shared to is shown
            if (socket != null && (access != null) != (member != null)) disconnect();
            else if (socket != null && access != null && !access.token().equals(member.token())) {
                // A fresh key before the old one runs out.
                member = access;
                socket.sendText(signIn(access), true);
            }
            if (socket == null && !connecting && now >= connectAt) connect(access);
            collect();
            if (socket != null && now - pingedAt > PING_MS) {
                pingedAt = now;
                socket.sendText("ping", true);
            }
            String dimension = serverDim(v.layer);
            if (dimension == null) return;
            // Weit herausgezoomt (ein ganzes Gebiet) sind es mehr Kacheln, als gebaut werden sollen: dann werden die nächsten
            // gebaut und der Rest zeigt das Übersichtsbild der Webseite. Früher wurde dann gar nichts geholt.
            double cx = (v.fromX + v.toX) / 2.0, cz = (v.fromZ + v.toZ) / 2.0;
            List<int[]> wanted = new ArrayList<>();
            int reach = 32;
            for (int rz = (int) Math.max(v.fromZ, cz - reach); rz <= Math.min(v.toZ, cz + reach); rz++) {
                for (int rx = (int) Math.max(v.fromX, cx - reach); rx <= Math.min(v.toX, cx + reach); rx++) wanted.add(new int[] {rx, rz});
            }
            wanted.sort(Comparator.comparingDouble(r -> Math.hypot(r[0] - cx, r[1] - cz)));
            if (wanted.size() > MOST_OVERVIEWS_IN_VIEW) wanted = wanted.subList(0, MOST_OVERVIEWS_IN_VIEW);
            for (int[] r : wanted) ensureOverview(dimension, r[0], r[1]);
            // Mehrere je Schritt, aber nur kurz: was inzwischen ankommt, wartet nicht lange.
            boolean built = false;
            long begin = System.nanoTime();
            for (int[] r : wanted.subList(0, Math.min(wanted.size(), MOST_TILES_IN_VIEW))) {
                if (!build(v.layer, dimension, r[0], r[1])) continue;
                built = true;
                if (session != this || System.nanoTime() - begin > STEP_NANOS) return;
            }
            if (!built) {
                save();
                ahead(dimension, wanted);
            }
        }

        /**
         * Vorab von der Webseite, sobald das Sichtbare da ist: die eingebauten Kacheln im Blick und die Übersichtsbilder der
         * Gebiete dieser Welt. Das zählt nicht zu den Anfragen an den Kartenserver und liegt danach auf der Platte.
         */
        private void ahead(String dimension, List<int[]> wanted) throws IOException {
            for (int[] r : wanted) {
                for (int i = 0; i < 4; i++) {
                    if (fetching.size() >= MOST_AT_ONCE) return;
                    int tx = r[0] * 2 + (i & 1), tz = r[1] * 2 + (i >> 1);
                    String base = baseVersion(dimension, tx, tz);
                    if (!base.isEmpty()) present("base/" + dimension + "/" + tx + "_" + tz, base, basis + "/" + dimension + "/" + tx + "_" + tz + ".bin?v=" + base, false, null);
                }
            }
            io.github.josuam.milosmap.share.core.Worlds.World world = ShareClient.currentMapWorld();
            if (world == null) return;
            for (var area : world.areas()) {
                if (!dimension.endsWith(area.dimension())) continue;
                int fromX = Math.floorDiv(Math.min(area.x1(), area.x2()), Region.SIZE), toX = Math.floorDiv(Math.max(area.x1(), area.x2()), Region.SIZE);
                int fromZ = Math.floorDiv(Math.min(area.z1(), area.z2()), Region.SIZE), toZ = Math.floorDiv(Math.max(area.z1(), area.z2()), Region.SIZE);
                if ((long) (toX - fromX + 1) * (toZ - fromZ + 1) > MOST_OVERVIEWS_IN_VIEW) continue;
                for (int rz = fromZ; rz <= toZ; rz++) {
                    for (int rx = fromX; rx <= toX; rx++) {
                        if (fetching.size() >= MOST_AT_ONCE) return;
                        ensureOverview(dimension, rx, rz);
                    }
                }
            }
        }

        /** Fetches what every tile needs: the list of base tiles and the two atlases. */
        private boolean ready(long now) throws IOException, InterruptedException {
            if (index == null || now - indexAt > INDEX_MS) {
                byte[] text = get(basis + "/index.js", 8 << 20);
                if (text == null) {
                    if (index == null) return later(now);
                    indexAt = now - INDEX_MS + FAILED_MS; // the old list stays; asked again in a moment
                } else {
                    String s = new String(text, StandardCharsets.UTF_8);
                    index = JsonParser.parseString(s.substring(s.indexOf('{'), s.lastIndexOf('}') + 1)).getAsJsonObject();
                    indexAt = now;
                    baseAtlas = null;
                }
            }
            if (baseAtlas == null) {
                baseAtlas = image(basis + "/atlas.png?v=" + index.get("atlas").getAsString(), "atlas-" + index.get("atlas").getAsString() + ".png");
            }
            if (blocks == null) {
                byte[] text = get(blockList, 4 << 20);
                if (text == null) return later(now);
                JsonObject list = JsonParser.parseString(new String(text, StandardCharsets.UTF_8)).getAsJsonObject();
                String folder = blockList.substring(0, blockList.lastIndexOf('/') + 1);
                blockAtlas = image(folder + "atlas.png?v=" + list.get("v").getAsString(), "blocks-" + list.get("v").getAsString() + ".png");
                if (blockAtlas == null) return later(now);
                JsonArray names = list.getAsJsonArray("bloecke");
                for (int i = 0; i < names.size(); i++) blockPlaces.put(names.get(i).getAsJsonArray().get(0).getAsString(), i);
                blocks = list;
            }
            return baseAtlas != null || later(now);
        }

        /** Something every tile needs could not be had: ask again only after a pause, not on the next step. Always {@code false}. */
        private boolean later(long now) {
            triedAt = now;
            return false;
        }

        private BufferedImage image(String address, String name) throws IOException, InterruptedException {
            Path file = cache.resolve(name);
            byte[] data = Files.isRegularFile(file) ? Files.readAllBytes(file) : get(address, 16 << 20);
            if (data == null) return null;
            BufferedImage image;
            try {
                image = ImageIO.read(new ByteArrayInputStream(data));
            } catch (IOException e) {
                image = null; // cut off: the same as no picture
            }
            if (image == null) Files.deleteIfExists(file); // a damaged copy would be read again for ever
            else if (!Files.isRegularFile(file)) write(file, data);
            return image;
        }

        // ----- One map tile of 512 × 512 blocks ----------------------------------------------------------------------------

        private String baseVersion(String dimension, int tx, int tz) {
            JsonObject dims = index.getAsJsonObject("dims");
            if (!dims.has(dimension)) return "";
            JsonElement v = dims.getAsJsonObject(dimension).getAsJsonObject("t").get(tx + "_" + tz);
            return v == null ? "" : v.getAsString().replaceAll("[^A-Za-z0-9]", "");
        }

        /** The version of the overview image of a map tile of 512 blocks, or {@code null} if there is none. Worker thread. */
        private String overviewHash(String dimension, int rx, int rz) {
            try {
                JsonObject dims = index.getAsJsonObject("dims");
                if (!dims.has(dimension)) return null;
                JsonElement v = dims.getAsJsonObject(dimension).getAsJsonObject("u").get(rx + "_" + rz);
                return v == null ? "" : v.getAsString().replaceAll("[^A-Za-z0-9]", "");
            } catch (RuntimeException e) {
                return null;
            }
        }

        /**
         * Makes sure the overview image of a map tile is on disk and known to {@link #overviews}; asks for it once if not.
         * Like the other files of the website it does not count towards the daily limit.
         */
        private void ensureOverview(String dimension, int rx, int rz) throws IOException {
            String hash = overviewHash(dimension, rx, rz);
            String key = dimension + "/" + rx + "_" + rz;
            if (hash == null || hash.isEmpty()) {
                overviews.remove(key);
                return;
            }
            if (!hash.equals(overviewSeen.get(key))) {
                overviewSeen.put(key, hash);
                overviews.remove(key); // a new version: the old picture is dropped until the new one is here
            } else if (overviews.containsKey(key)) {
                return;
            }
            long now = System.currentTimeMillis();
            Path file = cache.resolve("overview/" + dimension + "/" + rx + "_" + rz + "." + hash + ".bin");
            if (Files.isRegularFile(file)) {
                overviews.put(key, file);
                return;
            }
            if (fetching.containsKey(file) || fetching.size() >= MOST_AT_ONCE) return;
            Long wait = failed.get(file);
            if (wait != null && now < wait) return;
            HttpRequest request = HttpRequest.newBuilder(URI.create(basis + "/" + dimension + "/u/" + rx + "_" + rz + ".webp?v=" + hash))
                    .timeout(Duration.ofSeconds(20)).build();
            fetching.put(file, client().sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()).orTimeout(MOST_SECONDS, TimeUnit.SECONDS));
            overviewFetching.put(file, key);
        }

        /** Builds one tile if something about it changed. Returns whether it did any work. */
        private boolean build(String layer, String dimension, int rx, int rz) throws IOException, InterruptedException {
            if (dimension.endsWith(CAVES)) return buildCave(layer, dimension, rx, rz);
            boolean heard = greeted && open.greeted, members = heard && hidden.greeted;
            String shared = MapStore.sharedLayer(layer), key = shared + "." + rx + "." + rz;
            StringBuilder now = new StringBuilder().append(heard ? open.epoch + "." + open.removed : "?");
            boolean anything = false;
            for (int i = 0; i < 4; i++) {
                int tx = rx * 2 + (i & 1), tz = rz * 2 + (i >> 1);
                String base = baseVersion(dimension, tx, tz);
                int version = heard ? open.version(dimension, tx, tz) : 0;
                anything |= !base.isEmpty() || version > 0;
                now.append(',').append(base).append('+').append(version);
            }
            if (members) {
                // What only members see comes after a "|".
                now.append('|').append(hidden.epoch).append('.').append(hidden.removed);
                for (int i = 0; i < 4; i++) {
                    int version = hidden.version(dimension, rx * 2 + (i & 1), rz * 2 + (i >> 1));
                    anything |= version > 0;
                    now.append(',').append(version);
                }
            }
            String before = done.getProperty(key);
            // On the public line, a tile that has the members' part too stays as it is while the public part has not changed.
            if (now.toString().equals(before) || !members && before != null && before.startsWith(now + "|")) return false;
            boolean exists = store.tileFileExists(shared, rx, rz) || store.cachedVersion(shared, rx, rz) >= 0;
            // Without the line it is not known what was built in: what is there stays as it is. A tile that is not there yet
            // shows the base map right away, like the website, and gets the rest once the line has answered.
            if (!heard && exists) return false;
            if (!anything && !exists && changesIn(dimension, rx, rz) == 0) {
                // Nothing there at all: not looked at again until the server says otherwise.
                done.setProperty(key, now.toString());
                return false;
            }
            // All files of the tile are asked for at once; it is built when the last one has arrived.
            Path[] baseAt = new Path[4], builtAt = new Path[4], hiddenAt = new Path[4];
            boolean complete = true;
            for (int i = 0; i < 4; i++) {
                int tx = rx * 2 + (i & 1), tz = rz * 2 + (i >> 1);
                String base = baseVersion(dimension, tx, tz);
                int version = heard ? open.version(dimension, tx, tz) : 0;
                int secret = members ? hidden.version(dimension, tx, tz) : 0;
                if (secret > 0) {
                    hiddenAt[i] = kept("hidden/" + dimension + "/" + tx + "_" + tz, hidden.epoch + "-" + secret);
                    complete &= present("hidden/" + dimension + "/" + tx + "_" + tz, hidden.epoch + "-" + secret,
                            map.worlds().resolve("geschuetzt/kachel/" + dimension + "/" + tx + "_" + tz + "/" + hidden.epoch + "-" + secret).toString(), true, member.token());
                }
                if (!base.isEmpty()) {
                    baseAt[i] = kept("base/" + dimension + "/" + tx + "_" + tz, base);
                    complete &= present("base/" + dimension + "/" + tx + "_" + tz, base, basis + "/" + dimension + "/" + tx + "_" + tz + ".bin?v=" + base, false, null);
                }
                if (version > 0) {
                    builtAt[i] = kept("built/" + dimension + "/" + tx + "_" + tz, open.epoch + "-" + version);
                    complete &= present("built/" + dimension + "/" + tx + "_" + tz, open.epoch + "-" + version,
                            map.worlds().resolve("kachel/" + dimension + "/" + tx + "_" + tz + "/" + open.epoch + "-" + version).toString(), true,
                            // Eine Karte nur für Angemeldete gibt ohne Ausweis nichts her. Er geht nur an den eigenen
                            // Kartenserver (map.worlds(), ohne Weiterleitungen), eine offene Karte liest ihn nicht.
                            member == null ? null : member.token());
                }
            }
            if (!complete) return false;
            // Erst jetzt lesen: vorher las jeder Schritt alle schon vorhandenen Dateien erneut, nur um auf die letzte zu warten.
            byte[][] baseFiles = new byte[4][], builtFiles = new byte[4][], hiddenFiles = new byte[4][];
            for (int i = 0; i < 4; i++) {
                if (baseAt[i] != null) baseFiles[i] = Files.readAllBytes(baseAt[i]);
                if (builtAt[i] != null) builtFiles[i] = Files.readAllBytes(builtAt[i]);
                if (hiddenAt[i] != null) hiddenFiles[i] = Files.readAllBytes(hiddenAt[i]);
            }

            SharedFormat.Tile[] tiles = new SharedFormat.Tile[4];
            for (int i = 0; i < 4; i++) {
                SharedFormat.Tile under = null;
                if (baseFiles[i] != null) {
                    try {
                        under = SharedFormat.base(baseFiles[i]);
                    } catch (IOException e) {
                        under = null;
                    }
                    if (under == null) return damaged(baseAt[i]);
                }
                SharedFormat.Tile out = under == null ? SharedFormat.Tile.empty() : under.copy();
                byte[][] over = {hiddenFiles[i], builtFiles[i]}; // the public one last: it wins
                Path[] overAt = {hiddenAt[i], builtAt[i]};
                for (int o = 0; o < over.length; o++) {
                    if (over[o] == null) continue;
                    try {
                        for (SharedFormat.Named n : SharedFormat.built(under, out, over[o])) named.putIfAbsent(n.number(), n);
                    } catch (IOException e) {
                        return damaged(overAt[o]);
                    }
                }
                tiles[i] = out;
            }
            Region region = store.region(shared, rx, rz, true);
            short[] id = new short[3], height = new short[3];
            int[] colour = new int[3];
            boolean roof = isNether(dimension);
            for (int i = 0; i < 4; i++) {
                SharedFormat.Tile t = tiles[i];
                for (int z = 0; z < SharedFormat.SIDE; z++) {
                    for (int x = 0; x < SharedFormat.SIDE; x++) {
                        int from = z * SharedFormat.SIDE + x;
                        column(t.id(), t.height(), t.colour(), from, SharedFormat.CELLS, roof, id, height, colour);
                        region.set(Region.index((i & 1) * SharedFormat.SIDE + x, (i >> 1) * SharedFormat.SIDE + z), id, height, colour);
                    }
                }
            }
            for (Layer each : new Layer[] {hidden, open}) {
                for (SharedFormat.Part part : each.parts.values()) lay(part, dimension, rx, rz, region);
            }
            store.keep(shared, region);
            builds++;
            done.setProperty(key, now.toString());
            doneChanged = true;
            problem = null;
            return true;
        }

        /** The server dimensions of the bands of the cave map, the topmost first. */
        private List<String> bands() {
            List<String> all = new ArrayList<>(Caves.BANDS);
            for (int band = 0; band < Caves.BANDS; band++) all.add(prefix.isEmpty() ? Caves.dimension(band) : prefix + "_" + Caves.dimension(band));
            return all;
        }

        /** One tile of the cave map: only from the members' layer, every column seen from the chosen height. */
        private boolean buildCave(String layer, String dimension, int rx, int rz) throws IOException, InterruptedException {
            if (!greeted || !hidden.greeted) return false;
            int y = layer.equals(Names.CAVE_NEAR) ? nearCaveY : caveY;
            String shared = MapStore.sharedLayer(layer), key = shared + "." + rx + "." + rz;
            List<String> bands = bands();
            StringBuilder now = new StringBuilder("h").append(y).append('|').append(hidden.epoch).append('.').append(hidden.removed);
            boolean anything = false;
            for (String band : bands) {
                for (int i = 0; i < 4; i++) {
                    int version = hidden.version(band, rx * 2 + (i & 1), rz * 2 + (i >> 1));
                    anything |= version > 0;
                    now.append(',').append(version);
                }
                anything |= changesIn(band, rx, rz) > 0;
            }
            if (now.toString().equals(done.getProperty(key))) return false;
            boolean exists = store.tileFileExists(shared, rx, rz) || store.cachedVersion(shared, rx, rz) >= 0;
            if (!anything && !exists) {
                done.setProperty(key, now.toString());
                return false;
            }
            Path[][] at = new Path[Caves.BANDS][4];
            boolean complete = true;
            for (int b = 0; b < Caves.BANDS; b++) {
                for (int i = 0; i < 4; i++) {
                    int tx = rx * 2 + (i & 1), tz = rz * 2 + (i >> 1);
                    int version = hidden.version(bands.get(b), tx, tz);
                    if (version == 0) continue;
                    String name = "hidden/" + bands.get(b) + "/" + tx + "_" + tz, mark = hidden.epoch + "-" + version;
                    at[b][i] = kept(name, mark);
                    complete &= present(name, mark, map.worlds().resolve("geschuetzt/kachel/" + bands.get(b) + "/" + tx + "_" + tz + "/" + mark).toString(),
                            true, member.token());
                }
            }
            if (!complete) return false;
            SharedFormat.Tile[][] tiles = new SharedFormat.Tile[4][Caves.BANDS];
            for (int b = 0; b < Caves.BANDS; b++) {
                for (int i = 0; i < 4; i++) {
                    if (at[b][i] == null) continue;
                    tiles[i][b] = SharedFormat.Tile.empty();
                    try {
                        for (SharedFormat.Named n : SharedFormat.built(null, tiles[i][b], Files.readAllBytes(at[b][i]))) named.putIfAbsent(n.number(), n);
                    } catch (IOException e) {
                        return damaged(at[b][i]);
                    }
                }
            }
            for (SharedFormat.Part part : hidden.parts.values()) {
                for (SharedFormat.Changes c : part.changes()) {
                    int b = bands.indexOf(c.dimension()), k = c.x().length;
                    if (b < 0) continue;
                    for (int j = 0; j < k; j++) {
                        int x = c.x()[j], z = c.z()[j];
                        if (x >> 9 != rx || z >> 9 != rz) continue;
                        int i = (x >> 8 & 1) + 2 * (z >> 8 & 1), to = (z & 255) * SharedFormat.SIDE + (x & 255);
                        if (tiles[i][b] == null) tiles[i][b] = SharedFormat.Tile.empty();
                        for (int l = 0; l < 3; l++) {
                            tiles[i][b].id()[l * SharedFormat.CELLS + to] = c.id()[l * k + j];
                            tiles[i][b].height()[l * SharedFormat.CELLS + to] = c.height()[l * k + j];
                            tiles[i][b].colour()[l * SharedFormat.CELLS + to] = c.colour()[l * k + j];
                        }
                    }
                }
            }
            Region region = store.region(shared, rx, rz, true);
            short[] id = new short[3], height = new short[3], tall = new short[3];
            int[] colour = new int[3], tint = new int[3];
            char[] number = new char[3];
            IntPredicate opaque = n -> (flagsOf(n) & 1) != 0;
            for (int i = 0; i < 4; i++) {
                char[][] ids = new char[Caves.BANDS][];
                short[][] heights = new short[Caves.BANDS][];
                int[][] colours = new int[Caves.BANDS][];
                for (int b = 0; b < Caves.BANDS; b++) {
                    if (tiles[i][b] == null) continue;
                    ids[b] = tiles[i][b].id();
                    heights[b] = tiles[i][b].height();
                    colours[b] = tiles[i][b].colour();
                }
                for (int z = 0; z < SharedFormat.SIDE; z++) {
                    for (int x = 0; x < SharedFormat.SIDE; x++) {
                        Caves.compose(ids, heights, colours, SharedFormat.CELLS, z * SharedFormat.SIDE + x, y, opaque, number, tall, tint);
                        column(number, tall, tint, 0, 1, false, id, height, colour);
                        region.set(Region.index((i & 1) * SharedFormat.SIDE + x, (i >> 1) * SharedFormat.SIDE + z), id, height, colour);
                    }
                }
            }
            store.keep(shared, region);
            builds++;
            done.setProperty(key, now.toString());
            doneChanged = true;
            problem = null;
            return true;
        }

        private int changesIn(String dimension, int rx, int rz) {
            int n = 0;
            List<SharedFormat.Part> waiting = new ArrayList<>(open.parts.values());
            waiting.addAll(hidden.parts.values());
            for (SharedFormat.Part part : waiting) {
                for (SharedFormat.Changes c : part.changes()) {
                    if (!c.dimension().equals(dimension)) continue;
                    for (int j = 0; j < c.x().length; j++) if (c.x()[j] >> 9 == rx && c.z()[j] >> 9 == rz) n++;
                }
            }
            return n;
        }

        /** Writes the changed columns of a part into a tile. */
        private void lay(SharedFormat.Part part, String dimension, int rx, int rz, Region region) throws IOException {
            short[] id = new short[3], height = new short[3];
            int[] colour = new int[3];
            for (SharedFormat.Changes c : part.changes()) {
                if (!c.dimension().equals(dimension)) continue;
                int k = c.x().length;
                for (int j = 0; j < k; j++) {
                    if (c.x()[j] >> 9 != rx || c.z()[j] >> 9 != rz) continue;
                    column(c.id(), c.height(), c.colour(), j, k, isNether(dimension), id, height, colour);
                    region.set(Region.index(c.x()[j], c.z()[j]), id, height, colour);
                }
            }
        }

        /** One column from the website's numbers into the ids of the map folder. */
        private void column(char[] numbers, short[] heights, int[] colours, int at, int layerSize, boolean roof,
                            short[] id, short[] height, int[] colour) throws IOException {
            if (roof) {
                // The nether of the map is its ceiling; anything far below it is from another height and is left out.
                int surface = Short.MIN_VALUE;
                for (int l = 2; l >= 0; l--) if (numbers[l * layerSize + at] != 0) { surface = heights[l * layerSize + at]; break; }
                if (surface != Short.MIN_VALUE && surface < 120) {
                    for (int l = 0; l < 3; l++) { id[l] = 0; height[l] = 0; colour[l] = 0; }
                    return;
                }
            }
            for (int l = 0; l < 3; l++) {
                int number = numbers[l * layerSize + at];
                if (number == 0) { id[l] = 0; height[l] = 0; colour[l] = 0; continue; }
                id[l] = paletteId(number);
                height[l] = heights[l * layerSize + at];
                int tint = colours[l * layerSize + at] & 0xFFFFFF;
                // Leaves without a colour of their own have a gray picture and would look white.
                if (tint == 0xFFFFFF && gray.getOrDefault(number, false)) tint = LAUB;
                colour[l] = tint;
            }
        }

        /** The place of a block number in the block list of the website, {@code -1} if it is not in it. */
        private int listed(int number) {
            SharedFormat.Named own = named.get(number);
            Integer byName = own == null || own.name().isEmpty() ? null : blockPlaces.get(own.name());
            int place = -1;
            if (byName != null) place = byName;
            else if (own == null && number < SharedFormat.BLOCKS_TO) place = number - blocks.get("ab").getAsInt();
            return place >= blocks.getAsJsonArray("bloecke").size() ? -1 : place;
        }

        /** 1 = opaque, 2 = water, 4 = leaves. */
        private int flagsOf(int number) {
            if (number < SharedFormat.BLOCKS_FROM) {
                JsonArray f = index.getAsJsonArray("flags");
                return number < f.size() ? f.get(number).getAsInt() : 1;
            }
            int place = listed(number);
            if (place >= 0) return blocks.getAsJsonArray("bloecke").get(place).getAsJsonArray().get(1).getAsInt();
            SharedFormat.Named own = named.get(number);
            return own != null ? own.flags() : 1;
        }

        /** The palette entry for a number of the website: its picture is cut out of the atlas once. */
        private short paletteId(int number) throws IOException {
            Short known = ids.get(number);
            if (known != null) return known;
            SharedFormat.Named own = named.get(number);
            int cell, cols, place = -1, flags = flagsOf(number);
            BufferedImage atlas = blockAtlas;
            cell = blocks.get("cell").getAsInt();
            cols = blocks.get("cols").getAsInt();
            if (number < SharedFormat.BLOCKS_FROM) {
                atlas = baseAtlas;
                cell = index.get("cell").getAsInt();
                cols = index.get("cols").getAsInt();
                place = number;
            } else {
                place = listed(number);
            }
            int[] pixels;
            String texture;
            if (place >= 0 && (place / cols + 1) * cell <= atlas.getHeight()) {
                pixels = atlas.getRGB(place % cols * cell, place / cols * cell, cell, cell, null, 0, cell);
                texture = "web/" + webPrefix + number;
            } else {
                // Not in any picture list: a plain surface in the colour the server named.
                int rgb = 0x808080;
                if (own != null && own.colour().matches("#[0-9a-fA-F]{6}")) rgb = Integer.parseInt(own.colour().substring(1), 16);
                cell = 16;
                pixels = new int[cell * cell];
                java.util.Arrays.fill(pixels, 0xFF000000 | rgb);
                texture = "web/c" + Integer.toHexString(rgb);
            }
            Path file = store.textureFile(texture);
            BufferedImage tile = new BufferedImage(cell, cell, BufferedImage.TYPE_INT_ARGB);
            tile.setRGB(0, 0, cell, cell, pixels, 0, cell);
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(tile, "png", png);
            // Nur, wenn sich das Bild geändert hat: die Rechenfäden lesen diese Dateien gleichzeitig.
            byte[] picture = png.toByteArray();
            if (!Files.isRegularFile(file) || !java.util.Arrays.equals(Files.readAllBytes(file), picture)) write(file, picture);
            int average = Textures.averageColor(pixels);
            if ((flags & 4) != 0) {
                int r = average >> 16 & 255, g = average >> 8 & 255, b = average & 255;
                gray.put(number, Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 20);
            }
            short id = (short) store.palette.idFor(texture, flags, average, own != null && !own.name().isEmpty() ? own.name() : texture);
            ids.put(number, id);
            return id;
        }

        // ----- The open line ------------------------------------------------------------------------------------------------

        /** The first message on the members' channel, also to renew the key. */
        private String signIn(Members.Access access) {
            JsonObject what = new JsonObject();
            what.addProperty("kanalToken", access.token());
            what.addProperty("objektformat", 1);
            what.addProperty("objekte", false); // those arrive on the line that sends
            if (open.greeted || open.number > 0) {
                JsonObject from = new JsonObject();
                from.addProperty("oeffentlich", open.state());
                from.addProperty("geschuetzt", hidden.state());
                what.add("kartenAb", from);
            }
            JsonObject message = new JsonObject();
            message.add("anmelden", what);
            return message.toString();
        }

        private void connect(Members.Access access) throws IOException {
            connectAt = System.currentTimeMillis() + pause;
            pause = Math.min(120_000, pause * 2);
            if (!count()) return;
            String from = open.epoch == 0 && open.number == 0 ? "" : "?ab=" + open.state();
            URI address = URI.create(map.socket().toString().replaceAll("/senden$", access == null ? "/zusehen" + from : "/mitglieder"));
            member = access;
            pingedAt = System.currentTimeMillis();
            connecting = true;
            Messung.watching();
            client().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(15)).buildAsync(address, new Listener()).whenComplete((ws, failure) -> submit(() -> {
                connecting = false;
                if (failure != null) { problem = "milos_map.shared.unreachable"; return; }
                if (session != this) { ws.abort(); return; }
                socket = ws;
                if (access != null) ws.sendText(signIn(access), true);
                ws.request(1);
            }));
        }

        private final class Listener implements WebSocket.Listener {
            private final StringBuilder text = new StringBuilder();
            private final ByteArrayOutputStream binary = new ByteArrayOutputStream();

            @Override
            public void onOpen(WebSocket ws) {
                // Messages are asked for once the line is taken over (see connect).
            }

            @Override
            public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                text.append(data);
                NetStats.down(data.length());
                if (last) {
                    String message = text.toString();
                    text.setLength(0);
                    submit(() -> safely(() -> heard(message)));
                }
                if (text.length() < 1 << 20) ws.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
                NetStats.down(data.remaining());
                byte[] bytes = new byte[data.remaining()];
                data.get(bytes);
                binary.writeBytes(bytes);
                if (last) {
                    byte[] message = binary.toByteArray();
                    binary.reset();
                    submit(() -> safely(() -> changed(message)));
                }
                if (binary.size() < 8 << 20) ws.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
                submit(() -> lost(ws));
                return null;
            }

            @Override
            public void onError(WebSocket ws, Throwable error) {
                submit(() -> lost(ws));
            }
        }

        private void lost(WebSocket ws) {
            if (socket != ws) return;
            socket = null;
            players = List.of();
            TRACKS.clear();
            greeted = false;
            open.greeted = hidden.greeted = false;
        }

        private void disconnect() {
            socket.abort();
            socket = null;
            players = List.of();
            TRACKS.clear();
            greeted = false;
            open.greeted = hidden.greeted = false;
            connectAt = 0;
            pause = 2000;
        }

        private void heard(String message) {
            if (session != this) return;
            if (!message.equals("pong")) Messung.watched();
            if (message.equals("pong")) return;
            JsonObject m = JsonParser.parseString(message).getAsJsonObject();
            if (m.has("orte")) {
                List<Player> list = new ArrayList<>();
                JsonArray places = m.getAsJsonArray("orte");
                JsonArray ages = m.has("alter") ? m.getAsJsonArray("alter") : null;
                if (ages != null) exactPlaces = true;
                long now = System.currentTimeMillis();
                Set<String> names = new HashSet<>();
                for (int i = 0; i < places.size(); i++) {
                    JsonArray p = places.get(i).getAsJsonArray();
                    boolean afk = p.size() >= 5 && p.get(4).getAsBoolean();
                    double x = p.get(2).getAsDouble(), z = p.get(3).getAsDouble();
                    // Ganze Zahlen sind eine Blockstelle (ältere Fassungen): gezeichnet wird die Blockmitte.
                    if (x == Math.floor(x) && z == Math.floor(z)) { x += 0.5; z += 0.5; }
                    Player player = new Player(p.get(0).getAsString(), p.get(1).getAsString(), x, z, afk);
                    long age = ages != null && i < ages.size() ? Math.max(0, ages.get(i).getAsLong()) : 0;
                    TRACKS.heard(player.name(), player.dimension(), x, z, now - age);
                    names.add(player.name());
                    list.add(player);
                }
                TRACKS.keep(names);
                players = List.copyOf(list);
            }
            if (m.has("kartenbestand")) {
                JsonObject layers = m.getAsJsonObject("kartenbestand").getAsJsonObject("schichten");
                open.apply(layers.getAsJsonObject("oeffentlich"));
                if (layers.has("geschuetzt")) hidden.apply(layers.getAsJsonObject("geschuetzt"));
            } else if (m.has("kartenstand")) {
                JsonObject note = m.getAsJsonObject("kartenstand");
                (note.get("schicht").getAsString().equals("geschuetzt") ? hidden : open).apply(note);
            } else if (m.has("e")) {
                open.apply(m);
            } else {
                return;
            }
            greeted = true;
            pause = 2000;
            problem = null;
        }

        private void changed(byte[] message) throws IOException {
            if (session != this || message.length < 8 || index == null || blocks == null) return;
            // Public line: [number][part]. Members' channel: [layer][number, little-endian][part].
            Layer into = open;
            int nr, from = 4;
            if (member == null) nr = ByteBuffer.wrap(message).getInt();
            else {
                if (message[0] == 2) into = hidden;
                nr = ByteBuffer.wrap(message, 1, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                from = 5;
            }
            SharedFormat.Part part = SharedFormat.part(message, from, message.length - from);
            for (SharedFormat.Named n : part.named()) named.putIfAbsent(n.number(), n);
            into.parts.put(nr, part);
            into.number = Math.max(into.number, nr);
            // Into the tiles that are built already; the others take it with them when they are built.
            Map<String, Object[]> touched = new HashMap<>();
            for (SharedFormat.Changes c : part.changes()) {
                for (String layer : new String[] {"minecraft_overworld", "minecraft_the_nether_roof", "minecraft_the_end"}) {
                    if (!c.dimension().equals(serverDim(layer))) continue;
                    String shared = MapStore.sharedLayer(layer);
                    for (int j = 0; j < c.x().length; j++) {
                        int rx = c.x()[j] >> 9, rz = c.z()[j] >> 9;
                        if (done.containsKey(shared + "." + rx + "." + rz)) touched.put(shared + "." + rx + "." + rz, new Object[] {shared, c.dimension(), rx, rz});
                    }
                }
            }
            // The cave map is put together from several bands: its tiles are built again, with the change in it.
            for (SharedFormat.Changes c : part.changes()) {
                if (!bands().contains(c.dimension())) continue;
                for (String layer : new String[] {Names.CAVE, Names.CAVE_NEAR}) {
                    for (int j = 0; j < c.x().length; j++) done.remove(MapStore.sharedLayer(layer) + "." + (c.x()[j] >> 9) + "." + (c.z()[j] >> 9));
                }
            }
            for (Object[] t : touched.values()) {
                Region region = store.region((String) t[0], (Integer) t[2], (Integer) t[3], false);
                if (region != null) lay(part, (String) t[1], (Integer) t[2], (Integer) t[3], region);
                else done.remove(t[0] + "." + t[2] + "." + t[3]); // there was nothing there yet: build it now
            }
        }

        // ----- Fetching ----------------------------------------------------------------------------------------------------

        private HttpClient client() {
            if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
            return http;
        }

        /** Der Tag, an dem die erlaubte Zahl der Anfragen erreicht ist. */
        private String usedUp;

        /** Counts a request of today; {@code false} once the limit of the day is reached. */
        private boolean count() throws IOException {
            Path file = MilosMapClient.dataRoot().resolve("shared-cache").resolve("today.txt");
            String today = LocalDate.now().toString();
            if (today.equals(usedUp)) { // schon festgestellt: nicht für jede Kachel erneut nachlesen
                problem = "milos_map.shared.limit";
                return false;
            }
            int used = 0;
            try {
                String[] line = Files.readString(file).trim().split(" ");
                if (line[0].equals(today)) used = Integer.parseInt(line[1]);
            } catch (IOException | RuntimeException e) {
                // First request today.
            }
            if (used >= DAILY_REQUESTS) {
                usedUp = today;
                problem = "milos_map.shared.limit";
                return false;
            }
            write(file, (today + " " + (used + 1)).getBytes(StandardCharsets.UTF_8));
            return true;
        }

        /** One file of the website, fetched at once; {@code null} if there is nothing to be had. */
        private byte[] get(String address, int most) throws IOException, InterruptedException {
            HttpRequest request = HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(20)).build();
            HttpResponse<byte[]> response = Web.get(client(), request, most, MOST_SECONDS);
            if (response.statusCode() != 200) {
                problem = "milos_map.shared.unreachable";
                return null;
            }
            NetStats.down(response.body().length);
            return response.body();
        }

        /**
         * A file with a version: from disk if this version is there. Otherwise it is asked for without waiting (several at
         * once) and {@code false} until {@link #collect} has put it on disk. {@code counted}: a request to the map server.
         */
        private boolean present(String name, String version, String address, boolean counted, String key) throws IOException {
            Path file = kept(name, version);
            if (Files.isRegularFile(file)) return true;
            if (fetching.containsKey(file) || fetching.size() >= MOST_AT_ONCE) return false;
            Long wait = failed.get(file);
            if (wait != null && System.currentTimeMillis() < wait) return false;
            if (counted && !count()) return false;
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(20));
            if (key != null) request.header("Authorization", "Bearer " + key); // never in the address
            fetching.put(file, client().sendAsync(request.build(), HttpResponse.BodyHandlers.ofByteArray()).orTimeout(MOST_SECONDS, TimeUnit.SECONDS));
            return false;
        }

        /** Where a file with a version is kept. */
        private Path kept(String name, String version) {
            return cache.resolve(name + "." + version + ".bin");
        }

        /**
         * A kept file that cannot be read (damaged, or an answer that was none, like the sign-in page of a hotspot) would
         * stop the whole shared map for ever: it is deleted and asked for again after a pause. Always {@code false}.
         */
        private boolean damaged(Path file) throws IOException {
            Files.deleteIfExists(file);
            failed.put(file, System.currentTimeMillis() + FAILED_MS);
            problem = "milos_map.shared.unreachable";
            MilosMapClient.LOG.warn("Shared map: damaged file {}", file);
            return false;
        }

        /** Puts what has arrived on disk, instead of the older versions of the same file. */
        private void collect() throws IOException {
            for (var it = fetching.entrySet().iterator(); it.hasNext(); ) {
                var entry = it.next();
                if (!entry.getValue().isDone()) continue;
                it.remove();
                Path file = entry.getKey();
                String overview = overviewFetching.remove(file);
                HttpResponse<byte[]> response = entry.getValue().exceptionally(failure -> null).join();
                if (response == null || response.statusCode() != 200 || response.body().length > 8 << 20) {
                    problem = "milos_map.shared.unreachable";
                    failed.put(file, System.currentTimeMillis() + FAILED_MS);
                    continue;
                }
                NetStats.down(response.body().length);
                Path folder = file.getParent();
                if (Files.isDirectory(folder)) {
                    String start = file.getFileName().toString().substring(0, file.getFileName().toString().indexOf('.') + 1);
                    try (var older = Files.newDirectoryStream(folder, start + "*")) {
                        for (Path old : older) Files.deleteIfExists(old);
                    }
                }
                write(file, response.body());
                if (overview != null) overviews.put(overview, file);
            }
        }

        private static void write(Path file, byte[] data) throws IOException {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, data);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }

        private void save() {
            if (!doneChanged) return;
            doneChanged = false;
            store.saveAll();
            try (var out = Files.newOutputStream(store.root().resolve("shared.txt"))) {
                done.store(out, "Which state of the shared map each tile was built from");
            } catch (IOException e) {
                doneChanged = true;
            }
        }

        void end() {
            if (socket != null) disconnect();
            save();
            if (http != null) http.shutdown();
        }
    }

    private interface Task {
        void run() throws IOException, InterruptedException;
    }
}
