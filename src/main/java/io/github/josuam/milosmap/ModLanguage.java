package io.github.josuam.milosmap;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Die Sprache der Mod-Texte: von Haus aus die des Spiels, in den Einstellungen auch fest Deutsch oder Englisch. */
public final class ModLanguage {
    private static final String[] NAMESPACES = {MOD(), "milosmap_admin", "milosmap_daynight", "milosmap_drawing", "milosmap_friends", "milosmap_inbox", "milosmap_minimap",
            "milosmap_report", "milosmap_stats", "milosmap_tasks", "milosmap_trail", "milosmap_waypoints"};
    /** "" wie das Spiel. */
    public static final List<String> CHOICES = List.of("", "de_de", "en_us");
    private static volatile Map<String, String> texts = Map.of();
    private static volatile String loaded;

    private ModLanguage() {}

    private static String MOD() { return MilosMapClient.MOD_ID; }

    public static String chosen() {
        String value = Settings.option("lang", "");
        return CHOICES.contains(value) ? value : "";
    }

    public static void choose(String code) {
        Settings.setOption("lang", code.isEmpty() ? null : code);
    }

    /** Der Text zum Schlüssel in der gewählten Sprache, oder {@code null}: dann gilt die des Spiels. */
    public static String get(String key) {
        String code = chosen();
        if (code.isEmpty()) return null;
        if (!code.equals(loaded)) load(code);
        return texts.get(key);
    }

    private static synchronized void load(String code) {
        if (code.equals(loaded)) return;
        Map<String, String> all = new HashMap<>();
        for (String namespace : NAMESPACES) {
            try (InputStream in = ModLanguage.class.getResourceAsStream("/assets/" + namespace + "/lang/" + code + ".json")) {
                if (in == null) continue;
                JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject().entrySet()
                        .forEach(e -> all.put(e.getKey(), e.getValue().getAsString()));
            } catch (IOException | RuntimeException e) {
                MilosMapClient.LOG.warn("Could not read the texts of {}", namespace, e);
            }
        }
        texts = all;
        loaded = code;
    }
}
