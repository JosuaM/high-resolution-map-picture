package io.github.josuam.milosmap.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Die Mod hieß bis 0.39.1 „High Resolution Map Picture“. Beim ersten Start als Milo’s Map ziehen Karte, Einstellungen,
 * Verbindungszeile und eigene Tasten um. Nur umbenennen, nie überschreiben und nie löschen: Gibt es das Neue schon, bleibt
 * das Alte liegen. Läuft vor allem anderen und ohne Minecraft-Klassen (SelfTest).
 */
public final class Migration {
    private static final String OLD = "high-resolution-map-picture";
    private static final String NEW = "milos-map";

    private Migration() {}

    /** Gibt zurück, was nicht umziehen konnte (für das Protokoll); leer, wenn alles ging. */
    public static List<String> run(Path game, Path config) {
        List<String> failed = new ArrayList<>();
        move(game.resolve(OLD), game.resolve(NEW), failed);
        renameIn(config, OLD, NEW, failed);
        renameIn(config, "hrmp-stats", "milosmap-stats", failed);
        // Launcher mit einem Ordner je Profil: dort liegt die gemerkte Kartentaste neben den Profilen.
        Path parent = game.toAbsolutePath().normalize().getParent();
        if (parent != null) move(parent.resolve(OLD + "-key.txt"), parent.resolve(NEW + "-key.txt"), failed);
        keys(game.resolve("options.txt"), failed);
        return failed;
    }

    private static void renameIn(Path folder, String from, String to, List<String> failed) {
        if (!Files.isDirectory(folder)) return;
        List<Path> old;
        try (Stream<Path> files = Files.list(folder)) {
            old = files.filter(p -> p.getFileName().toString().startsWith(from)).toList();
        } catch (IOException e) {
            failed.add(folder + ": " + e);
            return;
        }
        for (Path file : old) move(file, folder.resolve(to + file.getFileName().toString().substring(from.length())), failed);
    }

    private static void move(Path from, Path to, List<String> failed) {
        if (!Files.exists(from) || Files.exists(to)) return;
        try {
            Files.move(from, to);
        } catch (IOException e) {
            failed.add(from + ": " + e);
        }
    }

    /** Selbst belegte Tasten stehen unter dem alten Namen in options.txt und gingen sonst auf die Vorgabe zurück. */
    private static void keys(Path options, List<String> failed) {
        if (!Files.isRegularFile(options)) return;
        try {
            String text = Files.readString(options, StandardCharsets.UTF_8);
            String renamed = text.replace("key_key.high_resolution_map_picture.", "key_key.milos_map.")
                    .replace("key_key.hrmp_", "key_key.milosmap_");
            if (renamed.equals(text)) return;
            Path temp = options.resolveSibling("options.txt.milosmap");
            Files.writeString(temp, renamed, StandardCharsets.UTF_8);
            Files.move(temp, options, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            failed.add(options + ": " + e);
        }
    }
}
