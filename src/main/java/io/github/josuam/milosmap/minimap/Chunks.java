package io.github.josuam.milosmap.minimap;

import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.ServerRules;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.core.MapStore;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.levelgen.WorldgenRandom;

/**
 * Chunk-Gitter und Schleim-Chunks. Wo Schleime spawnen, hängt am Startwert (Seed) der Welt: In der eigenen Welt kennt ihn
 * das Spiel, auf einem Server nur, wer ihn selbst einträgt ({@code /map seed}).
 */
final class Chunks {
    static final int GRID = 0x60101418, SLIME = 0x5855E040;

    private Chunks() {}

    private static String key() {
        MapStore store = MilosMapClient.store();
        return store == null ? null : "seed." + store.root().getFileName();
    }

    /** Der Startwert für Schleim-Chunks auf dieser Ebene; {@code null}: unbekannt, andere Dimension oder vom Server verboten. */
    static Long slimeSeed(String layer) {
        if (ServerRules.blocked(ServerRules.Block.SLIME) || !layer.startsWith("minecraft_overworld")) return null;
        var own = Minecraft.getInstance().getSingleplayerServer();
        if (own != null) return own.overworld().getSeed();
        String key = key();
        if (key == null) return null;
        try {
            String saved = Settings.option(key, null);
            return saved == null ? null : Long.parseLong(saved);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static boolean keepSeed(Long seed) {
        String key = key();
        if (key == null) return false;
        Settings.setOption(key, seed == null ? null : Long.toString(seed));
        return true;
    }

    static boolean slime(long seed, int chunkX, int chunkZ) {
        return WorldgenRandom.seedSlimeChunk(chunkX, chunkZ, seed, 987234911L).nextInt(10) == 0;
    }
}
