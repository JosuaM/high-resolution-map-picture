package io.github.josuam.highresmap.share.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Die Antwort der Spielersuche des Kartenservers ({@code GET /<karte>/spielersuche?q=}). */
public record PlayerHits(List<Hit> hits, boolean sourceReached, String more) {
    /** {@code uuid}, {@code tag}, {@code link} leer und {@code played} {@code null}: nicht bekannt. {@code color} als ARGB. */
    public record Hit(String name, String uuid, String tag, int color, Boolean played, String link) {}

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}"), HEX = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final int MOST = 20;

    /** {@code null}, wenn die Antwort nicht zu verstehen ist. Was die Quelle schickt, wird nie ungeprüft angezeigt. */
    public static PlayerHits parse(String body) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            List<Hit> hits = new ArrayList<>();
            for (JsonElement e : root.getAsJsonArray("treffer")) {
                if (hits.size() >= MOST) break;
                JsonObject o = e.getAsJsonObject();
                String name = text(o, "name");
                if (!NAME.matcher(name).matches()) continue;
                String uuid = text(o, "uuid").replace("-", "").toLowerCase(java.util.Locale.ROOT);
                if (!uuid.matches("[0-9a-f]{32}")) uuid = "";
                String tag = "";
                int color = 0xFFFFFFFF;
                JsonElement clan = o.get("clan");
                if (clan != null && clan.isJsonObject()) {
                    tag = text(clan.getAsJsonObject(), "tag").replaceAll("[§\\p{Cntrl}]", "");
                    if (tag.length() > 8) tag = tag.substring(0, 8);
                    String hex = text(clan.getAsJsonObject(), "farbe");
                    if (HEX.matcher(hex).matches()) color = 0xFF000000 | Integer.parseInt(hex.substring(1), 16);
                }
                JsonElement played = o.get("gespielt");
                String link = text(o, "link");
                hits.add(new Hit(name, uuid, tag, color, played != null && played.isJsonPrimitive() ? played.getAsBoolean() : null,
                        link.startsWith("https://") ? link : ""));
            }
            // „weitersuchen“: die Suchseite, wenn kein Treffer genau so heißt.
            String more = text(root, "weitersuchen");
            return new PlayerHits(List.copyOf(hits), !"nicht_erreichbar".equals(text(root, "quelle")), more.startsWith("https://") ? more : "");
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String text(JsonObject of, String field) {
        JsonElement value = of.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }
}
