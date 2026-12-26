package io.github.josuam.milosmap.share;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.josuam.milosmap.share.core.Line;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import io.github.josuam.milosmap.MilosMapClient;
import net.fabricmc.loader.api.FabricLoader;

/** What the player chose (the line of the map server, whether sharing is on) and what the map server last said about its maps, worlds and areas. */
public final class ShareConfig {
    private ShareConfig() {}

    public static String line = "";
    public static boolean enabled;
    /** Whether others see on the map where you are ({@code /map position}). */
    public static boolean position = true;
    /** Whether what you see underground goes into the shared cave map. */
    public static boolean caves = true;
    /** Whether you have been told once that your position is public. */
    static boolean positionTold;
    /**
     * The map server's last answers about worlds and areas, one per map: a JSON object of map id to the raw answer.
     * Kept as one string so the file format stays a simple properties file.
     */
    public static String worlds = "";
    /** The last answer of {@code /karten} (the list of maps of the server), and when it was fetched (0: never). */
    public static String maps = "";
    public static long mapsAt;
    /** The map picked in the panel; empty: the world decides (auto). */
    public static String mapPick = "";
    /** How fast the surroundings catch up with the map: 0 balanced, 1 fast, 2 maximum ({@link ShareClient#TEMPO}). */
    public static int tempo = 1;
    /** The last world of the map you were in, for joining a server straight into the Nether or the End ({@code Worlds#remembered}). */
    public static String lastWorld = "";
    /**
     * The right the map server last confirmed for {@link #rightsMap} ("besitzer"/"team"), only for showing team commands.
     * Empty when it confirmed none. What may really be done is always decided by the map server itself.
     */
    public static String rights = "";
    /** The map ({@code host/map}) the remembered right belongs to. */
    public static String rightsMap = "";

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("milos-map-share.properties");
    }

    /** The stored answers as map id to raw body; only string values count (anything else is a leftover of the old format). */
    private static JsonObject worldsObject() {
        // Asked in every tick: only taken apart again once the text is another one.
        if (!worlds.equals(readFrom)) {
            read = readWorlds();
            readFrom = worlds;
        }
        return read;
    }

    private static String readFrom;
    private static JsonObject read;

    private static JsonObject readWorlds() {
        try {
            JsonElement all = JsonParser.parseString(worlds);
            if (!all.isJsonObject()) return new JsonObject();
            JsonObject clean = new JsonObject();
            for (Map.Entry<String, JsonElement> e : all.getAsJsonObject().entrySet()) {
                if (e.getValue().isJsonPrimitive() && e.getValue().getAsJsonPrimitive().isString()) clean.add(e.getKey(), e.getValue());
            }
            return clean;
        } catch (RuntimeException e) {
            return new JsonObject();
        }
    }

    /** The raw answer the map server gave for one map's worlds and areas, {@code ""} if there is none. */
    public static String worldsFor(String karte) {
        JsonElement body = worldsObject().get(karte);
        return body != null && body.isJsonPrimitive() ? body.getAsString() : "";
    }

    /** Keeps the answer for one map ({@code null} or empty removes it). */
    public static void worldsFor(String karte, String body) {
        JsonObject all = worldsObject().deepCopy();
        if (body == null || body.isEmpty()) all.remove(karte);
        else all.addProperty(karte, body);
        worlds = all.size() == 0 ? "" : all.toString();
    }

    /** All stored answers, map id to raw body. */
    public static Map<String, String> worldsAll() {
        Map<String, String> all = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : worldsObject().entrySet()) all.put(e.getKey(), e.getValue().getAsString());
        return all;
    }

    /** Another line means another server possibly: everything the old one said is forgotten. */
    public static void clearRemote() {
        worlds = "";
        maps = "";
        mapsAt = 0;
        mapPick = "";
    }

    /** Whether the stored worlds still have the shape from before there were several maps (one raw answer, not id → answer). */
    private static boolean legacyWorlds(String text) {
        try {
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            return o.has("welten") || o.has("ansehen");
        } catch (RuntimeException e) {
            return false;
        }
    }

    static void load() {
        // Coming from the mod "Community Map Share": its line is taken over once.
        Path old = file().resolveSibling("community-map-share.properties");
        Path from = Files.isRegularFile(file()) ? file() : old;
        if (!Files.isRegularFile(from)) return;
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(from, StandardCharsets.UTF_8)) {
            p.load(in);
        } catch (IOException | IllegalArgumentException e) {
            MilosMapClient.LOG.warn("Could not read the settings", e);
            return;
        }
        line = p.getProperty("line", "");
        enabled = Boolean.parseBoolean(p.getProperty("enabled", "false"));
        position = Boolean.parseBoolean(p.getProperty("position", "true"));
        caves = Boolean.parseBoolean(p.getProperty("caves", "true"));
        positionTold = Boolean.parseBoolean(p.getProperty("positionTold"));
        // Mod 0.13.0 stellte den Standort versehentlich auf "aus" und speicherte positionTold nicht mehr.
        // Ein "aus" ohne dieses Malzeichen ist deshalb keine sicher bewusste Wahl: wieder einschalten;
        // der einmalige deutliche Hinweis kommt dann beim nächsten Verbinden. Wer danach ausschaltet,
        // hat positionTold=true und bleibt bewusst aus.
        if (!position && !positionTold) position = true;
        worlds = p.getProperty("worlds", "");
        maps = p.getProperty("maps", "");
        try {
            mapsAt = Long.parseLong(p.getProperty("mapsAt", "0"));
        } catch (NumberFormatException e) {
            mapsAt = 0;
        }
        mapPick = p.getProperty("mapPick", "");
        try {
            tempo = Integer.parseInt(p.getProperty("tempo", "1"));
        } catch (NumberFormatException e) {
            tempo = 1;
        }
        // Bis Mod 0.38 war „Ausgewogen“ die Vorgabe und stand bei jedem in der Datei: einmal auf „Schnell“ heben.
        // Wer danach „Ausgewogen“ wählt, behält es.
        if (tempo == 0 && !p.containsKey("tempoStand")) tempo = 1;
        tempo = Math.max(0, Math.min(ShareClient.TEMPO.length - 1, tempo));
        lastWorld = p.getProperty("lastWorld", "");
        String remembered = p.getProperty("rights", "");
        rights = remembered.matches("besitzer|team") ? remembered : "";
        rightsMap = p.getProperty("rightsMap", "");
        // One raw answer from before there were several maps belongs to the map of the line.
        if (!worlds.isEmpty() && legacyWorlds(worlds)) {
            String body = worlds;
            worlds = "";
            Line parsed = Line.parse(line);
            if (parsed != null) worldsFor(parsed.map(), body);
        }
        if (from.equals(old)) save();
    }

    public static void save() {
        Properties p = new Properties();
        p.setProperty("line", line);
        p.setProperty("enabled", String.valueOf(enabled));
        p.setProperty("position", String.valueOf(position));
        p.setProperty("caves", String.valueOf(caves));
        p.setProperty("positionTold", String.valueOf(positionTold));
        p.setProperty("worlds", worlds);
        p.setProperty("maps", maps);
        p.setProperty("mapsAt", String.valueOf(mapsAt));
        p.setProperty("mapPick", mapPick);
        p.setProperty("tempo", String.valueOf(tempo));
        p.setProperty("tempoStand", "1");
        p.setProperty("lastWorld", lastWorld);
        p.setProperty("rights", rights);
        p.setProperty("rightsMap", rightsMap);
        // First beside it, then in one go over it: a game that dies while writing must not leave half a file without the line.
        Path temporary = file().resolveSibling(file().getFileName() + ".tmp");
        try {
            try (Writer out = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                p.store(out, "Milo’s Map, sharing. The line contains the key of the map server: do not pass this file on.");
            }
            Files.move(temporary, file(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            MilosMapClient.LOG.warn("Could not save the settings", e);
        }
    }
}
