package io.github.josuam.highresmap.search;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.josuam.highresmap.feature.Cached;
import io.github.josuam.highresmap.MapBridge;
import io.github.josuam.highresmap.BiomeLayer;
import io.github.josuam.highresmap.biome.Biomes;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.Icons;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.share.Manage;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.PlayerSearch;
import io.github.josuam.highresmap.share.ShareClient;
import io.github.josuam.highresmap.share.core.PlayerHits;
import io.github.josuam.highresmap.waypoints.Points;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Die Suche unten links auf der Karte, wie auf karte.cc-insel.de: Spieler, Orte, Wegpunkte und Biome. Spieler mit einer Base (ein
 * Wegpunkt mit ihrem Namen im öffentlichen Set „S26“) führen direkt dorthin, ihr Profil bleibt daneben. Bei Spielern steht
 * immer, wann sie zuletzt da waren.
 */
public final class MapSearch {
    /** Das Eingabefeld, sein Kasten und die Trefferliste. */
    public static final int LEFT = 6, BOTTOM = 6, WIDTH = 150, BOX = 20, LIST = 230;
    /** Darüber steht die Ebenenwahl. */
    private static final int TOP = 30;
    private static final int ROW = 20, PLAYERS = 6, PLACES = 6, BIOMES = 4;
    private static final long SETTLE_MS = 400;
    private static final String T = "hrmp_admin.search.";
    private static final String BASE_SET = "S26";

    /** Die Karte, soweit die Suche sie braucht. */
    public interface Surface {
        Screen screen();

        /** Die Mitte auf diesen Block dieser Server-Dimension ({@code overworld}, {@code nether}, {@code end}). */
        void jumpTo(String dimension, int x, int z);

        int width();

        int height();

        /** Der Block in der Mitte der Karte. */
        int[] middle();
    }

    public record Row(String name, String uuid, String tag, int color, boolean online, boolean ours, boolean map, String link) {}

    /** Ein Ort: Wegpunkt oder eigenes Gebiet. */
    public record Place(String title, String symbol, Map<String, Points.Pos> positions) {}

    private enum Kind { HEADING, NOTHING, PLAYER, UNKNOWN, PLACE }

    /** Eine Zeile der Trefferliste. */
    private record Line(Kind kind, String words, Row player, Place place) {}

    private static final Cached<Map<String, Place>> BASES = new Cached<>();
    private static final Cached<List<Points.Point>> POINTS = new Cached<>();

    private static final Map<String, String> LOOKED_UP = new HashMap<>();
    private static String wanted;

    private final Surface map;
    private EditBox box;
    private boolean shown = true;
    private String query = "", typed = "", jumped = "";
    private long typedAt;
    private PlayerHits server;
    private volatile List<Biomes.Hit> biomes = List.of();
    private String biomesFor = "";
    private List<JsonObject> people;
    private boolean loading, looking;
    /** Die Zeilen, wie sie gerade dastehen: Zeichnen und Klicken fragen dieselben, neu gerechnet wird nicht in jedem Bild. */
    private List<Line> lines = List.of();
    private String linesFor = "";
    private long linesAt;

    public MapSearch(Surface map) {
        this.map = map;
    }

    /** {@code /map player <Name>}: die Karte öffnet mit diesem Suchwort. */
    public static void ask(String name) {
        wanted = name;
    }

    /** Baut das Feld; beim Neuaufbau bleibt der Text. */
    public EditBox build(Font font) {
        boolean focused = box != null && box.isFocused();
        box = new EditBox(font, LEFT + 20, map.height() - BOTTOM - BOX + 6, WIDTH - 24, 12, Component.translatable(T + "hint"));
        box.setBordered(false);
        box.setMaxLength(40);
        if (wanted != null) {
            query = wanted;
            wanted = null;
        }
        box.setValue(query);
        box.setHint(Component.translatable(T + "hint"));
        box.setResponder(t -> query = t);
        box.setFocused(focused);
        box.setVisible(shown);
        return box;
    }

    public EditBox field() {
        return box;
    }

    public void setVisible(boolean visible) {
        shown = visible;
        if (box != null) box.setVisible(visible);
    }

    public String query() {
        return query;
    }

    public void clear() {
        query = "";
        if (box != null) box.setValue("");
    }

    // ----- Daten --------------------------------------------------------------------------------------------------------

    public void tick() {
        String q = query.strip().toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        if (!q.equals(typed)) {
            typed = q;
            typedAt = now;
            server = null;
            jumped = "";
        }
        if (q.isEmpty()) return;
        load();
        if (now - typedAt < SETTLE_MS) return;
        server = PlayerSearch.find(q);
        LastSeen.find(q);
        if (!q.equals(biomesFor)) searchBiomes(q);
        List<Row> rows = players();
        // Für die sichtbaren Treffer ohne Angabe fragt die Mod einzeln nach (gemerkt, je Name einmal).
        for (Row row : rows.subList(0, Math.min(PLAYERS, rows.size()))) {
            if (!row.online() && LastSeen.of(row.name()) == null) LastSeen.find(row.name());
        }
        // Genau der Name getippt und eine Base: die Kamera springt gleich dorthin (einmal je Suchwort).
        if (!q.equals(jumped)) {
            Place base = base(q);
            if (base != null) {
                jumped = q;
                jump(base);
            }
        }
    }

    /** Die nächsten Stellen der passenden Biome, von der Mitte der Karte aus; liest nebenbei, auch ohne Verbindung. */
    private void searchBiomes(String q) {
        biomesFor = q;
        biomes = List.of();
        String dimension = BiomeLayer.dimensionOf(HighResMapClient.viewedLayer());
        if (q.length() < 2 || dimension == null) return;
        int[] middle = map.middle();
        CompletableFuture.runAsync(() -> {
            List<Biomes.Hit> found = Biomes.find(dimension, biome -> biome.contains(q)
                    || BiomeLayer.name(biome).toLowerCase(Locale.ROOT).contains(q), middle[0], middle[1], BIOMES);
            Minecraft.getInstance().execute(() -> { if (q.equals(biomesFor)) biomes = found; });
        });
    }

    /** Die gefundenen Biome als Orte in der gezeigten Dimension. */
    public List<Place> biomes() {
        String dimension = BiomeLayer.dimensionOf(HighResMapClient.viewedLayer());
        if (dimension == null || !query.strip().toLowerCase(Locale.ROOT).equals(biomesFor)) return List.of();
        return biomes.stream().map(hit -> new Place(BiomeLayer.name(hit.biome()) + "  " + hit.x() + " " + hit.z(), "waypoint",
                Map.of(dimension, new Points.Pos(hit.x(), null, hit.z())))).toList();
    }

    private void load() {
        if (people != null || loading) return;
        var asking = ShareClient.people();
        if (asking == null) return;
        loading = true;
        asking.whenComplete((answer, error) -> Minecraft.getInstance().execute(() -> {
            loading = false;
            List<JsonObject> list = new ArrayList<>();
            if (answer != null && answer.has("personen")) for (JsonElement e : answer.getAsJsonArray("personen")) list.add(e.getAsJsonObject());
            people = list;
        }));
    }

    /** Die passenden Spieler: erst die, deren Name so beginnt, davon zuerst die der Karte. */
    public List<Row> players() {
        String q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return List.of();
        Map<String, PlayerHits.Hit> hits = new LinkedHashMap<>();
        if (q.equals(typed)) for (PlayerHits.Hit hit : PlayerSearch.hits(server)) hits.put(hit.name().toLowerCase(Locale.ROOT), hit);
        Map<String, Row> rows = new LinkedHashMap<>();
        if (people != null) {
            for (JsonObject p : people) {
                String key = text(p, "name").toLowerCase(Locale.ROOT);
                if (!key.contains(q)) continue;
                PlayerHits.Hit hit = hits.remove(key);
                rows.put(key, new Row(text(p, "name"), text(p, "uuid"), hit == null ? "" : hit.tag(), hit == null ? 0xFFFFFFFF : hit.color(),
                        flag(p, "online") || inGame(key), flag(p, "clan"), true, hit == null ? "" : hit.link()));
            }
        }
        for (PlayerHits.Hit hit : hits.values()) {
            String key = hit.name().toLowerCase(Locale.ROOT);
            rows.put(key, new Row(hit.name(), hit.uuid(), hit.tag(), hit.color(), inGame(key), false, false, hit.link()));
        }
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null) {
            for (var info : connection.getOnlinePlayers()) {
                String name = info.getProfile().name(), key = name.toLowerCase(Locale.ROOT);
                if (key.contains(q) && !rows.containsKey(key)) {
                    rows.put(key, new Row(name, info.getProfile().id().toString().replace("-", ""), "", 0xFFFFFFFF, true, false, false, ""));
                }
            }
        }
        if (q.equals(typed)) {
            for (LastSeen.Player p : LastSeen.find(q)) {
                String key = p.name().toLowerCase(Locale.ROOT);
                if (key.contains(q) && !rows.containsKey(key)) {
                    rows.put(key, new Row(p.name(), p.uuid(), "", 0xFFFFFFFF, false, false, false, ""));
                }
            }
        }
        List<Row> list = new ArrayList<>(rows.values());
        list.sort(Comparator.comparing((Row r) -> !r.name().toLowerCase(Locale.ROOT).startsWith(q)).thenComparing(r -> !r.map())
                .thenComparing(r -> r.name().toLowerCase(Locale.ROOT)));
        return list;
    }

    private static boolean inGame(String name) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null) return false;
        for (var info : connection.getOnlinePlayers()) if (info.getProfile().name().equalsIgnoreCase(name)) return true;
        return false;
    }

    private static List<Points.Group> groups() {
        return Points.groups(Members.objects().of("waypoint_set"), Members.world());
    }

    /** Die Base dieser Person: ein Wegpunkt mit ihrem Namen im öffentlichen Set „S26“. */
    private static Place base(String name) {
        return BASES.get(() -> {
            List<Points.Group> own = groups().stream()
                    .filter(g -> g.name().equalsIgnoreCase(BASE_SET) && "oeffentlich".equals(g.visibility())).toList();
            Map<String, Place> bases = new HashMap<>();
            for (Points.Point p : Points.points(Members.objects().of("waypoint"), own)) {
                bases.putIfAbsent(p.title().strip().toLowerCase(Locale.ROOT), new Place(p.title(), "waypoint", p.all()));
            }
            return bases;
        }, Members.objects().revision(), Members.world()).get(name.toLowerCase(Locale.ROOT));
    }

    private static List<Points.Point> points() {
        return POINTS.get(() -> Points.points(Members.objects().of("waypoint"), groups()), Members.objects().revision(), Members.world());
    }

    /** Wegpunkte und eigene Gebiete, deren Name passt. */
    public List<Place> places() {
        String q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return List.of();
        List<Place> places = new ArrayList<>();
        for (Points.Point p : points()) {
            if (p.title().toLowerCase(Locale.ROOT).contains(q)) places.add(new Place(p.title(), "waypoint", p.all()));
        }
        String world = HighResMapClient.worldKey();
        synchronized (Settings.class) {
            for (Settings.Preset p : Settings.presets) {
                if (!p.in(world) || !p.name().toLowerCase(Locale.ROOT).contains(q)) continue;
                String dimension = Points.dimensionOf(p.layer());
                if (dimension == null) continue;
                places.add(new Place(p.name(), "area", Map.of(dimension,
                        new Points.Pos((p.x1() + p.x2()) / 2, null, (p.z1() + p.z2()) / 2))));
            }
        }
        places.sort(Comparator.comparing((Place p) -> !p.title().toLowerCase(Locale.ROOT).startsWith(q)));
        return places;
    }

    // ----- Zeichnen ------------------------------------------------------------------------------------------------------

    /** Ob die Trefferliste offen ist. */
    public boolean open() {
        return box != null && shown && !query.isBlank();
    }

    /** Die Zeilen der Liste, höchstens so viele, wie zwischen Ebenenwahl und Suchfeld passen; von jeder Art bleibt etwas stehen. */
    private List<Line> lines() {
        long now = System.currentTimeMillis();
        if (query.equals(linesFor) && now - linesAt < 100) return lines;
        List<Row> players = players();
        List<Place> places = places(), found = biomes();
        boolean unknown = unknownName();
        int[] count = {Math.min(PLAYERS, players.size()), Math.min(PLACES, places.size()), Math.min(BIOMES, found.size())};
        int most = Math.max(1, (map.height() - BOTTOM - BOX - 7 - TOP) / ROW);
        while (rows(count, unknown) > most) {
            int longest = count[0] >= count[1] && count[0] >= count[2] ? 0 : count[1] >= count[2] ? 1 : 2;
            if (count[longest] <= 1) break;
            count[longest]--;
        }
        List<Line> list = new ArrayList<>();
        if (count[0] > 0) list.add(new Line(Kind.HEADING, "players", null, null));
        for (Row row : players.subList(0, count[0])) list.add(new Line(Kind.PLAYER, "", row, null));
        if (unknown) list.add(new Line(Kind.UNKNOWN, "", null, null));
        if (count[1] > 0) list.add(new Line(Kind.HEADING, "points", null, null));
        for (Place place : places.subList(0, count[1])) list.add(new Line(Kind.PLACE, "", null, place));
        if (count[2] > 0) list.add(new Line(Kind.HEADING, "biomes", null, null));
        for (Place place : found.subList(0, count[2])) list.add(new Line(Kind.PLACE, "", null, place));
        if (list.isEmpty()) list.add(new Line(Kind.NOTHING, "nothing", null, null));
        lines = list.size() > most ? List.copyOf(list.subList(0, most)) : list;
        linesFor = query;
        linesAt = now;
        return lines;
    }

    /** So viele Zeilen brauchen diese Treffer mit ihren Überschriften. */
    private static int rows(int[] count, boolean unknown) {
        int rows = unknown ? 1 : 0;
        for (int n : count) rows += n == 0 ? 0 : n + 1;
        return rows;
    }

    private int listTop() {
        return map.height() - BOTTOM - BOX - 3 - lines().size() * ROW - 4;
    }

    public boolean contains(double x, double y) {
        if (box == null || !shown) return false;
        int bottom = map.height() - BOTTOM;
        if (x >= LEFT && x < LEFT + WIDTH && y >= bottom - BOX && y < bottom) return true;
        return open() && x >= LEFT && x < LEFT + LIST && y >= listTop() && y < bottom - BOX - 3;
    }

    /** Hinter dem Feld: halb durchsichtig, deckend bei Maus oder Fokus. */
    public void drawBox(GuiGraphicsExtractor g, int mx, int my) {
        if (box == null || !shown) return;
        int top = map.height() - BOTTOM - BOX;
        boolean active = box.isFocused() || mx >= LEFT && mx < LEFT + WIDTH && my >= top && my < top + BOX;
        g.fill(LEFT, top, LEFT + WIDTH, top + BOX, active ? 0xF4101010 : 0x90101010);
        g.outline(LEFT, top, WIDTH, BOX, active ? 0xFFA0A0A0 : 0x80808080);
        Icons.draw(g, "search", LEFT + 4, top + 4);
    }

    public void drawList(GuiGraphicsExtractor g, Font font, int mx, int my) {
        if (!open()) return;
        List<Line> lines = lines();
        int top = listTop(), y = top + 2;
        GuiStyle.panel(g, LEFT, top, LIST, lines.size() * ROW + 4);
        for (Line line : lines) {
            boolean text = line.kind() == Kind.HEADING || line.kind() == Kind.NOTHING;
            if (!text && hovered(mx, my, y)) g.fill(LEFT + 2, y, LEFT + LIST - 2, y + ROW, 0xFF2A3440);
            switch (line.kind()) {
                case HEADING -> g.text(font, text(T + line.words()), LEFT + 6, y + 8, GuiStyle.MUTED);
                case NOTHING -> g.text(font, text(T + line.words()), LEFT + 8, y + 6, GuiStyle.MUTED);
                case PLAYER -> drawPlayer(g, font, line.player(), y);
                case UNKNOWN -> entry(g, font, "account", lookupWords(), y);
                case PLACE -> entry(g, font, line.place().symbol(), line.place().title(), y);
            }
            y += ROW;
        }
    }

    private static void entry(GuiGraphicsExtractor g, Font font, String symbol, String words, int y) {
        Icons.draw(g, symbol, LEFT + 6, y + 4);
        g.text(font, font.plainSubstrByWidth(words, LIST - 32), LEFT + 24, y + 6, GuiStyle.WHITE);
    }

    private static boolean hovered(int mx, int my, int y) {
        return mx >= LEFT && mx < LEFT + LIST && my >= y && my < y + ROW;
    }

    private void drawPlayer(GuiGraphicsExtractor g, Font font, Row row, int y) {
        MapBridge.head(g, row.name(), LEFT + 6, y + 4, 12);
        if (row.online()) g.fill(LEFT + 15, y + 13, LEFT + 19, y + 17, 0xFF40E060);
        int right = LEFT + LIST - 6;
        if (base(row.name()) != null) {
            // Zwei Zeichen: die Zeile führt zur Base, dieses öffnet das Profil.
            Icons.draw(g, "account", right - 12, y + 4);
            right -= 16;
            Icons.draw(g, "waypoint", right - 12, y + 4);
            right -= 16;
        }
        String seen = seen(row);
        g.text(font, seen, right - font.width(seen), y + 6, row.online() ? GuiStyle.GOOD : GuiStyle.MUTED);
        right -= font.width(seen) + 6;
        String tag = !row.tag().isEmpty() ? row.tag() : row.ours() ? text(T + "clan") : "";
        if (!tag.isEmpty() && right - font.width(tag) > LEFT + 24 + font.width(row.name())) {
            g.text(font, tag, right - font.width(tag), y + 6, row.tag().isEmpty() ? GuiStyle.ACCENT : row.color());
            right -= font.width(tag) + 6;
        }
        g.text(font, font.plainSubstrByWidth(row.name(), right - LEFT - 24), LEFT + 24, y + 6, GuiStyle.WHITE);
    }

    /** „online“, sonst wann zuletzt, sonst nichts. */
    public static String seen(Row row) {
        if (row.online()) return text(T + "online");
        LastSeen.Player p = LastSeen.of(row.name());
        if (p == null || p.lastSeen() == 0) return "";
        var time = Instant.ofEpochMilli(p.lastSeen()).atZone(ZoneId.systemDefault());
        LocalDate day = time.toLocalDate(), today = LocalDate.now();
        String when = day.equals(today) ? time.format(DateTimeFormatter.ofPattern("HH:mm"))
                : day.equals(today.minusDays(1)) ? text(T + "yesterday")
                : time.format(DateTimeFormatter.ofPattern("dd.MM.yy"));
        return Component.translatable(T + "seen", when).getString();
    }

    // ----- Klicken ----------------------------------------------------------------------------------------------------------

    /** Ein Klick in die Trefferliste; {@code true}, wenn er ihr gehört. */
    public boolean click(double x, double y) {
        if (!open() || x < LEFT || x >= LEFT + LIST) return false;
        int top = listTop();
        if (y < top || y >= map.height() - BOTTOM - BOX - 3) return false;
        int index = (int) Math.floor((y - top - 2) / ROW);
        if (index < 0 || index >= lines.size()) return true;
        Line line = lines.get(index);
        if (line.kind() == Kind.HEADING || line.kind() == Kind.NOTHING) return true;
        GuiStyle.clickSound();
        switch (line.kind()) {
            case PLAYER -> {
                // Rechts das Profil-Zeichen, wenn es eine Base gibt.
                if (base(line.player().name()) != null && x >= LEFT + LIST - 20) profile(line.player());
                else choose(line.player());
            }
            case UNKNOWN -> lookup();
            default -> jump(line.place());
        }
        return true;
    }

    /** Die Eingabetaste: der erste Treffer. */
    public void enter() {
        List<Row> players = players();
        if (!players.isEmpty()) choose(players.get(0));
        else if (!places().isEmpty()) jump(places().get(0));
        else if (!biomes().isEmpty()) jump(biomes().get(0));
        else if (unknownName()) lookup();
    }

    private void choose(Row row) {
        Place base = base(row.name());
        if (base != null) jump(base);
        else profile(row);
    }

    /** Für den Spieltest: {@code player0}, {@code profile0}, {@code point0}, {@code lookup}. */
    public boolean press(String id) {
        if (id.equals("lookup")) {
            lookup();
            return unknownName();
        }
        for (String kind : new String[] {"player", "profile", "point", "biome"}) {
            if (!id.startsWith(kind)) continue;
            int i;
            try {
                i = Integer.parseInt(id.substring(kind.length()));
            } catch (NumberFormatException e) {
                return false;
            }
            if (kind.equals("point") || kind.equals("biome")) {
                List<Place> places = kind.equals("point") ? places() : biomes();
                if (i >= places.size()) return false;
                jump(places.get(i));
            } else {
                List<Row> players = players();
                if (i >= players.size()) return false;
                if (kind.equals("profile")) profile(players.get(i));
                else choose(players.get(i));
            }
            return true;
        }
        return false;
    }

    private void jump(Place place) {
        if (place.positions().isEmpty()) return;
        String shown = Points.dimensionOf(HighResMapClient.viewedLayer());
        String dimension = shown != null && place.positions().containsKey(shown) ? shown
                : place.positions().containsKey(Points.OVERWORLD) ? Points.OVERWORLD : place.positions().keySet().iterator().next();
        Points.Pos pos = place.positions().get(dimension);
        map.jumpTo(dimension, pos.x(), pos.z());
    }

    // ----- Profile --------------------------------------------------------------------------------------------------------

    /** Ob angeboten wird, den Namen bei Mojang nachzuschlagen: nur mit Profilquelle und wenn die Karte ihn nicht kennt. */
    public boolean unknownName() {
        String q = query.strip();
        return source() != null && people != null && q.matches("[A-Za-z0-9_]{3,16}")
                && players().stream().noneMatch(p -> p.name().equalsIgnoreCase(q));
    }

    private String lookupWords() {
        String name = query.strip(), found = LOOKED_UP.get(name.toLowerCase(Locale.ROOT));
        if (!further().isEmpty()) return Component.translatable(T + "further", name).getString();
        if (looking) return text(T + "looking");
        if (found == null) return Component.translatable(T + "lookup", name).getString();
        if (found.isEmpty()) return Component.translatable(T + "no_account", name).getString();
        return Component.translatable(T + "profile_at", name, text(source(), "name")).getString();
    }

    private String further() {
        return server != null && query.strip().toLowerCase(Locale.ROOT).equals(typed) ? server.more() : "";
    }

    private void lookup() {
        if (!unknownName() || looking) return;
        String further = further();
        if (!further.isEmpty()) {
            link(further);
            return;
        }
        String name = query.strip(), key = name.toLowerCase(Locale.ROOT);
        String found = LOOKED_UP.get(key);
        if (found != null) {
            if (!found.isEmpty()) open(found);
            return;
        }
        looking = true;
        Manage.uuidOf(name).whenComplete((uuid, error) -> Minecraft.getInstance().execute(() -> {
            looking = false;
            if (error == null) LOOKED_UP.put(key, uuid == null ? "" : uuid);
        }));
    }

    private static JsonObject source() {
        JsonObject source = ShareClient.playerSource();
        return source != null && text(source, "profil").startsWith("https://") ? source : null;
    }

    /** Das Profil eines Treffers; ohne bekannte UUID der Link des Servers, sonst wird bei Mojang nachgeschlagen. */
    private void profile(Row row) {
        if (profile(source(), row.uuid()) != null) open(row.uuid());
        else if (!row.link().isEmpty()) link(row.link());
        else if (source() != null) {
            Manage.uuidOf(row.name()).thenAccept(uuid -> Minecraft.getInstance().execute(() -> {
                if (uuid != null) open(uuid);
            }));
        }
    }

    private void open(String uuid) {
        URI link = profile(source(), uuid);
        if (link != null) ConfirmLinkScreen.confirmLinkNow(map.screen(), link);
    }

    private void link(String address) {
        try {
            ConfirmLinkScreen.confirmLinkNow(map.screen(), URI.create(address));
        } catch (IllegalArgumentException e) {
            HighResMapClient.LOG.warn("Unreadable link");
        }
    }

    public static URI profile(JsonObject source, String uuid) {
        if (source == null || !uuid.matches("[0-9a-f]{32}")) return null;
        String dashed = uuid.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5");
        try {
            URI link = URI.create(text(source, "profil").replace("{uuid}", dashed));
            return "https".equals(link.getScheme()) ? link : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String text(String key) {
        return Component.translatable(key).getString();
    }

    private static String text(JsonObject of, String field) {
        JsonElement value = of == null ? null : of.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static boolean flag(JsonObject of, String field) {
        JsonElement value = of.get(field);
        return value != null && value.isJsonPrimitive() && value.getAsBoolean();
    }
}
