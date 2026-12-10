package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Palette;
import io.github.josuam.highresmap.core.Textures;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Translates a block from the game into a palette entry: which texture you see from above, how the block is treated and where
 * its tint comes from. The texture is saved from the current resource pack on the way.
 */
final class PaletteBuilder {
    /** What belongs to a block state. {@code tint} is {@code null} if the block is not tinted. */
    record Info(int paletteId, BlockTintSource tint, boolean opaque) {}

    private static final Info NOTHING = new Info(0, null, false);
    private static final int FALLBACK_COLOR = 0x808080;

    private final MapStore store;
    private final Map<BlockState, Info> cache = new HashMap<>();

    PaletteBuilder(MapStore store) { this.store = store; }

    /** {@code null} if the block cannot be seen from above (air, invisible blocks). */
    Info info(Minecraft mc, BlockState state) {
        Info info = cache.get(state);
        if (info == null) {
            try {
                info = compute(mc, state);
            } catch (RuntimeException e) {
                info = NOTHING; // an unknown block type must not stop the scan
            }
            if (info == null) info = NOTHING;
            cache.put(state, info);
        }
        return info == NOTHING ? null : info;
    }

    private Info compute(Minecraft mc, BlockState state) {
        if (state.isAir()) return null;
        TextureAtlasSprite sprite;
        BlockTintSource tint = null;
        int flags;
        if (state.getBlock() instanceof LiquidBlock) {
            FluidModel fluid = mc.getModelManager().getFluidStateModelSet().get(state.getFluidState());
            sprite = fluid.stillMaterial().sprite();
            tint = fluid.tintSource();
            flags = state.getFluidState().is(FluidTags.WATER) ? Palette.WATER : Palette.OPAQUE;
        } else {
            if (state.getRenderShape() == RenderShape.INVISIBLE) return null;
            BakedQuad quad = topFace(mc, state);
            if (quad == null) return null;
            sprite = quad.materialInfo().sprite();
            int tintIndex = quad.materialInfo().tintIndex();
            if (tintIndex >= 0) tint = mc.getBlockColors().getTintSource(state, tintIndex);
            boolean leaves = state.is(BlockTags.LEAVES);
            boolean covering = state.canOcclude() || leaves;
            flags = (covering ? Palette.OPAQUE : 0) | (leaves ? Palette.LEAVES : 0);
        }
        Identifier name = sprite.contents().name();
        String texture = name.getNamespace() + "/" + name.getPath();
        int average = saveTexture(mc, name, texture);
        String blockName = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        int id = store.palette.idFor(texture, flags, average, blockName);
        if (id == 0) return null;
        return new Info(id, tint, (flags & Palette.OPAQUE) != 0 || (flags & Palette.LEAVES) != 0);
    }

    /**
     * The face you see from above. First the top of a full block, then upward-facing faces that do not lie on the block edge
     * (slabs, carpets, stairs), then any free-standing face (flowers, grass, torches), finally side faces on the block edge.
     */
    private static BakedQuad topFace(Minecraft mc, BlockState state) {
        BlockStateModel model = mc.getModelManager().getBlockStateModelSet().get(state);
        List<BlockStateModelPart> parts = new ArrayList<>();
        model.collectParts(RandomSource.create(42L), parts);
        for (BlockStateModelPart part : parts) {
            List<BakedQuad> faces = part.getQuads(Direction.UP);
            if (!faces.isEmpty()) return faces.get(0);
        }
        BakedQuad freeStanding = null;
        for (BlockStateModelPart part : parts) {
            // null = faces that are not cut off at a block edge.
            for (BakedQuad quad : part.getQuads(null)) {
                if (quad.direction() == Direction.UP) return quad;
                if (freeStanding == null) freeStanding = quad;
            }
        }
        if (freeStanding != null) return freeStanding;
        for (BlockStateModelPart part : parts) {
            for (Direction direction : Direction.values()) {
                List<BakedQuad> faces = part.getQuads(direction);
                if (!faces.isEmpty()) return faces.get(0);
            }
        }
        return null;
    }

    /** Stores the texture file in the map folder (if not there yet) and returns its average colour. */
    private int saveTexture(Minecraft mc, Identifier name, String texture) {
        Path target = store.textureFile(texture);
        try {
            if (!Files.isRegularFile(target)) {
                Identifier source = Identifier.fromNamespaceAndPath(name.getNamespace(), "textures/" + name.getPath() + ".png");
                Optional<Resource> resource = mc.getResourceManager().getResource(source);
                if (resource.isEmpty()) return FALLBACK_COLOR;
                Files.createDirectories(target.getParent());
                try (InputStream in = resource.get().open()) {
                    Path temp = target.resolveSibling(target.getFileName() + ".tmp");
                    Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            int[] pixels = Textures.readSquare(target, new int[1]);
            return pixels == null ? FALLBACK_COLOR : Textures.averageColor(pixels);
        } catch (IOException | RuntimeException e) {
            return FALLBACK_COLOR;
        }
    }
}
