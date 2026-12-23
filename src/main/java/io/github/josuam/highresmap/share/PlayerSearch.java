package io.github.josuam.highresmap.share;

import io.github.josuam.highresmap.share.core.Line;
import io.github.josuam.highresmap.share.core.PlayerHits;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Spieler auch außerhalb der Karte, mit Clan-Tag und -Farbe: Der Kartenserver sieht für die Suche nach (anforderungen §24.3).
 * Gefragt wird nur auf eine Suche hin, die Antwort bleibt eine Weile gemerkt; ohne Antwort bleibt es bei den Spielern der Karte.
 * Das geht an den Kartenserver, nie an den Minecraft-Server.
 */
public final class PlayerSearch {
    public static final int SHORTEST = 3;
    private static final long KEEP_MS = 5 * 60_000, FAILED_MS = 60_000;

    private record Held(PlayerHits hits, long until) {}

    private static final Map<String, Held> CACHE = new ConcurrentHashMap<>();
    private static HttpClient client;

    private PlayerSearch() {}

    /** Die Antwort zu diesem Suchwort, soweit sie da ist; fragt sonst einmal nach. {@code null}: (noch) keine. */
    public static PlayerHits find(String query) {
        URI address = address(query);
        if (address == null) return null;
        long now = System.currentTimeMillis();
        String key = address.toString();
        Held held = CACHE.get(key);
        if (held != null && now < held.until()) return held.hits();
        CACHE.entrySet().removeIf(e -> now >= e.getValue().until());
        Held waiting = new Held(null, now + FAILED_MS);
        CACHE.put(key, waiting);
        client().sendAsync(HttpRequest.newBuilder(address).timeout(Duration.ofSeconds(15)).build(), HttpResponse.BodyHandlers.ofString())
                .whenComplete((response, error) -> {
                    PlayerHits hits = error == null && response.statusCode() == 200 && response.body().length() < 200_000
                            ? PlayerHits.parse(response.body()) : null;
                    if (hits != null) CACHE.put(key, new Held(hits, System.currentTimeMillis() + (hits.sourceReached() ? KEEP_MS : FAILED_MS)));
                });
        return null;
    }

    private static URI address(String query) {
        String q = query.strip().toLowerCase(Locale.ROOT);
        Line line = Line.parse(ShareConfig.line);
        if (line == null || q.length() < SHORTEST || !q.matches("[a-z0-9_]{3,16}")) return null;
        return URI.create(line.action("spielersuche") + "?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8));
    }

    private static synchronized HttpClient client() {
        if (client == null) client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        return client;
    }

    /** Nur die Treffer, für die Anzeige. */
    public static List<PlayerHits.Hit> hits(PlayerHits answer) {
        return answer == null ? List.of() : answer.hits();
    }
}
