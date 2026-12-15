package io.github.josuam.highresmap;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ColorResolver;

/**
 * The game's colour functions, but with the colour of the biome at that very spot instead of the game's blend with the
 * surroundings (which counts chunks that are not there yet as plains).
 */
final class BiomeColors {
    private BiomeColors() {}

    static BlockAndTintGetter of(ClientLevel level, ChunkPos chunk, boolean surrounded) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getName().equals("getBlockTint")) {
                BlockPos pos = (BlockPos) args[0];
                int x = pos.getX(), z = pos.getZ();
                // Biome borders are jittered by a few blocks and may reach into a missing neighbour: then look a bit inwards.
                if (!surrounded) {
                    x = Math.max(chunk.x() * 16 + 4, Math.min(chunk.x() * 16 + 11, x));
                    z = Math.max(chunk.z() * 16 + 4, Math.min(chunk.z() * 16 + 11, z));
                }
                return ((ColorResolver) args[1]).getColor(level.getBiome(new BlockPos(x, pos.getY(), z)).value(), x, z);
            }
            try {
                return method.invoke(level, args);
            } catch (InvocationTargetException e) {
                throw e.getCause(); // the real error, not the wrapper
            }
        };
        return (BlockAndTintGetter) Proxy.newProxyInstance(BlockAndTintGetter.class.getClassLoader(), new Class<?>[] {BlockAndTintGetter.class}, handler);
    }
}
