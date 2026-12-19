package io.github.josuam.highresmap.share;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import io.github.josuam.highresmap.HighResMapClient;
import net.fabricmc.loader.api.FabricLoader;

/** What the player chose (the line of the map server, whether sharing is on) and what the map server last said about its areas. */
public final class ShareConfig {
    private ShareConfig() {}

    public static String line = "";
    public static boolean enabled;
    /** Whether others see on the map where you are ({@code /map position}). */
    public static boolean position = true;
    /** Whether you have been told once that your position is public. */
    static boolean positionTold;
    /** The map server's last answer about its worlds and areas, so the next start knows them before it has asked again. */
    public static String worlds = "";
    /** The last world of the map you were in, for joining a server straight into the Nether or the End ({@code Worlds#remembered}). */
    public static String lastWorld = "";

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("high-resolution-map-picture-share.properties");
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
            HighResMapClient.LOG.warn("Could not read the settings", e);
            return;
        }
        line = p.getProperty("line", "");
        enabled = Boolean.parseBoolean(p.getProperty("enabled", "false"));
        position = Boolean.parseBoolean(p.getProperty("position", "true"));
        positionTold = Boolean.parseBoolean(p.getProperty("positionTold"));
        worlds = p.getProperty("worlds", "");
        lastWorld = p.getProperty("lastWorld", "");
        if (from.equals(old)) save();
    }

    public static void save() {
        Properties p = new Properties();
        p.setProperty("line", line);
        p.setProperty("enabled", String.valueOf(enabled));
        p.setProperty("position", String.valueOf(position));
        p.setProperty("positionTold", String.valueOf(positionTold));
        p.setProperty("worlds", worlds);
        p.setProperty("lastWorld", lastWorld);
        try (Writer out = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
            p.store(out, "High Resolution Map Picture, sharing. The line contains the key of the map server: do not pass this file on.");
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not save the settings", e);
        }
    }
}
