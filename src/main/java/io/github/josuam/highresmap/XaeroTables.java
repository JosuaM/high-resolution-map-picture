package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Palette;
import io.github.josuam.highresmap.core.XaeroImport;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Writes the two tables {@link XaeroImport} needs to work without the game: picture and colour of every block. Done once per
 * mod version and world, a little in every tick, and only if Xaero's World Map is used.
 */
public final class XaeroTables {
    private static final long BUDGET = 3_000_000L; // 3 ms per tick

    private static Path root;
    private static Iterator<BlockState> states;
    private static PaletteBuilder palette;
    private static final List<String> blocks = new ArrayList<>();
    private static final List<String> tints = new ArrayList<>();
    private static final Set<String> tinted = new HashSet<>();

    private XaeroTables() {}

    static boolean ready(MapStore store) { return Files.isRegularFile(store.root().resolve(XaeroImport.BLOCKS)) && version(store.root()).equals(current()); }

    private static String current() {
        return FabricLoader.getInstance().getModContainer("high_resolution_map_picture").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?");
    }

    private static String version(Path folder) {
        try {
            return Files.readString(folder.resolve("xaero-tables.txt"), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    static void tick(Minecraft mc, ClientLevel level, MapStore store) {
        if (!store.root().equals(root)) {
            root = store.root();
            states = null;
            Path game = FabricLoader.getInstance().getGameDir();
            if ((!Files.isDirectory(game.resolve("xaero")) && !Files.isDirectory(game.resolve("XaeroWorldMap"))) || ready(store)) return;
            blocks.clear();
            tints.clear();
            tinted.clear();
            palette = new PaletteBuilder(store);
            states = Block.BLOCK_STATE_REGISTRY.iterator();
        }
        if (states == null) return;
        long end = System.nanoTime() + BUDGET;
        while (states.hasNext() && System.nanoTime() < end) add(mc, level, store, states.next());
        if (!states.hasNext()) {
            states = null;
            write();
        }
    }

    /** All at once (for the test in the game). */
    public static void writeNow(Minecraft mc, ClientLevel level, MapStore store) {
        root = null;
        tick(mc, level, store);
        root = store.root();
        blocks.clear();
        tints.clear();
        tinted.clear();
        palette = new PaletteBuilder(store);
        for (BlockState state : Block.BLOCK_STATE_REGISTRY) add(mc, level, store, state);
        states = null;
        write();
    }

    private static void add(Minecraft mc, ClientLevel level, MapStore store, BlockState state) {
        PaletteBuilder.Info info = palette.info(mc, state);
        if (info == null) return;
        String block = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        String tint = "-";
        if (info.tint() != null) {
            tint = block;
            if (tinted.add(block)) colors(mc, level, state, info, block);
        }
        Palette.Entry entry = store.palette.get(info.paletteId());
        blocks.add(name(block, state) + "\t" + info.paletteId() + "\t" + (info.opaque() ? 1 : 0) + "\t" + (entry != null && entry.isWater() ? 1 : 0) + "\t" + tint);
    }

    /** The colour of this block in every biome of the server. */
    private static void colors(Minecraft mc, ClientLevel level, BlockState state, PaletteBuilder.Info info, String block) {
        BlockPos pos = mc.player == null ? BlockPos.ZERO : mc.player.blockPosition();
        level.registryAccess().lookupOrThrow(Registries.BIOME).listElements().forEach(biome -> {
            try {
                int color = info.tint().colorInWorld(state, in(level, biome.value()), pos) & 0xFFFFFF;
                tints.add(block + "\t" + biome.key().identifier() + "\t" + color);
            } catch (RuntimeException e) {
                // This biome stays without a colour: the plains colour is used.
            }
        });
    }

    private static BlockAndTintGetter in(ClientLevel level, Biome biome) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getName().equals("getBlockTint")) {
                BlockPos pos = (BlockPos) args[0];
                return ((ColorResolver) args[1]).getColor(biome, pos.getX(), pos.getZ());
            }
            return method.invoke(level, args);
        };
        return (BlockAndTintGetter) Proxy.newProxyInstance(BlockAndTintGetter.class.getClassLoader(), new Class<?>[] {BlockAndTintGetter.class}, handler);
    }

    /** {@code name[property=value,…]} with sorted properties, as {@link XaeroImport} reads it. */
    private static String name(String block, BlockState state) {
        TreeMap<String, String> properties = new TreeMap<>();
        for (Property<?> property : state.getProperties()) properties.put(property.getName(), value(state, property));
        if (properties.isEmpty()) return block;
        StringBuilder b = new StringBuilder(block).append('[');
        properties.forEach((k, v) -> b.append(k).append('=').append(v).append(','));
        b.setCharAt(b.length() - 1, ']');
        return b.toString();
    }

    private static <T extends Comparable<T>> String value(BlockState state, Property<T> property) { return property.getName(state.getValue(property)); }

    private static void write() {
        try {
            replace(XaeroImport.BLOCKS, blocks);
            replace(XaeroImport.TINTS, tints);
            Files.writeString(root.resolve("xaero-tables.txt"), current(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not write the tables for the Xaero import", e);
        }
        blocks.clear();
        tints.clear();
        tinted.clear();
    }

    private static void replace(String file, List<String> lines) throws IOException {
        Path temp = root.resolve(file + ".tmp");
        Files.write(temp, lines, StandardCharsets.UTF_8);
        Files.move(temp, root.resolve(file), StandardCopyOption.REPLACE_EXISTING);
    }
}
