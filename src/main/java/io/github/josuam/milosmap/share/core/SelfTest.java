package io.github.josuam.milosmap.share.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;

/** Tests everything that does not need Minecraft: {@code ./gradlew selfTest}. */
public final class SelfTest {
    private static int failures;

    public static void main(String[] args) throws Exception {
        PlayerHits hits = PlayerHits.parse("{\"treffer\":[{\"name\":\"Anna_1\",\"uuid\":null,\"clan\":{\"tag\":\"§cINSL\",\"farbe\":\"#55ff55\"},\"insel\":true,"
                + "\"gespielt\":null,\"link\":\"http://x.example\"},{\"name\":\"bad name\"}],\"quelle\":\"ok\"}");
        check(hits != null && hits.hits().size() == 1 && hits.sourceReached(), "the player search is read, odd names are left out");
        check(hits != null && hits.hits().get(0).tag().equals("cINSL") && hits.hits().get(0).color() == 0xFF55FF55
                && hits.hits().get(0).link().isEmpty() && hits.hits().get(0).uuid().isEmpty(), "tag, colour and only https links");
        check(PlayerHits.parse("<html>") == null, "an answer that is none");
        line();
        discovery();
        part();
        outbox();
        identity();
        pictures();
        release();
        swap();
        web();
        zonesStay();
        reconciler();
        flownPast();
        lanes();
        worlds();
        caves();
        maps();
        pace();
        limits();
        members();
        connection();
        if (failures > 0) {
            System.out.println(failures + " FAILED");
            System.exit(1);
        }
        System.out.println("all good");
    }

    private static void caves() {
        check(Caves.band(99) == 0 && Caves.band(59) == 1 && Caves.band(19) == 2 && Caves.band(-21) == 3, "a floor belongs to one band");
        check(Caves.band(100) == -1 && Caves.band(-70) == 3, "above the bands there is none, below them the lowest");
        check(Caves.around(1).equals(List.of(2)) && Caves.around(21).equals(List.of(2, 1)) && Caves.around(120).isEmpty(), "next to a border both bands are recorded");
        // Two bands: water (number 9, see-through) over ground 1 at height 30, ground 2 at 25; ground 3 at 10.
        char[][] ids = {{9, 1, 2}, {3, 0, 0}};
        short[][] heights = {{31, 30, 25}, {10, 0, 0}};
        int[][] colours = new int[2][3];
        char[] id = new char[3];
        short[] height = new short[3];
        int[] colour = new int[3];
        java.util.function.IntPredicate opaque = n -> n != 9;
        Caves.compose(ids, heights, colours, 1, 0, 40, opaque, id, height, colour);
        check(id[0] == 9 && id[2] == 1 && height[2] == 30, "from above the highest floor shows, with the water on it");
        Caves.compose(ids, heights, colours, 1, 0, 29, opaque, id, height, colour);
        check(id[0] == 0 && id[2] == 2 && height[2] == 25, "below it the next floor shows");
        Caves.compose(ids, heights, colours, 1, 0, 24, opaque, id, height, colour);
        check(id[2] == 3 && height[2] == 10, "a lower band follows");
        Caves.compose(ids, heights, colours, 1, 0, 5, opaque, id, height, colour);
        check(id[2] == 0, "below the deepest floor there is nothing");
        Worlds.Area area = new Worlds.Area("A", "overworld", 0, 0, 255, 255);
        Worlds.World world = new Worlds.World("T", "", List.of(), List.of(area), List.of(new Worlds.Area("Z", "overworld", 0, 0, 15, 15)));
        check(world.areaAt(Caves.dimension(2), 100, 100) == area && world.touchesChunk(Caves.dimension(2), 5, 5), "areas count below ground too");
        check(world.areaAt(Caves.dimension(2), 5, 5) == null && !world.touchesChunk(Caves.dimension(2), 0, 0), "lock zones count below ground too");
        Outbox outbox = new Outbox();
        outbox.offer(new Outbox.Item("overworld", 1, 1, Column.empty(), 1, true));
        outbox.offer(new Outbox.Item(Caves.dimension(3), 1, 1, Column.empty(), 1, true));
        outbox.removeCaves();
        check(outbox.size() == 1, "a forbidden cave view takes the waiting caves out");
        List<Outbox.Item> many = new java.util.ArrayList<>();
        for (String dimension : new String[] {"overworld", "nether", "end", Caves.dimension(0), Caves.dimension(1)}) many.add(new Outbox.Item(dimension, 1, 1, Column.empty(), 1));
        check(Part.fits(many, java.util.Map.of()) == 4, "a part carries at most four dimensions");
    }

    private static void worlds() {
        System.out.println("worlds and areas");
        Worlds worlds = Worlds.parse("{\"welten\":[{\"name\":\"Island\",\"kennung\":\"63|-64|384|0,0\",\"adressen\":[\"example.net\"],\"gebiete\":["
                + "{\"name\":\"Ocean\",\"dim\":\"overworld\",\"x1\":1000,\"z1\":-2000,\"x2\":1999,\"z2\":-1001},"
                + "{\"name\":\"Nether\",\"dim\":\"nether\",\"x1\":100,\"z1\":-250,\"x2\":199,\"z2\":-126}]}]}");
        check(worlds != null && worlds.list().size() == 1, "the answer of the map server is read");
        if (worlds == null) return;
        Worlds.World island = worlds.find("example.net", "63|-64|384|0,0");
        check(island != null, "right server, right world");
        check(worlds.find("mc.example.net:25570", "63|-64|384|0,0") != null, "a subdomain and a port are the same server");
        check(worlds.find("otherexample.net", "63|-64|384|0,0") == null, "an address that only ends alike is another server");
        check(worlds.find("another.org", "63|-64|384|0,0") == null && !worlds.knowsAddress("another.org"), "another server");
        check(worlds.find("example.net", "63|-64|384|8,8") == null && worlds.knowsAddress("example.net"), "right server, another world (a lobby)");
        check(worlds.find("example.net", null) == null && worlds.find(null, "63|-64|384|0,0") == null, "nothing before the world is recognised");
        Worlds wide = Worlds.parse("{\"welten\":[{\"name\":\"Whole\",\"kennung\":\"\",\"adressen\":[\"event.example.org\"],\"gebiete\":[]},"
                + "{\"name\":\"Main\",\"kennung\":\"63|-64|384|0,0\",\"adressen\":[\"event.example.org\"],\"gebiete\":[]}]}");
        check(wide != null && wide.find("event.example.org", "1|2|3|4,5").name().equals("Whole") && wide.find("event.example.org", "63|-64|384|0,0").name().equals("Main"),
                "a world without fingerprint is every world of its server, one named outright goes first");
        check(wide != null && wide.find("other.example.org", "1|2|3|4,5") == null, "but only on its server");
        if (island == null) return;
        check(island.areaAt("overworld", 1000, -2000) != null && island.areaAt("overworld", 1999, -1001).name().equals("Ocean"), "the corners belong to the area");
        check(island.areaAt("overworld", 999, -1500) == null && island.areaAt("overworld", 1500, -1000) == null, "one block further does not");
        check(island.areaAt("nether", 1500, -1500) == null && island.areaAt("nether", 150, -200).name().equals("Nether"), "every dimension has its own areas");
        check(island.areaAt("end", 1500, -1500) == null, "a dimension without areas has none");
        check(island.touchesChunk("overworld", 62, -125) && !island.touchesChunk("overworld", 61, -125), "a chunk counts as soon as one column is inside");
        check(island.areaNames().equals("Ocean, Nether") && worlds.addresses().equals("example.net"), "names for the player");
        Worlds cave = Worlds.parse("{\"welten\":[{\"name\":\"Cave\",\"kennung\":\"\",\"adressen\":[\"example.net\"],\"gebiete\":["
                + "{\"name\":\"Base\",\"dim\":\"overworld\",\"x1\":0,\"z1\":0,\"x2\":99,\"z2\":99,\"hoehe\":{\"von\":62,\"bis\":176}},"
                + "{\"name\":\"Plain\",\"dim\":\"overworld\",\"x1\":200,\"z1\":0,\"x2\":299,\"z2\":99},"
                + "{\"name\":\"Broken\",\"dim\":\"overworld\",\"x1\":400,\"z1\":0,\"x2\":499,\"z2\":99,\"hoehe\":{\"von\":200,\"bis\":10}}]}]}");
        Worlds.World caves = cave == null ? null : cave.find("example.net", "x");
        check(caves != null && caves.areaAt("overworld", 50, 50).sliced() && caves.areaAt("overworld", 50, 50).yMin() == 62
                && caves.areaAt("overworld", 50, 50).yMax() == 176, "an area with a height range is a cross-section");
        check(caves != null && !caves.areaAt("overworld", 250, 50).sliced() && !caves.areaAt("overworld", 450, 50).sliced(),
                "no range (or a nonsensical one) means the surface");
        check(Worlds.parse("{\"welten\":null}") == null && Worlds.parse("nonsense") == null && Worlds.parse("") == null, "no worlds, no sharing");
        check(Line.parse("https://maps.example.org/s26/#k").worlds().toString().equals("https://maps.example.org/s26/welten"), "where the areas are asked for");
    }

    private static void maps() {
        System.out.println("maps of the server");
        Maps maps = Maps.parse("{\"karten\":[{\"id\":\"s26\",\"name\":\"Survival\"},{\"id\":\"event\",\"name\":\"Event\"}]}");
        check(maps != null && maps.list().size() == 2 && maps.list().get(1).name().equals("Event"), "the list of maps is read");
        check(maps != null && maps.entry("s26").name().equals("Survival") && maps.entry("nope") == null, "a map by id");
        check(Maps.parse("{\"karten\":[]}") != null && Maps.parse("{\"karten\":\"x\"}") == null && Maps.parse("nonsense") == null && Maps.parse("") == null, "an empty list is an answer, nonsense is not");
        Line line = Line.parse("https://maps.example.org/s26/#k");
        check(line.maps().toString().equals("https://maps.example.org/karten"), "where the maps are asked for");
        check(line.action("fehlerbericht").toString().equals("https://maps.example.org/s26/fehlerbericht"), "Diagnoseadresse ohne Schlüssel");
        Line other = line.forMap("event");
        check(other.map().equals("event") && other.key().equals("k") && other.host().equals(line.host())
                && other.socket().toString().equals("wss://maps.example.org/event/senden")
                && other.worlds().toString().equals("https://maps.example.org/event/welten"), "the same line for another map");
        check(line.forMap("s26").equals(line) && line.forMap("Bad Id") == line && line.forMap(null) == line, "the own map, and nonsense, is the same line");

        // Which map a world belongs to: an exact fingerprint wins over "every world" of another map.
        Worlds main = Worlds.parse("{\"welten\":[{\"name\":\"Main\",\"kennung\":\"1|2|3|4|5,6\",\"adressen\":[\"example.net\"],\"gebiete\":[]},"
                + "{\"name\":\"Any\",\"kennung\":\"\",\"adressen\":[\"example.net\"],\"gebiete\":[]}]}");
        Worlds event = Worlds.parse("{\"welten\":[{\"name\":\"Event\",\"kennung\":\"7|8|9|10|11,12\",\"adressen\":[\"example.net\"],\"gebiete\":[]}]}");
        Map<String, Worlds> byId = Map.of("s26", main, "event", event);
        String lobby = "63|-64|384|111,315|surf:space_lobby";
        Worlds castCrafter = Worlds.parse("""
                {"welten":[{"name":"CastCrafter","kennung":"","adressen":["castcrafter.de"],"gebiete":[]}],
                 "lobbys":{"castcrafter.de":"63|-64|384|111,315|surf:space_lobby"}}""");
        Map<String, Worlds> castCrafterMaps = Map.of("s26", castCrafter);
        check(castCrafter.isLobby("play.castcrafter.de:25565", lobby), "Die Lobby gilt auf Unteradressen des Servers");
        check(!castCrafter.isLobby("fremdcastcrafter.de", lobby), "Eine fremde Adresse hat keine CastCrafter-Lobby");
        check(Maps.find(maps.list(), castCrafterMaps, "castcrafter.de", lobby) == null, "Die Lobby hat auch bei einer Server-Freigabe Vorrang");
        check(Maps.find(maps.list(), castCrafterMaps, "castcrafter.de", "63|-64|384|0,0") != null, "Die Spielwelt bleibt freigegeben");
        List<Maps.Entry> order = List.of(new Maps.Entry("s26", "Survival"), new Maps.Entry("event", "Event"));
        check(Maps.find(order, byId, "example.net", "7|8|9|10|11,12").map().equals("event"), "exact of the second map beats the wildcard of the first");
        check(Maps.find(order, byId, "example.net", "1|2|3|4|5,6").map().equals("s26"), "exact of the first map");
        check(Maps.find(order, byId, "example.net", "9|9|9|9|9,9").map().equals("s26"), "the wildcard when nothing is named");
        check(Maps.find(order, byId, "other.net", "7|8|9|10|11,12") == null, "another server belongs to no map");
        check(Maps.find(order, byId, "example.net", null) == null && Maps.find(order, Map.of(), "example.net", "1|2") == null, "nothing before the world is recognised");
    }

    private static void check(boolean good, String what) {
        System.out.println((good ? "  ok     " : "  FAILED ") + what);
        if (!good) failures++;
    }

    private static void line() {
        System.out.println("connection line");
        Line line = Line.parse("  https://Maps.Example.org/s26/#secret-Key_1 ");
        check(line != null && line.socket().toString().equals("wss://maps.example.org/s26/senden"), "address of the socket");
        check(line != null && line.key().equals("secret-Key_1") && line.map().equals("s26") && line.host().equals("maps.example.org"), "key, map, host");
        check(line != null && !line.toString().contains("secret"), "the key is not part of what gets printed");
        check(line != null && !line.socket().toString().contains("secret"), "the key is not part of the URL");
        check(Line.parse("https://a.example:8443/probe#k").host().equals("a.example:8443"), "a port belongs to the host");
        check(Line.parse("https://a.example:443/probe#k").host().equals("a.example"), "the usual port does not");
        check(Line.parse("http://127.0.0.1:8787/s26/#k") != null, "a server on this computer may use http");
        for (String bad : new String[] {"http://maps.example.org/s26/#k", "https://maps.example.org/s26/", "https://maps.example.org/#k",
                "https://maps.example.org/s26/#", "maps.example.org/s26/#k", "https://user@maps.example.org/s26/#k", "https://maps.example.org/s26/?a=1#k", "hello", "", null}) {
            check(Line.parse(bad) == null, "refused: " + bad);
        }
    }

    private static void discovery() {
        System.out.println("automatic connection discovery");
        check(DiscoveryCore.bare(" Play.CastCrafter.de.:25570 ").equals("play.castcrafter.de"), "server address without case, port and trailing dots");
        check(DiscoveryCore.hostMatches("play.castcrafter.de", "castcrafter.de"), "a subdomain belongs to the public server address");
        check(!DiscoveryCore.hostMatches("fremdcastcrafter.de", "castcrafter.de"), "only real subdomains, not names that merely end alike");
        check(DiscoveryCore.hostMatches("example.net:25570", "example.net"), "a port does not hide the server");
        check(DiscoveryCore.hostMatches("85.155.227.68", "85.155.227.68"), "the really connected IP matches exactly");
        check(!DiscoveryCore.hostMatches("85.155.227.69", "85.155.227.68") && !DiscoveryCore.hostMatches("1.85.155.227.68", "85.155.227.68"), "another IP does not");
        String uuid = "00000000000000000000000000000001";
        check(DiscoveryCore.sha256(uuid).equals("e0cca2965509df678c8064f5e0b9076016fa752f88a6c749768db83479450cc5"), "the same member fingerprint as the map server");
        var members = JsonParser.parseString("[\"u:e0cca2965509df678c8064f5e0b9076016fa752f88a6c749768db83479450cc5\",\"n:ba9c736f19e7f60b7f6764adb0b7908c0a2b394e09b6c09863528c7f2bc86095\"]");
        check(DiscoveryCore.member(members, uuid, "AndererName"), "member by UUID");
        check(DiscoveryCore.member(members, "0123456789abcdef0123456789abcdef", "Probe"), "member by name, without case");
        check(!DiscoveryCore.member(members, "0123456789abcdef0123456789abcdef", "Fremder"), "no member, no offer");
        for (String both : new String[] {"{\"ab\":3,\"bis\":3}", "{\"ab\":3,\"bis\":4}", "{\"ab\":4,\"bis\":4}"}) {
            check(DiscoveryCore.protocol(JsonParser.parseString(both).getAsJsonObject(), Sender.OLDEST_PROTOCOL, Sender.PROTOCOL), "the directory speaks a protocol of this mod: " + both);
        }
        check(!DiscoveryCore.protocol(JsonParser.parseString("{\"ab\":5,\"bis\":6}").getAsJsonObject(), Sender.OLDEST_PROTOCOL, Sender.PROTOCOL)
                && !DiscoveryCore.protocol(JsonParser.parseString("{}").getAsJsonObject(), Sender.OLDEST_PROTOCOL, Sender.PROTOCOL), "another or missing protocol means no offer");
    }

    private static String sentTex(List<Outbox.Item> items, Map<String, Integer> known) throws IOException {
        byte[] raw = new GZIPInputStream(new ByteArrayInputStream(Part.encode(items, known))).readAllBytes();
        int length = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).getInt(4);
        return JsonParser.parseString(new String(raw, 8, length, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("tex").toString();
    }

    private static Outbox.Item item(String dimension, int x, int z, Tex top, Tex bottom, int height) {
        return new Outbox.Item(dimension, x, z, new Column(new Tex[] {top, null, bottom}, new short[] {(short) (height + 1), 0, (short) height}, new int[] {0x123456, 0, 0xABCDEF}), 0);
    }

    private static void part() throws IOException {
        System.out.println("parts");
        Tex stone = new Tex("minecraft:stone", 1, 0x7D7D7D), water = new Tex("minecraft:water", 2, 0x3F76E4);
        List<Outbox.Item> items = List.of(item("overworld", -5, 7, water, stone, -12), item("overworld", 30000, -1, null, stone, 200), item("nether", 1, 2, null, stone, 127));
        byte[] raw = new GZIPInputStream(new ByteArrayInputStream(Part.encode(items, Map.of(stone.name(), 42)))).readAllBytes();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        check(new String(raw, 0, 4, StandardCharsets.US_ASCII).equals("S26L"), "magic");
        int length = b.getInt(4);
        JsonObject head = JsonParser.parseString(new String(raw, 8, length, StandardCharsets.UTF_8)).getAsJsonObject();
        check(head.getAsJsonObject("n").get("overworld").getAsInt() == 2 && head.getAsJsonObject("n").get("nether").getAsInt() == 1, "columns per dimension");
        check(head.getAsJsonArray("tex").toString().equals("[[40000,2,\"minecraft:water\"," + 0x3F76E4 + "]]"), "an unknown block travels by name and colour, never as a picture");

        String ripe = Tex.variant("minecraft:wheat", 0x0badf00d);
        check(ripe.equals("minecraft:wheat/v-0badf00d") && Tex.plain(ripe).equals("minecraft:wheat") && Tex.plain("minecraft:wheat").equals("minecraft:wheat")
                && Tex.plain("mod:wood/v-old_oak").equals("mod:wood/v-old_oak"), "the name of a look and back");
        List<Outbox.Item> field = List.of(item("overworld", 1, 1, new Tex(ripe, 0, 0x808000), stone, 64));
        check(sentTex(field, Map.of(stone.name(), 42, ripe, 43)).equals("[]"), "a look the map knows travels as its number");
        check(sentTex(field, Map.of(stone.name(), 42)).equals("[[40000,0,\"minecraft:wheat\"," + 0x808000 + "]]"), "a look the map does not know travels as the block");
        check(!head.toString().contains("iVBOR") && head.getAsJsonArray("tex").get(0).getAsJsonArray().size() == 4, "no picture in a part");
        check(raw.length == 8 + length + 32 * 3, "32 bytes per column");
        int o = 8 + length, k = 2;
        check(b.getInt(o) == -5 && b.getInt(o + 4) == 30000 && b.getInt(o + 4 * k) == 7 && b.getInt(o + 4 * k + 4) == -1, "x, then z");
        int n = o + 8 * k;
        check((b.getShort(n) & 0xFFFF) == 40000 && b.getShort(n + 2) == 0, "top layer");
        check(b.getShort(n + 2 * (2 * k)) == 42 && b.getShort(n + 2 * (2 * k + 1)) == 42, "bottom layer with the number of the map");
        int h = o + 14 * k;
        check(b.getShort(h) == -11 && b.getShort(h + 2 * (2 * k)) == -12 && b.getShort(h + 2 * (2 * k + 1)) == 200, "heights");
        int c = o + 20 * k;
        check(b.getInt(c) == 0x123456 && b.getInt(c + 4 * (2 * k)) == 0xABCDEF, "colours");
        int second = o + 32 * k;
        check(b.getInt(second) == 1 && b.getInt(second + 4) == 2 && b.getShort(second + 8 + 4) == 42, "second dimension follows");

        List<Outbox.Item> many = new ArrayList<>();
        for (int i = 0; i < 300; i++) many.add(item("overworld", i, 0, null, new Tex("t" + i, 1, 0), 0));
        check(Part.fits(many, Map.of()) == Part.MAX_TEXTURES, "a part ends before it needs more new blocks than the server takes");
        List<Outbox.Item> same = new ArrayList<>();
        for (int i = 0; i < 6000; i++) same.add(item("overworld", i, 0, null, stone, 0));
        check(Part.fits(same, Map.of()) == Part.MAX_COLUMNS, "a part has a largest size");
    }

    private static void outbox() {
        System.out.println("outbox");
        Outbox box = new Outbox();
        box.offer(item("overworld", 1, 1, null, null, 5));
        box.offer(item("overworld", 1, 1, null, null, 6));
        check(box.size() == 1 && box.ready(1000, 10).get(0).column().heights()[2] == 6, "per column only the newest state waits");
        List<Outbox.Item> flying = box.ready(1000, 10);
        box.take(flying, 1000);
        check(box.size() == 0, "taken");
        box.offer(item("overworld", 1, 1, null, null, 7));
        check(box.ready(1500, 10).isEmpty(), "the same column waits a moment before it goes again");
        check(box.ready(1000 + Outbox.COLUMN_PAUSE_MS, 10).size() == 1, "and goes then");
        box.putBack(flying);
        check(box.size() == 1 && box.ready(9000, 10).get(0).column().heights()[2] == 7, "a failed send does not replace a newer state");
        box.clear();
        box.putBack(flying);
        check(box.size() == 1, "a failed send comes back");
        box.clear();
        for (int i = 0; i < Outbox.LIMIT + 100; i++) box.offer(item("overworld", i, 0, null, null, 0));
        check(box.size() == Outbox.LIMIT, "the outbox has a limit");
    }

    private static void identity() throws Exception {
        System.out.println("certificate answer");
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        UUID uuid = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
        Instant expires = Instant.ofEpochMilli(1_900_000_000_123L);
        Line line = Line.parse("https://maps.example.org/s26/#k");
        String random = "ab".repeat(32);
        Identity who = new Identity(uuid, "Steve", new Identity.Certificate(pair.getPrivate(), pair.getPublic(), expires, new byte[] {9, 9}));
        JsonObject answer = JsonParser.parseString(who.answer(line, random)).getAsJsonObject();
        check(answer.get("uuid").getAsString().equals("0123456789abcdef0123456789abcdef"), "uuid without dashes");
        check(answer.get("ablauf").getAsLong() == 1_900_000_000_123L, "expiry in milliseconds");
        check(Base64.getDecoder().decode(answer.get("mojang").getAsString()).length == 2, "Mojang's signature is passed on");
        Signature verify = Signature.getInstance("SHA256withRSA");
        verify.initVerify(pair.getPublic());
        verify.update(("gemeinschaftskarte:v1:maps.example.org:s26:" + random + ":Steve").getBytes(StandardCharsets.UTF_8));
        check(verify.verify(Base64.getDecoder().decode(answer.get("unterschrift").getAsString())), "the signature covers address, map, random value and name");
        check(!who.answer(line, random).contains(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded())), "the private key is not in the answer");
        check(new Identity(uuid, "Steve", null).answer(line, random).equals("{\"uuid\":\"0123456789abcdef0123456789abcdef\",\"name\":\"Steve\"}"), "without a certificate only uuid and name");
        check(Sender.refusal("Ausweis ungueltig: mojang") == Sender.State.CERTIFICATE_NOT_MOJANG
                && Sender.refusal("Ausweis ungueltig: abgelaufen") == Sender.State.CERTIFICATE_EXPIRED
                && Sender.refusal("Ausweis ungueltig: unterschrift") == Sender.State.CERTIFICATE_SIGNATURE
                && Sender.refusal("Ausweis ungueltig: gesperrt") == Sender.State.BANNED
                && Sender.refusal("Ausweis ungueltig") == Sender.State.CERTIFICATE_REFUSED, "the server's reasons are told apart");
    }

    /** Die JAR der Mod wird ausgetauscht: nie zwei Fassungen im Ordner, und bei Fehlern bleibt die alte. */
    private static void swap() throws Exception {
        System.out.println("exchanging the jar of the mod");
        java.nio.file.Path mods = java.nio.file.Files.createTempDirectory("milosmap-swap");
        java.nio.file.Path old = mods.resolve("map-1.0.jar"), download = mods.resolve(".milosmap-update.tmp"), next = mods.resolve("map-1.1.jar");
        java.nio.file.Files.writeString(old, "old");
        java.nio.file.Files.writeString(download, "new");
        String sum = io.github.josuam.milosmap.update.Swap.sha256(download);
        check(!io.github.josuam.milosmap.update.Swap.replace(old, download, next, "0".repeat(64), 1), "a wrong checksum is refused");
        check(java.nio.file.Files.exists(old) && !java.nio.file.Files.exists(next) && !java.nio.file.Files.exists(download), "the old jar stays");
        java.nio.file.Files.writeString(download, "new");
        java.nio.file.Files.writeString(next, "someone else");
        check(!io.github.josuam.milosmap.update.Swap.replace(old, download, next, sum, 1), "a file in the way");
        check(java.nio.file.Files.readString(old).equals("old") && !java.nio.file.Files.exists(download), "the old jar comes back");
        java.nio.file.Files.delete(next);
        java.nio.file.Files.writeString(download, "new");
        check(io.github.josuam.milosmap.update.Swap.replace(old, download, next, sum, 1), "exchanged");
        try (var files = java.nio.file.Files.list(mods)) {
            check(files.map(f -> f.getFileName().toString()).toList().equals(java.util.List.of("map-1.1.jar")), "only the new jar is left");
        }
        java.nio.file.Files.writeString(download, "new");
        check(io.github.josuam.milosmap.update.Swap.replace(next, download, next, sum, 1), "exchanged under the same name");
        check(java.nio.file.Files.readString(next).equals("new"), "same name, new content");
        java.nio.file.Files.writeString(old, "old");
        java.nio.file.Files.writeString(mods.resolve("map-1.0.jar.old"), "left over");
        java.nio.file.Files.writeString(download, "new");
        check(io.github.josuam.milosmap.update.Swap.replace(old, download, next, sum, 1), "the new one was already put there by hand");
        try (var files = java.nio.file.Files.list(mods)) {
            check(files.map(f -> f.getFileName().toString()).toList().equals(java.util.List.of("map-1.1.jar")), "still only one jar, nothing left over");
        }
        java.nio.file.Files.delete(next);
        java.nio.file.Files.delete(mods);
    }

    /** A line that stops in the middle of an answer must not hold anyone up for ever. */
    private static void web() throws Exception {
        System.out.println("files from the web");
        try (var server = new java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress()); var http = java.net.http.HttpClient.newHttpClient()) {
            Thread.ofPlatform().daemon().start(() -> {
                List<java.net.Socket> open = new ArrayList<>();
                try {
                    while (true) {
                        var socket = server.accept();
                        open.add(socket);
                        byte[] asked = new byte[4096];
                        String path = new String(asked, 0, Math.max(0, socket.getInputStream().read(asked)));
                        String body = path.startsWith("GET /stall") ? "12" : "1234567890";
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\n" + body).getBytes());
                        socket.getOutputStream().flush();
                    }
                } catch (java.io.IOException e) {
                    // the test is over
                }
            });
            var at = java.net.URI.create("http://127.0.0.1:" + server.getLocalPort() + "/");
            check(Web.get(http, java.net.http.HttpRequest.newBuilder(at).build(), 10, 5).body().length == 10, "a whole answer");
            boolean large = false, slow = false;
            try {
                Web.get(http, java.net.http.HttpRequest.newBuilder(at).build(), 9, 5);
            } catch (java.io.IOException e) {
                large = true;
            }
            long before = System.nanoTime();
            try {
                Web.get(http, java.net.http.HttpRequest.newBuilder(at.resolve("stall")).build(), 100, 1);
            } catch (java.io.IOException e) {
                slow = System.nanoTime() - before < 4_000_000_000L;
            }
            check(large, "too large is refused");
            check(slow, "a stalled answer ends after its time");
            http.shutdownNow();
        }
    }

    /** While the objects are loaded anew, page by page, the lock zones still count. */
    private static void zonesStay() {
        System.out.println("lock zones while loading anew");
        MapObjects objects = new MapObjects();
        objects.zones(json("{\"z\":[{\"id\":\"a\",\"typ\":\"zone\",\"dimension\":\"overworld\",\"daten\":{\"aktiv\":true,\"x1\":0,\"z1\":0,\"x2\":9,\"z2\":9}}]}").getAsJsonArray("z"));
        objects.event(json("{\"objektId\":\"b\",\"objekt\":{\"id\":\"b\",\"typ\":\"death\"}}"));
        objects.page(json("{\"ok\":true,\"neuLaden\":true,\"objekte\":[],\"weiter\":5}"), true);
        check(objects.locked(null).size() == 1 && objects.of("death").isEmpty() && !objects.complete(), "the zone stays, the rest is loaded anew");
    }

    private static void release() {
        System.out.println("newer versions of the mod");
        Release r = Release.parse("{\"version\":\"0.10.0\",\"link\":\"https://example.org/mod\"}");
        check(r != null && r.link() != null && r.link().toString().equals("https://example.org/mod"), "version and link");
        check(r.newerThan("0.2.0") && r.newerThan("0.9.9+mc26.3"), "newer, also than the build for another Minecraft");
        check(!r.newerThan("0.10.0") && !r.newerThan("0.10.0+mc26.3") && !r.newerThan("1.0") && !r.newerThan("dev"), "not newer");
        check(Release.parse("{\"version\":\"0.3.0\"}").link() == null, "the link is optional");
        for (String link : new String[] {"http://example.org/mod", "file:///C:/x.jar", "javascript:alert(1)", "https://user@example.org/", "not a link"}) {
            check(Release.parse("{\"version\":\"0.3.0\",\"link\":\"" + link + "\"}").link() == null, "no link from: " + link);
        }
        for (String bad : new String[] {"", "[]", "{}", "{\"version\":\"\u00a7cClick here\"}", "<html>"}) check(Release.parse(bad) == null, "no announcement: " + bad);
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static Outbox.Item background(int x, int z) {
        Outbox.Item live = item("overworld", x, z, null, null, 0);
        return new Outbox.Item(live.dimension(), x, z, live.column(), 0, true);
    }

    private static void lanes() throws IOException {
        System.out.println("live lane and background lane");
        Outbox box = new Outbox();
        for (int i = 0; i < 5000; i++) box.offer(background(i, 0));
        box.offer(item("overworld", 7, 7, null, null, 0));
        List<Outbox.Item> first = box.ready(10_000, 4000);
        check(!first.get(0).background() && first.get(0).x() == 7, "what the player changes goes first, even behind thousands of waiting columns");
        check(first.size() == 1 + Outbox.BACKGROUND_PART, "and the background lane fills a part only up to its size");
        box.take(first, 10_000);
        check(box.ready(10_001, 4000).size() == Outbox.BACKGROUND_PART, "the burst allows a second part right away");
        box.take(box.ready(10_001, 4000), 10_001);
        check(box.ready(10_002, 4000).isEmpty(), "then the background lane is held back");
        check(box.ready(10_002 + 1000, 4000).isEmpty(), "a part that is too small is not worth sending yet");
        check(box.ready(10_002 + 2000, 4000).size() == 1000, "after a while it carries on, at its own pace");
        Outbox.Item same = background(1, 1);
        Outbox box2 = new Outbox();
        box2.offer(same);
        box2.offer(item("overworld", 1, 1, null, null, 5));
        check(box2.size() == 1 && !box2.snapshot().get(0).background(), "a change made by the player replaces the catching up of the same column");
        box2.offer(background(1, 1));
        check(box2.size() == 1 && !box2.snapshot().get(0).background(), "and catching up never replaces a change that has not gone out yet");
        Outbox box3 = new Outbox();
        for (int i = 0; i < Outbox.LIMIT; i++) box3.offer(background(i, 0));
        box3.offer(item("overworld", -1, -1, null, null, 0));
        check(box3.size() == Outbox.LIMIT && !box3.ready(5000, 10).isEmpty() && box3.ready(5000, 10).get(0).x() == -1, "when it is full, a change by the player pushes out catching up");
        check(box3.chunksWaiting("overworld").contains(Reconciler.key(0, 0)) && box3.chunksWaiting("nether").isEmpty(), "which chunks still have columns waiting");

        System.out.println("the waiting columns survive a game start");
        Path file = Files.createTempFile("backlog", ".bin");
        try {
            Tex stone = new Tex("minecraft:stone", Tex.OPAQUE, 0x7D7D7D);
            Tex water = new Tex("minecraft:water", Tex.WATER, 0x3F76E4);
            List<Outbox.Item> kept = List.of(item("overworld", -5, 7, water, stone, -12), item("nether", 1, 2, null, stone, 127));
            long now = 1_000_000_000L;
            kept = kept.stream().map(i -> new Outbox.Item(i.dimension(), i.x(), i.z(), i.column(), now)).toList();
            Backlog.save(file, "Island|63", kept, now);
            List<Outbox.Item> back = Backlog.load(file, "Island|63", now + 600_000L);
            check(back.size() == 2 && back.get(0).x() == -5 && back.get(0).z() == 7 && back.get(0).dimension().equals("overworld") && back.get(1).dimension().equals("nether"), "columns come back where they were");
            check(back.get(0).background() && back.get(0).column().textures()[0].key().equals(water.key()) && back.get(0).column().textures()[0].color() == water.color() && back.get(0).column().textures()[1] == null && back.get(0).column().textures()[2].key().equals(stone.key())
                    && back.get(0).column().heights()[2] == -12 && back.get(0).column().colors()[2] == 0xABCDEF, "with their layers, heights and colours");
            check(Backlog.load(file, "Other|63", now).isEmpty(), "not for another world");
            check(Backlog.load(file, "Island|63", now + Backlog.MAX_AGE_MS + 1).isEmpty(), "not when it is too old to be true");
            // Saved again much later (the game kept running without reaching the server): the age is that of the column.
            Backlog.save(file, "Island|63", back, now + Backlog.MAX_AGE_MS - 1000);
            check(Backlog.load(file, "Island|63", now + Backlog.MAX_AGE_MS - 500).size() == 2 && Backlog.load(file, "Island|63", now + Backlog.MAX_AGE_MS + 500).isEmpty(),
                    "a column ages from when it was seen, however often it is put aside");
            Backlog.save(file, "Island|63", List.of(), now);
            check(!Files.exists(file) && Backlog.load(file, "Island|63", now).isEmpty(), "nothing waiting: no file");
            Files.write(file, new byte[] {1, 2, 3});
            check(Backlog.load(file, "Island|63", now).isEmpty(), "a damaged file is ignored");
            Path own = file.resolveSibling(file.getFileName() + ".world");
            Backlog.save(file, "Island|63", back, now);
            Backlog.takeOver(file, own, "Other|63", System.currentTimeMillis());
            check(Files.exists(file) && !Files.exists(own), "the old single file waits for its own world");
            Backlog.takeOver(file, own, "Island|63", now);
            check(!Files.exists(file) && Backlog.load(own, "Island|63", now).size() == 2, "and becomes its file");
            Files.move(own, file);
            Backlog.takeOver(file, own, "Other|63", System.currentTimeMillis() + Backlog.MAX_AGE_MS + 60_000L);
            check(!Files.exists(file), "once too old, it goes");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void reconciler() {
        System.out.println("comparing chunks with the map");
        String a = "1".repeat(16), b = "2".repeat(16), c = "3".repeat(16);
        Reconciler r = new Reconciler();
        long one = Reconciler.key(5, -7), two = Reconciler.key(-6, 8);
        long t = 100_000;
        check(r.ask("overworld", t, 0, 0) == null, "nothing loaded, nothing asked");
        r.seen(one, a, t);
        check(r.ask("overworld", t + 1000, 0, 0) == null, "a chunk that only just appeared is not asked about yet");
        t += Reconciler.STABLE_MS;
        check(("{\"pruefen\":{\"d\":\"overworld\",\"c\":[[5,-7,\"" + a + "\",\"\"]]}}").equals(r.ask("overworld", t, 0, 0)), "then it is, with negative coordinates intact");
        check(r.ask("overworld", t + 10, 0, 0) == null, "one question at a time");
        check(r.answer(json("{\"fehlt\":[],\"warte\":[]}"), t).isEmpty() && !r.uploading(), "the map has it: nothing is sent");
        t += 60_000;
        check(r.ask("overworld", t, 0, 0) == null, "and it is not asked about again while it looks the same");

        r.seen(one, b, t);
        t += Reconciler.STABLE_MS;
        String question = r.ask("overworld", t, 0, 0);
        check(question != null && question.contains("[5,-7,\"" + b + "\",\"" + a + "\"]"), "after a change it is asked with what was known before");
        check(r.answer(json("{\"fehlt\":[[5,-7]],\"warte\":[]}"), t).equals(List.of(one)), "a chunk the map lacks is wanted");
        check(r.wanted(one) && r.look(one) != null && !r.wanted(two), "with its picture");
        check(r.ask("overworld", t + 20_000, 0, 0) == null, "nothing is asked during an upload");
        check(("{\"fertig\":{\"d\":\"overworld\",\"c\":[[5,-7,\"" + b + "\"]]}}").equals(r.finished()) && !r.uploading(), "when all has arrived, the map is told");
        t += 60_000;
        check(r.ask("overworld", t, 0, 0) == null, "and the chunk is settled");

        r.seen(two, c, t);
        t += Reconciler.STABLE_MS;
        check(r.ask("overworld", t, 0, 0) != null && r.answer(json("{\"fehlt\":[],\"warte\":[[-6,8]]}"), t).isEmpty(), "somebody else is already sending it: nothing to do");
        check(r.ask("overworld", t + 10_000, 0, 0) == null && r.ask("overworld", t + 31_000, 0, 0) != null, "it is asked about again later");
        t += 31_000;
        r.detach(two);
        check(r.answer(json("{\"fehlt\":[[-6,8]],\"warte\":[]}"), t).equals(List.of(two)) && r.look(two) != null, "a chunk that was unloaded meanwhile is still sent");
        r.finished();
        r.detach(one);
        check(r.waiting() == 0 && !r.watched(one) && !r.watched(two), "what the map has is forgotten with the chunk");

        r.seen(two, c, t);
        t += 60_000;
        check(r.ask("overworld", t, 0, 0) != null && r.answer(json("{\"spaeter\":true}"), t).isEmpty(), "told to come back later");
        check(r.ask("overworld", t + 1000, 0, 0) == null && r.ask("overworld", t + 6000, 0, 0) != null, "it comes back later");
        t += 6000;
        check(r.ask("overworld", t + 31_000, 0, 0) != null, "a question that is never answered is asked again");
        t += 31_000;
        r.answer(json("{\"fehlt\":[[-6,8]],\"warte\":[]}"), t);
        r.failed(t);
        check(!r.uploading() && r.ask("overworld", t + 5000, 0, 0) == null && r.ask("overworld", t + 31_000, 0, 0) != null, "a refused upload is not reported as done and is tried again");

        r.clear();
        r.seen(one, b, t);
        t += 60_000;
        check(r.ask("overworld", t, 0, 0).contains("[5,-7,\"" + b + "\",\"\"]"), "after a new connection nothing counts as known");

        Reconciler p = new Reconciler();
        long near = Reconciler.key(1, 1), far = Reconciler.key(9, 9), more = Reconciler.key(2, 2);
        long u = 1_000_000;
        p.seen(far, a, u);
        p.seen(near, b, u);
        u += Reconciler.STABLE_MS;
        String q = p.ask("overworld", u, 0, 0);
        check(q != null && q.indexOf("[1,1,") < q.indexOf("[9,9,"), "the chunks nearest to the player are asked about first");
        p.answer(json("{\"fehlt\":[[1,1],[9,9]],\"warte\":[]}"), u);
        p.seen(more, c, u);
        u += Reconciler.STABLE_MS;
        q = p.ask("overworld", u, 0, 0);
        check(q != null && q.contains("[2,2,") && !q.contains("[1,1,"), "the next question is asked while the last chunks are still on their way");
        p.answer(json("{\"fehlt\":[],\"warte\":[]}"), u);
        String told = p.finished(List.of(near));
        check(told != null && told.contains("[1,1,") && p.inFlight().equals(List.of(far)), "chunks are reported one by one as they arrive");
        check(p.finished(List.of(near)) == null, "and not twice");
        p.detach(far);
        check(p.inFlight().equals(List.of(far)), "a chunk that was unloaded still counts as on its way");
        p.drop(far);
        check(p.inFlight().isEmpty(), "unless it cannot be sent");

        Reconciler m = new Reconciler();
        long v = 1_000_000;
        m.room(35);
        for (int i = 0; i < 300; i++) m.seen(Reconciler.key(300 - i, 0), a, v);
        v += Reconciler.STABLE_MS;
        var first = json(m.ask("overworld", v, 0, 0)).getAsJsonObject("pruefen").getAsJsonArray("c");
        check(first.size() == 35 && first.get(0).getAsJsonArray().get(0).getAsInt() == 1 && first.get(34).getAsJsonArray().get(0).getAsInt() == 35
                && first.get(0).getAsJsonArray().size() == 4, "only as many as can be on their way, the nearest ones in order");
        StringBuilder all = new StringBuilder();
        for (int i = 1; i <= 35; i++) all.append(i == 1 ? "" : ",").append('[').append(i).append(",0]");
        m.answer(json("{\"fehlt\":[" + all + "],\"warte\":[]}"), v);
        v += 60_000;
        check(m.ask("overworld", v, 0, 0) == null, "with all of them on their way nothing more is taken");
        m.finished(m.inFlight());
        m.ages(true);
        first = json(m.ask("overworld", v, 300, 0)).getAsJsonObject("pruefen").getAsJsonArray("c");
        check(first.get(0).getAsJsonArray().get(0).getAsInt() == 300 && first.get(0).getAsJsonArray().get(4).getAsLong() == 63,
                "then what is near now comes first, with the age of its picture");
        m.answer(json("{\"fehlt\":[],\"warte\":[]}"), v);
        v += Reconciler.ASK_EVERY_MS;
        check(json(m.ask("overworld", v, 0, 0)).getAsJsonObject("pruefen").getAsJsonArray("c").size() == Reconciler.BATCH,
                "where the map has it all, more is asked about at once");
    }

    private static void flownPast() throws IOException {
        System.out.println("chunks that were only flown past");
        Tex stone = new Tex("minecraft:stone", Tex.OPAQUE, 0x7D7D7D);
        Tex water = new Tex("minecraft:water", Tex.WATER, 0x3F76E4);
        Column[] columns = new Column[Look.COLUMNS];
        columns[0] = item("overworld", 0, 0, water, stone, -12).column();
        columns[17] = item("overworld", 1, 1, null, stone, 90).column();
        byte[] look = Look.pack(columns);
        List<Outbox.Item> back = Look.unpack(look, null, "overworld", -1, 2, 5);
        check(back.size() == 2 && back.get(0).x() == -16 && back.get(0).z() == 32 && back.get(1).x() == -15 && back.get(1).z() == 33
                && back.get(0).background() && back.get(0).column().textures()[0].equals(water) && back.get(0).column().textures()[1] == null
                && back.get(0).column().heights()[2] == -12 && back.get(0).column().colors()[2] == 0xABCDEF, "the picture of a chunk comes back as it was");

        String a = "1".repeat(16), b = "2".repeat(16);
        Reconciler r = new Reconciler();
        long one = Reconciler.key(3, 4);
        long t = 100_000;
        r.seen(one, a, t, () -> look);
        r.changed(one, 17);
        r.detach(one);
        check(r.waiting() == 1, "unloaded at once, it still waits");
        check(Look.unpack(look, r.skip(one), "overworld", 3, 4, t).size() == 1, "without the column that went out live since");

        Path file = Files.createTempFile("stock", ".bin");
        try {
            Stock.save(file, "Island|63", Map.of("overworld", r.kept()));
            check(Stock.load(file, "Other|63", t).isEmpty(), "not for another world");
            check(Stock.load(file, "Island|63", t + Reconciler.MAX_AGE_MS + 1).values().stream().allMatch(List::isEmpty), "not when it is too old to be true");
            Reconciler next = new Reconciler();
            Stock.load(file, "Island|63", t + 3_600_000L).get("overworld").forEach(next::restore);
            long later = t + 3_600_000L;
            String question = next.ask("overworld", later, 0, 0);
            check(question != null && question.contains("[3,4,\"" + a + "\",\"\"]"), "and it is asked about after a game start");
            next.answer(json("{\"fehlt\":[[3,4]],\"warte\":[]}"), later);
            check(Arrays.equals(next.look(one), look) && next.skip(one) != null, "with its picture");
            next.finished();
            check(next.waiting() == 0 && next.kept().isEmpty(), "until the map has it");
            Stock.save(file, "Island|63", Map.of("overworld", next.kept()));
            check(!Files.exists(file), "nothing waiting: no file");
        } finally {
            Files.deleteIfExists(file);
        }

        r.seen(one, b, t, () -> look);
        check(r.watched(one) && r.skip(one) == null, "seen again, the new look counts");
        r.reconnect();
        check(r.waiting() == 1, "a new connection keeps the pictures");
    }

    private static void pace() {
        System.out.println("pace of the parts");
        Pace pace = new Pace();
        long t = 1_000_000;
        int sent = 0;
        // Somebody building without a break for a minute: as much as the server takes, and never more.
        double server = 10;
        long at = t, longest = 0, last = t;
        boolean refused = false;
        for (long now = t; now < t + 60_000; now += 50) {
            if (!pace.ready(now)) continue;
            server = Math.min(10, server + (now - at) / 1000.0);
            at = now;
            if (server < 1) refused = true;
            server -= 1;
            pace.used(now, false);
            longest = Math.max(longest, now - last);
            last = now;
            sent++;
        }
        check(!refused, "a part is never one too many for the server");
        check(sent >= 40 && longest <= Pace.SLOW_GAP_MS + 50, "and none waits longer than a moment (" + sent + " parts, longest gap " + longest + " ms)");
        Pace p = new Pace();
        for (int i = 0; i <= Pace.BURST - Pace.RESERVE; i++) p.used(t, false);
        check(p.ready(t + Pace.SLOW_GAP_MS) && !p.background(t + Pace.SLOW_GAP_MS), "the last parts in reserve are not for the surroundings");
        check(p.background(t + 4 * Pace.REFILL_MS), "which go again once the reserve is full");
        p.used(t + 4 * Pace.REFILL_MS, true);
        check(!p.background(t + 4 * Pace.REFILL_MS + 500), "but not in every part");
        p.refused(t + 10_000);
        check(!p.ready(t + 10_500), "after \"too often\" it starts from nothing");
    }

    private static Outbox.Item aged(int x, long noticedAt, boolean background) {
        Outbox.Item live = item("overworld", x, 0, null, null, 0);
        return new Outbox.Item("overworld", x, 0, live.column(), noticedAt, background);
    }

    private static void limits() {
        System.out.println("limits");
        Outbox box = new Outbox();
        box.offer(background(1, 0));
        box.offer(item("overworld", 2, 0, null, null, 0));
        check(box.ready(1000, 100, false).size() == 1 && box.ready(1000, 100, true).size() == 2, "the background lane can be left out of a part");
        Outbox old = new Outbox();
        long now = 10_000_000;
        old.offer(aged(1, now - Backlog.MAX_AGE_MS - 1, false));
        old.offer(aged(2, now - Backlog.MAX_AGE_MS - 1, true));
        old.offer(aged(3, now, false));
        check(old.ready(now, 100).size() == 1 && old.size() == 1 && old.lost() == 2, "what was seen too long ago is given up, and counted");
        Outbox full = new Outbox();
        for (int i = 0; i < Outbox.LIMIT; i++) full.offer(background(i, 0));
        check(full.lost() == 0, "a full outbox has given up nothing yet");
        full.offer(background(-1, 0));
        check(full.lost() == 1, "a column that does not fit is counted");
        full.offer(item("overworld", -2, 0, null, null, 0));
        check(full.lost() == 2, "so is one that had to make room");

        Reconciler r = new Reconciler();
        long t = 100_000;
        StringBuilder wanted = new StringBuilder();
        for (int i = 0; i < 160; i++) r.seen(Reconciler.key(i, 0), "a".repeat(16), t);
        t += Reconciler.STABLE_MS;
        for (int round = 0; round < 2; round++) {
            String question = r.ask("overworld", t, 0, 0);
            JsonObject body = json(question).getAsJsonObject("pruefen");
            wanted.setLength(0);
            for (var row : body.getAsJsonArray("c")) wanted.append(wanted.isEmpty() ? "" : ",").append('[').append(row.getAsJsonArray().get(0).getAsInt()).append(",0]");
            r.answer(json("{\"fehlt\":[" + wanted + "],\"warte\":[]}"), t);
            t += Reconciler.ASK_EVERY_MS;
        }
        check(r.inFlight().size() == 160, "160 chunks on their way");
        r.seen(Reconciler.key(500, 0), "a".repeat(16), t);
        t += Reconciler.STABLE_MS;
        check(r.ask("overworld", t, 0, 0) != null, "and the next one is asked about all the same");
        r.answer(json("{\"fehlt\":[],\"warte\":[]}"), t);
        String told = r.finished(r.inFlight());
        check(json(told).getAsJsonObject("fertig").getAsJsonArray("c").size() == Reconciler.PER_MESSAGE && r.inFlight().size() == 160 - Reconciler.PER_MESSAGE,
                "one message never names more chunks than the server takes");
        check(json(r.finished(r.inFlight())).getAsJsonObject("fertig").getAsJsonArray("c").size() == 32 && !r.uploading(), "the rest follows");

        String memory = Worlds.memory("example.net", "63|-64|384|0,0");
        check("63|-64|384|0,0".equals(Worlds.remembered(memory, "example.net", 0, 0)), "joined in the Nether: the world you were in last");
        check(Worlds.remembered(memory, "other.net", 0, 0) == null && Worlds.remembered(memory, "example.net", 8, 8) == null
                && Worlds.remembered("", "example.net", 0, 0) == null && Worlds.remembered(memory, null, 0, 0) == null, "not on another server or with another spawn point");
    }

    /** A map server on this computer that does just enough of the protocol: it answers the key and the certificate, and never a part. */
    private static final class FakeServer implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        final CountDownLatch part = new CountDownLatch(1);
        final AtomicInteger connections = new AtomicInteger();
        /** Was der Server sagt: zum Ausweis, und (wenn gesetzt) sobald ein Teil ankommt. */
        volatile String welcome = "{\"ok\":true}", onPart;
        final java.util.concurrent.atomic.AtomicInteger places = new java.util.concurrent.atomic.AtomicInteger();
        /** Everything the mod said, and whether this is a map server that knows protocol 3 only. */
        final List<String> said = new CopyOnWriteArrayList<>();
        volatile boolean old;

        FakeServer(boolean refuse) throws IOException {
            Thread thread = new Thread(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket socket = server.accept();
                        connections.incrementAndGet();
                        new Thread(() -> serve(socket, refuse)).start();
                    } catch (IOException e) {
                        return;
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        Line line() {
            return Line.parse("http://127.0.0.1:" + server.getLocalPort() + "/probe/#key");
        }

        private void serve(Socket socket, boolean refuse) {
            try (socket) {
                DataInputStream in = new DataInputStream(socket.getInputStream());
                OutputStream out = socket.getOutputStream();
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) head.append((char) in.readUnsignedByte());
                String key = head.toString().lines().filter(l -> l.toLowerCase(Locale.ROOT).startsWith("sec-websocket-key:")).findFirst().orElseThrow().substring(18).trim();
                String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
                out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                int texts = 0;
                while (true) {
                    int kind = in.readUnsignedByte() & 15;
                    int second = in.readUnsignedByte();
                    long length = second & 127;
                    if (length == 126) length = in.readUnsignedShort();
                    else if (length == 127) length = in.readLong();
                    byte[] mask = in.readNBytes(4), body = in.readNBytes((int) length);
                    for (int i = 0; i < body.length; i++) body[i] ^= mask[i & 3];
                    if (kind == 8) return;
                    if (kind == 2) {
                        part.countDown();
                        if (onPart != null) send(out, 1, onPart.getBytes(StandardCharsets.UTF_8));
                    }
                    if (kind != 1) continue;
                    texts++;
                    String text = new String(body, StandardCharsets.UTF_8);
                    said.add(text);
                    if (texts == 1 && old && text.contains("\"p\":4")) {
                        byte[] reason = "Protokoll: server".getBytes(StandardCharsets.US_ASCII);
                        send(out, 8, ByteBuffer.allocate(2 + reason.length).putShort((short) 4005).put(reason).array());
                    } else if (texts == 1) send(out, 1, ("{\"zufall\":\"" + "ab".repeat(32) + "\"}").getBytes(StandardCharsets.UTF_8));
                    else if (texts == 2 && refuse) {
                        byte[] reason = "Ausweis ungueltig: format".getBytes(StandardCharsets.US_ASCII);
                        send(out, 8, ByteBuffer.allocate(2 + reason.length).putShort((short) 4002).put(reason).array());
                    } else if (texts == 2) send(out, 1, welcome.getBytes(StandardCharsets.UTF_8));
                    else if (text.startsWith("{\"objekt\":")) {
                        int id = JsonParser.parseString(text).getAsJsonObject().getAsJsonObject("objekt").get("id").getAsInt();
                        send(out, 1, ("{\"objektAntwort\":{\"id\":" + id + ",\"ok\":true}}").getBytes(StandardCharsets.UTF_8));
                    } else places.incrementAndGet();
                }
            } catch (Exception e) {
                // the client hung up
            }
        }

        private static void send(OutputStream out, int kind, byte[] payload) throws IOException {
            out.write(0x80 | kind);
            if (payload.length < 126) out.write(payload.length);
            else {
                out.write(126);
                out.write(payload.length >> 8);
                out.write(payload.length & 255);
            }
            out.write(payload);
            out.flush();
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }

    private static void connection() throws Exception {
        System.out.println("the connection");
        Supplier<Identity> who = () -> new Identity(UUID.fromString("01234567-89ab-cdef-0123-456789abcdef"), "Steve", null);
        List<Sender.State> states = new CopyOnWriteArrayList<>();
        Sender.Listener listener = new Sender.Listener() {
            @Override
            public void state(Sender.State state, String detail) {
                states.add(state);
            }

            @Override
            public void sent(int columns, long millis) {}
        };
        try (FakeServer server = new FakeServer(false)) {
            Outbox box = new Outbox();
            long now = System.currentTimeMillis();
            for (int i = 0; i < 100; i++) box.offer(aged(i, now, false));
            Sender sender = new Sender(server.line(), "test", "w", box, who, listener).start();
            check(server.part.await(10, TimeUnit.SECONDS) && box.size() == 0, "a part is on its way");
            sender.close(2000);
            check(box.size() == 100, "closing hands the part that was on its way back to the outbox");
        }
        try (FakeServer server = new FakeServer(false)) {
            server.welcome = "{\"ok\":true,\"orte\":true}";
            server.onPart = "{\"ortTakt\":600}";
            Outbox box = new Outbox();
            long now = System.currentTimeMillis();
            for (int i = 0; i < 10; i++) box.offer(aged(i, now, false));
            Sender sender = new Sender(server.line(), "test", "w", box, who, listener).start();
            for (int i = 0; i < 200 && sender.placeMs() != 600; i++) Thread.sleep(50);
            check(sender.placeMs() == 600 && sender.refused() == 0, "the map server sets the pace of positions, the part stays on its way");
            sender.place("overworld", 1.5, -2.5, false);
            for (int i = 0; i < 100 && server.places.get() == 0; i++) Thread.sleep(50);
            check(server.places.get() >= 1, "the position goes out");
            sender.close(2000);
            check(box.size() == 10, "and the part is kept");
        }
        states.clear();
        List<Sender.Welcome> welcomes = new CopyOnWriteArrayList<>();
        Sender.Listener both = new Sender.Listener() {
            @Override
            public void state(Sender.State state, String detail) {
                states.add(state);
            }

            @Override
            public void sent(int columns, long millis) {}

            @Override
            public void welcome(Sender.Welcome welcome) {
                if (welcome != null) welcomes.add(welcome);
            }
        };
        try (FakeServer server = new FakeServer(false)) {
            server.old = true;
            Sender sender = new Sender(server.line(), "test", "w", new Outbox(), who, both).start();
            for (int i = 0; i < 200 && !states.contains(Sender.State.CONNECTED); i++) Thread.sleep(50);
            check(states.contains(Sender.State.CONNECTED) && !states.contains(Sender.State.SERVER_TOO_OLD) && server.connections.get() == 2,
                    "an older map server is spoken to with protocol 3");
            check(server.said.get(1).contains("\"p\":3") && !server.said.get(2).contains("positionen") && sender.extended() == 0
                    && welcomes.isEmpty() && sender.token() == null, "and gets nothing of protocol 4");
            check(!sender.object(new JsonObject()).join().get("ok").getAsBoolean(), "an object request is answered with no at once");
            sender.close(2000);
        }
        try (FakeServer server = new FakeServer(false)) {
            server.welcome = "{\"ok\":true,\"objektformat\":1,\"geschuetzteErkundung\":true,\"welt\":1,\"rolle\":\"mitglied\",\"sperrzonen\":[],"
                    + "\"mitglieder\":{\"token\":\"abc\",\"bis\":\"2099-01-01T00:00:00.000Z\"},\"postfach\":{\"ungelesen\":2}}";
            Sender sender = new Sender(server.line(), "test", "w", new Outbox(), who, both).start();
            for (int i = 0; i < 200 && sender.extended() == 0; i++) Thread.sleep(50);
            check(sender.extended() != 0 && welcomes.size() == 1 && welcomes.get(0).everywhere() && welcomes.get(0).world() == 1
                    && welcomes.get(0).unread() == 2 && "abc".equals(sender.token().token()), "the welcome of protocol 4 is read");
            check(server.said.get(1).contains("\"positionen\":true"), "the sign-in says whether the position is shown");
            sender.positions(false);
            JsonObject answer = sender.object(new JsonObject()).get(5, TimeUnit.SECONDS);
            check(answer.get("ok").getAsBoolean() && server.said.contains("{\"positionen\":false}"), "switch and object requests go out, the answer comes back");
            JsonObject last = new JsonObject();
            last.addProperty("typ", "trace");
            sender.farewell(last);
            sender.close(3000);
            for (int i = 0; i < 100 && !server.said.get(server.said.size() - 1).contains("trace"); i++) Thread.sleep(20);
            check(server.said.get(server.said.size() - 1).contains("trace"), "the last message goes out before closing");
        }
        states.clear();
        Sender.laterPauseMs = 100;
        try (FakeServer server = new FakeServer(true)) {
            Sender sender = new Sender(server.line(), "test", "w", new Outbox(), who, listener).start();
            for (int i = 0; i < 200 && server.connections.get() < 2; i++) Thread.sleep(50);
            check(states.contains(Sender.State.NO_CERTIFICATE) && server.connections.get() >= 2, "without a certificate it is said, and tried again");
            sender.close(2000);
        } finally {
            Sender.laterPauseMs = 30_000;
        }
    }

    private static void members() {
        System.out.println("members");
        Worlds.World here = new Worlds.World("W", "w", List.of(), List.of(new Worlds.Area("A", "overworld", 0, 0, 255, 255)));
        check(here.widened(false, List.of()) == here, "without anything from the map server the world is as it is");
        MapObjects objects = new MapObjects();
        objects.zones(JsonParser.parseString("[{\"id\":\"z1\",\"typ\":\"zone\",\"welt\":1,\"dimension\":\"overworld\",\"daten\":{\"x1\":30,\"z1\":5,\"x2\":20,\"z2\":5,\"aktiv\":true}},"
                + "{\"id\":\"z2\",\"typ\":\"zone\",\"welt\":2,\"dimension\":\"overworld\",\"daten\":{\"x1\":0,\"z1\":0,\"x2\":1,\"z2\":1,\"aktiv\":true}}]").getAsJsonArray());
        List<Worlds.Area> locked = objects.locked(1);
        check(locked.size() == 1 && locked.get(0).x1() == 16 && locked.get(0).x2() == 31 && locked.get(0).z1() == 0 && locked.get(0).z2() == 15,
                "lock zones of this world, as whole chunks");
        Worlds.World wide = here.widened(true, locked);
        check(wide.areaAt("overworld", 20, 3) == null && !wide.touchesChunk("overworld", 1, 0), "nothing is looked at inside a lock zone");
        check(wide.areaAt("overworld", 5, 3) != null && wide.areaAt("overworld", 100_000, -100_000) != null && wide.areaAt("nether", 5, 3) != null
                && here.areaAt("overworld", 100_000, 0) == null, "for members also outside the areas");
        JsonObject page = JsonParser.parseString("{\"ok\":true,\"neuLaden\":false,\"aenderung\":7,\"weiter\":3,\"objekte\":[{\"id\":\"d1\",\"typ\":\"death\"}],\"geloescht\":[]}").getAsJsonObject();
        check(objects.page(page, true) == 3L && objects.of("death").size() == 1 && !objects.request(null).has("ab"), "objects come page by page");
        page.remove("weiter");
        check(objects.page(page, false) == null && objects.request(null).get("ab").getAsLong() == 7, "afterwards only what changed is asked for");
        objects.event(JsonParser.parseString("{\"objektId\":\"d1\",\"typ\":\"death\",\"geloescht\":true}").getAsJsonObject());
        check(objects.of("death").isEmpty(), "a removed object is gone");
        objects.event(JsonParser.parseString("{\"objektId\":\"s1\",\"rev\":1,\"objekt\":{\"id\":\"s1\",\"typ\":\"drawing\",\"rev\":1,\"daten\":{\"punkte\":[[1,1]]}}}").getAsJsonObject());
        JsonObject more = JsonParser.parseString("{\"objektId\":\"s1\",\"rev\":2,\"anhang\":{\"punkte\":[[2,2],[3,3]]}}").getAsJsonObject();
        objects.event(more);
        objects.event(more);
        check(objects.of("drawing").get(0).getAsJsonObject("daten").getAsJsonArray("punkte").size() == 3, "a stroke that is being drawn grows, once");

        Trail trail = new Trail();
        trail.connected(1);
        for (int i = 0; i < 250; i++) trail.add(new JsonObject());
        JsonObject bundle = trail.bundle(false);
        check(bundle.getAsJsonObject("daten").get("folge").getAsInt() == 1 && bundle.getAsJsonObject("daten").getAsJsonArray("eintraege").size() == 200,
                "the history goes out in bundles");
        trail.done(bundle, 1);
        check(trail.size() == 50 && trail.bundle(true).getAsJsonObject("daten").get("folge").getAsInt() == 201, "numbered on from where it was");
        trail.connected(2);
        trail.done(bundle, 1);
        check(trail.size() == 50 && trail.bundle(false).getAsJsonObject("daten").get("folge").getAsInt() == 1, "a new connection starts counting again");
    }

    private static void pictures() throws IOException {
        System.out.println("pictures");
        int[] argb = new int[16 * 16];
        Arrays.fill(argb, 0xFF3366CC);
        Pictures.Square back = Pictures.read(Pictures.png(argb, 16));
        check(back != null && back.size() == Pictures.CELL && back.argb()[0] == 0xFF3366CC && back.argb()[back.argb().length - 1] == 0xFF3366CC, "a texture becomes 32 x 32");
    }
}
