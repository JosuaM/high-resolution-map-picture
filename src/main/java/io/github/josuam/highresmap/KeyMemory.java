package io.github.josuam.highresmap;

import com.mojang.blaze3d.platform.InputConstants;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Keeps the key you chose for the map. The game stores keys per profile, so a new or updated profile of a launcher would fall
 * back to K; the choice is therefore also noted next to the profiles and put back when the game starts.
 */
public final class KeyMemory {
    private static String known;

    private KeyMemory() {}

    private static Path file() {
        Path game = FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
        Path parent = game.getParent();
        boolean shared = parent != null && parent.getFileName() != null && parent.getFileName().toString().matches("(?i)profiles|instances");
        return (shared ? parent : game.resolve("config")).resolve("high-resolution-map-picture-key.txt");
    }

    /** Puts the remembered key back; without one, a key other than K is remembered from now on. */
    public static void restore(Minecraft mc, KeyMapping key) {
        try {
            Path file = file();
            if (Files.isRegularFile(file)) {
                String name = Files.readString(file, StandardCharsets.UTF_8).strip();
                if (!name.equals(key.saveString())) {
                    key.setKey(InputConstants.getKey(name));
                    KeyMapping.resetMapping();
                    mc.options.save();
                }
            } else if (!key.isDefault()) {
                write(key.saveString());
            }
        } catch (IOException | RuntimeException e) {
            HighResMapClient.LOG.warn("Could not restore the map key", e);
        }
        known = key.saveString();
    }

    /** Called every tick: a changed key is noted right away. */
    static void watch(KeyMapping key) {
        if (known == null || key.saveString().equals(known)) return;
        known = key.saveString();
        try {
            write(known);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not note the map key", e);
        }
    }

    private static void write(String name) throws IOException {
        Path file = file();
        Files.createDirectories(file.getParent());
        Files.writeString(file, name, StandardCharsets.UTF_8);
    }
}
