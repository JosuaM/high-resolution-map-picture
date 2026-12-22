package io.github.josuam.highresmap.share;

import io.github.josuam.highresmap.share.core.Pictures;
import io.github.josuam.highresmap.share.core.Tex;
import io.github.josuam.highresmap.share.core.TopView;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.AbstractBannerBlock;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.AbstractSkullBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.ConduitBlock;
import net.minecraft.world.level.block.CopperGolemStatueBlock;
import net.minecraft.world.level.block.DecoratedPotBlock;
import net.minecraft.world.level.block.EndGatewayBlock;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import org.joml.Vector3fc;

/**
 * What a block looks like from above: the block by name (the map has its picture), how it is treated and where its tint comes
 * from. A state that looks different from the block's usual one (growth, direction, connections) has a name of its own
 * ({@link Tex#variant}). Nothing of the player's resource pack reaches the map: the pictures are read from the lowest layer of the resources
 * (the game itself, or the mod that owns the block), and they are only used to tell how the block is treated and to find
 * its colour. {@link #drawing} gives the picture for the map's block pictures ({@link PictureExport}). Game thread only.
 */
final class BlockLooks {
    /** {@code tint} is {@code null} if the block is not tinted; {@code opaque}: nothing below it shows. */
    record Look(Tex texture, BlockTintSource tint, boolean opaque) {}

    private static final Look NOTHING = new Look(null, null, false);
    private static final Pictures.Square MISSING = new Pictures.Square(new int[] {0xFF808080}, 1);

    private final Map<BlockState, Look> looks = new HashMap<>();
    private final Map<Identifier, Pictures.Square> pictures = new HashMap<>();
    private final Map<String, Tex> textures = new HashMap<>();
    private final Map<String, Drawing> drawings = new HashMap<>();

    /** The picture of a block as the map shows it (before the tint), {@link Pictures#CELL} pixels on a side when written. */
    record Drawing(int[] argb, int size) {}

    /** The picture behind a block of {@link #of}, {@code null} if it was never seen. */
    Drawing drawing(Tex texture) {
        return drawings.get(texture.key());
    }

    /** {@code null} if the block cannot be seen from above (air, invisible blocks). */
    Look of(Minecraft mc, BlockState state) {
        Look look = looks.get(state);
        if (look == null) {
            try {
                look = compute(mc, state);
            } catch (RuntimeException e) {
                look = NOTHING; // an unknown block type must not stop anything
            }
            if (look == null) look = NOTHING;
            looks.put(state, look);
        }
        return look == NOTHING ? null : look;
    }

    private Look compute(Minecraft mc, BlockState state) {
        if (state.isAir()) return null;
        // Nothing to see of the block itself (a bubble column, for example): the water in it is still water, not a hole.
        if (state.getRenderShape() == RenderShape.INVISIBLE && !(state.getBlock() instanceof LiquidBlock) && !portal(state)) {
            return state.getFluidState().is(Fluids.WATER) ? of(mc, Blocks.WATER.defaultBlockState()) : null;
        }
        TextureAtlasSprite sprite;
        BlockTintSource tint = null;
        int flags;
        if (state.getBlock() instanceof LiquidBlock) {
            FluidModel fluid = mc.getModelManager().getFluidStateModelSet().get(state.getFluidState());
            sprite = fluid.stillMaterial().sprite();
            tint = fluid.tintSource();
            flags = state.getFluidState().is(Fluids.WATER) ? Tex.WATER : Tex.OPAQUE;
        } else {
            // Everything that is not a full cube (plants, torches, slabs, stairs, fences …) is drawn as seen from above.
            if (!state.is(BlockTags.LEAVES) && !state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
                Look look = fromAbove(mc, state);
                if (look != null) return look;
            }
            BakedQuad quad = topFace(mc, state);
            if (quad == null) return byParticle(mc, state);
            sprite = quad.materialInfo().sprite();
            int tintIndex = quad.materialInfo().tintIndex();
            if (tintIndex >= 0) tint = mc.getBlockColors().getTintSource(state, tintIndex);
            boolean leaves = state.is(BlockTags.LEAVES);
            flags = (state.canOcclude() || leaves ? Tex.OPAQUE : 0) | (leaves ? Tex.LEAVES : 0);
        }
        Tex texture = texture(mc, state, flags, picture(mc, sprite.contents().name()));
        return new Look(texture, tint, (flags & (Tex.OPAQUE | Tex.LEAVES)) != 0);
    }

    /**
     * Chests, shulker boxes, banners, heads, pots and the like are drawn by the game in its own way: their model has no faces,
     * only the texture of the crumbs that fly when they break. They are shown with that one.
     */
    private Look byParticle(Minecraft mc, BlockState state) {
        TextureAtlasSprite sprite = mc.getModelManager().getBlockStateModelSet().get(state).particleMaterial().sprite();
        Pictures.Square picture = picture(mc, sprite.contents().name());
        if (picture == MISSING) return null;
        return new Look(texture(mc, state, Tex.OPAQUE, picture), null, true);
    }

    private static boolean portal(BlockState state) {
        return state.getBlock() instanceof EndPortalBlock || state.getBlock() instanceof EndGatewayBlock;
    }

    /** The blocks that were missing from the map (or a hole in it) before 0.7.1. By kind, the same for every player. */
    static boolean shownSince071(BlockState state) {
        Block block = state.getBlock();
        return block instanceof AbstractChestBlock<?> || block instanceof ShulkerBoxBlock || block instanceof AbstractBannerBlock
                || block instanceof AbstractSkullBlock || block instanceof DecoratedPotBlock || block instanceof ConduitBlock
                || block instanceof CopperGolemStatueBlock || block instanceof BubbleColumnBlock || portal(state);
    }

    private Tex texture(Minecraft mc, BlockState state, int flags, Pictures.Square picture) {
        String block = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        int[] argb = (flags & (Tex.OPAQUE | Tex.LEAVES)) != 0 ? covered(picture.argb(), (flags & Tex.LEAVES) != 0) : picture.argb();
        String name = block;
        BlockState plain = state.getBlock().defaultBlockState();
        if (state != plain) {
            Look usual = of(mc, plain);
            Drawing drawn = usual == null ? null : drawings.get(usual.texture().key());
            if (drawn == null || usual.texture().flags() != flags || !Arrays.equals(drawn.argb(), argb)) {
                name = Tex.variant(block, 31 * (31 * Arrays.hashCode(argb) + picture.size()) + flags);
            }
        }
        String named = name;
        return textures.computeIfAbsent(flags + ":" + named, key -> {
            drawings.put(key, new Drawing(argb, picture.size()));
            return new Tex(named, flags, average(argb));
        });
    }

    /** The mean colour of a picture, without the see-through parts; grey if nothing is left. */
    private static int average(int[] argb) {
        long a = 0, r = 0, g = 0, b = 0;
        for (int c : argb) {
            int alpha = c >>> 24;
            a += alpha;
            r += (long) ((c >> 16) & 255) * alpha;
            g += (long) ((c >> 8) & 255) * alpha;
            b += (long) (c & 255) * alpha;
        }
        return a == 0 ? 0x808080 : (int) (r / a) << 16 | (int) (g / a) << 8 | (int) (b / a);
    }

    /** Holes in a texture that hides what is below are filled with its average colour (darker for leaves). */
    private static int[] covered(int[] argb, boolean leaves) {
        long a = 0, r = 0, g = 0, b = 0;
        for (int c : argb) {
            int alpha = c >>> 24;
            a += alpha;
            r += (long) ((c >> 16) & 255) * alpha;
            g += (long) ((c >> 8) & 255) * alpha;
            b += (long) (c & 255) * alpha;
        }
        double f = leaves ? 0.62 : 1;
        int fill = a == 0 ? 0xFF808080 : 0xFF000000 | (int) (r / a * f) << 16 | (int) (g / a * f) << 8 | (int) (b / a * f);
        int[] out = new int[argb.length];
        for (int i = 0; i < argb.length; i++) out[i] = (argb[i] >>> 24) < 40 ? fill : argb[i] | 0xFF000000;
        return out;
    }

    private Look fromAbove(Minecraft mc, BlockState state) {
        BlockStateModel model = mc.getModelManager().getBlockStateModelSet().get(state);
        List<BlockStateModelPart> parts = new ArrayList<>();
        model.collectParts(RandomSource.create(42L), parts);
        List<BakedQuad> quads = new ArrayList<>();
        for (BlockStateModelPart part : parts) {
            quads.addAll(part.getQuads(null));
            for (Direction direction : Direction.values()) quads.addAll(part.getQuads(direction));
        }
        List<TopView.Face> faces = new ArrayList<>();
        BlockTintSource tint = null;
        for (BakedQuad quad : quads) {
            TextureAtlasSprite sprite = quad.materialInfo().sprite();
            Pictures.Square pixels = picture(mc, sprite.contents().name());
            if (pixels == MISSING) continue;
            int tintIndex = quad.materialInfo().tintIndex();
            BlockTintSource source = tintIndex >= 0 ? mc.getBlockColors().getTintSource(state, tintIndex) : null;
            if (tint == null) tint = source;
            float[][] pos = new float[4][], uv = new float[4][];
            for (int i = 0; i < 4; i++) {
                Vector3fc p = quad.position(i);
                pos[i] = new float[] {p.x(), p.y(), p.z()};
                long packed = quad.packedUV(i);
                // Rounded: where a texture sits in the game's atlas differs from PC to PC, the picture must not.
                uv[i] = new float[] {exact((UVPair.unpackU(packed) - sprite.getU0()) / (sprite.getU1() - sprite.getU0())),
                        exact((UVPair.unpackV(packed) - sprite.getV0()) / (sprite.getV1() - sprite.getV0()))};
            }
            faces.add(new TopView.Face(pos, uv, pixels.argb(), pixels.size(), source != null));
        }
        TopView.View view = TopView.draw(faces);
        if (view == null) return null;
        int[] argb = view.argb();
        boolean opaque = Arrays.stream(argb).allMatch(c -> (c >>> 24) == 255);
        Tex texture = texture(mc, state, opaque ? Tex.OPAQUE : 0, new Pictures.Square(argb, view.size()));
        return new Look(texture, view.tinted() ? tint : null, opaque);
    }

    private static float exact(float uv) {
        return Math.round(uv * 1024) / 1024f;
    }

    /** A texture as the game (or the mod that owns the block) has it: the lowest layer of the resources, never a resource pack. */
    private Pictures.Square picture(Minecraft mc, Identifier name) {
        return pictures.computeIfAbsent(name, id -> {
            List<Resource> stack = mc.getResourceManager().getResourceStack(Identifier.fromNamespaceAndPath(id.getNamespace(), "textures/" + id.getPath() + ".png"));
            if (stack.isEmpty()) return MISSING;
            try (InputStream in = stack.get(0).open()) {
                Pictures.Square square = Pictures.read(in.readAllBytes());
                return square == null ? MISSING : square;
            } catch (IOException | RuntimeException e) {
                return MISSING;
            }
        });
    }

    /**
     * The face you see from above. First the top of a full block, then upward-facing faces that do not lie on the block edge,
     * then any free-standing face, finally side faces on the block edge.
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
}
