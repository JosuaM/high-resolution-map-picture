package io.github.josuam.highresmap.search;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.josuam.highresmap.HighResMapClient;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * „Zuletzt online“ aus der öffentlichen Spielersuche von CastCrafter. Gefragt wird nur auf eine Suche hin (ab drei
 * Zeichen, der Aufrufer wartet, bis das Wort steht), Antworten bleiben eine Weile gemerkt. Fällt sie aus, fehlt nur die
 * Angabe. Das geht an diese Webseite, nie an den Minecraft-Server. Im Spieltest wird nicht gefragt.
 */
public final class LastSeen {
    public static final int SHORTEST = 3;
    private static final String ADDRESS = "https://server.castcrafter.de/api/trpc/players.search?input=";
    private static final long KEEP_MS = 5 * 60_000, FAILED_MS = 60_000;

    /** {@code uuid} ohne Bindestriche (oder leer), {@code lastSeen} in Millisekunden (0: unbekannt). */
    public record Player(String name, String uuid, long lastSeen) {}

    private record Held(List<Player> players, long until) {}

    private static final Map<String, Held> QUERIES = new ConcurrentHashMap<>();
    /** Nach Name (klein), aus allen Antworten. */
    private static final Map<String, Player> KNOWN = new ConcurrentHashMap<>();
    private static HttpClient client;
    private static final boolean OFFLINE = System.getProperty("hrmp.test") != null;

    private LastSeen() {}

    /** Die Treffer zu diesem Suchwort, soweit sie da sind; fragt sonst einmal nach. */
    public static List<Player> find(String query) {
        String q = query.strip().toLowerCase(Locale.ROOT);
        if (q.length() < SHORTEST || !q.matches("[a-z0-9_]{3,16}")) return List.of();
        long now = System.currentTimeMillis();
        Held held = QUERIES.get(q);
        if (held != null && now < held.until()) return held.players();
        if (OFFLINE) return held == null ? List.of() : held.players();
        QUERIES.entrySet().removeIf(e -> now >= e.getValue().until());
        QUERIES.put(q, new Held(List.of(), now + FAILED_MS));
        ask(q);
        return List.of();
    }

    /** Was zu genau diesem Namen bekannt ist, oder {@code null}. Fragt nicht nach. */
    public static Player of(String name) {
        return KNOWN.get(name.toLowerCase(Locale.ROOT));
    }

    private static void ask(String q) {
        JsonObject json = new JsonObject();
        json.addProperty("query", q);
        json.addProperty("limit", 5);
        JsonObject input = new JsonObject();
        input.add("json", json);
        URI address = URI.create(ADDRESS + URLEncoder.encode(input.toString(), StandardCharsets.UTF_8));
        client().sendAsync(HttpRequest.newBuilder(address).timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString())
                .whenComplete((response, error) -> {
                    if (error != null || response.statusCode() != 200 || response.body().length() > 200_000) return;
                    List<Player> players = parse(response.body());
                    if (players != null) put(q, players);
                });
    }

    private static void put(String q, List<Player> players) {
        QUERIES.put(q, new Held(players, System.currentTimeMillis() + KEEP_MS));
        if (KNOWN.size() > 500) KNOWN.clear();
        for (Player p : players) KNOWN.put(p.name().toLowerCase(Locale.ROOT), p);
    }

    /** Setzt eine Antwort ein (Spieltest). */
    public static void putForTest(String query, List<Player> players) {
        put(query.toLowerCase(Locale.ROOT), players);
    }

    /** {@code null}, wenn die Antwort nicht zu verstehen ist. */
    public static List<Player> parse(String body) {
        try {
            JsonObject data = JsonParser.parseString(body).getAsJsonObject().getAsJsonObject("result").getAsJsonObject("data")
                    .getAsJsonObject("json");
            List<Player> players = new ArrayList<>();
            for (JsonElement e : data.getAsJsonArray("items")) {
                JsonObject o = e.getAsJsonObject();
                String name = text(o, "name");
                if (!name.matches("[A-Za-z0-9_]{1,16}")) continue;
                String uuid = text(o, "uuid").replace("-", "").toLowerCase(Locale.ROOT);
                long seen = 0;
                try {
                    String at = text(o, "lastSeen");
                    if (!at.isEmpty()) seen = Instant.parse(at).toEpochMilli();
                } catch (RuntimeException ignored) {
                    // Ein unlesbares Datum fehlt einfach.
                }
                players.add(new Player(name, uuid.matches("[0-9a-f]{32}") ? uuid : "", seen));
            }
            return List.copyOf(players);
        } catch (RuntimeException e) {
            HighResMapClient.LOG.debug("Unreadable last-seen answer", e);
            return null;
        }
    }

    private static String text(JsonObject of, String field) {
        JsonElement value = of.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static synchronized HttpClient client() {
        if (client == null) client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
        return client;
    }
}
