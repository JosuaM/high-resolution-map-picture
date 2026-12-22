package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Palette;
import io.github.josuam.highresmap.core.PngWriter;
import io.github.josuam.highresmap.core.Textures;
import io.github.josuam.highresmap.core.TopView;
import io.github.josuam.highresmap.mixin.SpriteContentsAccessor;
import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.imageio.ImageIO;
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
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.Fluids;
import org.joml.Vector3fc;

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
    /** Durchschnittsfarben und Pixel je Textur: viele Blockzustände benutzen dieselbe Textur mit anderen Formen. */
    private final Map<String, Integer> textureColors = new HashMap<>();
    private final Map<TextureAtlasSprite, int[][]> spritePixels = new HashMap<>();

    private boolean upgraded;

    PaletteBuilder(MapStore store) { this.store = store; }

    /** {@code null} if the block cannot be seen from above (air, invisible blocks). */
    Info info(Minecraft mc, BlockState state) {
        if (!upgraded) { upgraded = true; upgradeOldPictures(mc); upgradeGrayColors(mc); }
        Info info = cache.get(state);
        if (info == null) {
            long start = System.nanoTime();
            try {
                info = compute(mc, state);
            } catch (RuntimeException e) {
                info = NOTHING; // an unknown block type must not stop the scan
            }
            Messung.paletteCompute(System.nanoTime() - start);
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
            flags = state.getFluidState().is(Fluids.WATER) ? Palette.WATER : Palette.OPAQUE;
        } else {
            if (state.getRenderShape() == RenderShape.INVISIBLE) return null;
            // Everything that is not a full cube (plants, torches, slabs, stairs, fences …) is drawn as seen from above.
            if (!isFullCube(state)) {
                Info info = fromAbove(mc, state);
                if (info != null) return info;
            }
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
        int average = saveTexture(mc, name, texture, sprite);
        int id = store.palette.idFor(texture, flags, average, blockName(state));
        if (id == 0) return null;
        return new Info(id, tint, (flags & Palette.OPAQUE) != 0 || (flags & Palette.LEAVES) != 0);
    }

    private static String blockName(BlockState state) { return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(); }

    private static boolean isFullCube(BlockState state) {
        return state.is(BlockTags.LEAVES) || state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    /** A picture of the model from straight above, saved as its own texture. {@code null} if nothing can be drawn that way. */
    private Info fromAbove(Minecraft mc, BlockState state) {
        Picture picture = picture(mc, state);
        if (picture == null) return null;
        TopView.View view = picture.view();
        BlockTintSource tint = view.tinted() ? picture.tint() : null;
        int[] argb = view.argb();
        boolean opaque = true;
        for (int c : argb) if ((c >>> 24) < 255) { opaque = false; break; }
        int flags = opaque ? Palette.OPAQUE : 0;
        String texture = saveGenerated(argb, view.size());
        if (texture == null) return null;
        int id = store.palette.idFor(texture, flags, Textures.averageColor(argb), blockName(state));
        if (id == 0) return null;
        return new Info(id, tint, opaque);
    }

    private record Picture(TopView.View view, BlockTintSource tint) {}

    private Picture picture(Minecraft mc, BlockState state) {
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
        Map<TextureAtlasSprite, int[][]> textures = new HashMap<>();
        for (BakedQuad quad : quads) {
            TextureAtlasSprite sprite = quad.materialInfo().sprite();
            int[][] pixels = textures.computeIfAbsent(sprite, s -> pixels(mc, s));
            if (pixels.length == 0) continue;
            int tintIndex = quad.materialInfo().tintIndex();
            BlockTintSource source = tintIndex >= 0 ? mc.getBlockColors().getTintSource(state, tintIndex) : null;
            if (tint == null) tint = source;
            float[][] pos = new float[4][], uv = new float[4][];
            for (int i = 0; i < 4; i++) {
                Vector3fc p = quad.position(i);
                pos[i] = new float[] {p.x(), p.y(), p.z()};
                long packed = quad.packedUV(i);
                uv[i] = new float[] {(UVPair.unpackU(packed) - sprite.getU0()) / (sprite.getU1() - sprite.getU0()),
                        (UVPair.unpackV(packed) - sprite.getV0()) / (sprite.getV1() - sprite.getV0())};
            }
            faces.add(new TopView.Face(pos, uv, pixels[0], pixels[1][0], source != null));
        }
        TopView.View view = TopView.draw(faces);
        return view == null ? null : new Picture(view, tint);
    }

    /** {pixels, {side length}} of a sprite of the current resource pack; empty if not readable. */
    private int[][] pixels(Minecraft mc, TextureAtlasSprite sprite) {
        if (spritePixels.containsKey(sprite)) return spritePixels.get(sprite);
        int[][] result = readSprite(sprite);
        spritePixels.put(sprite, result);
        Identifier name = sprite.contents().name();
        copyTexture(mc, name, name.getNamespace() + "/" + name.getPath());
        return result;
    }

    /** Das erste Bild der Animation, direkt aus dem ohnehin geladenen Sprite des Spiels (ARGB). */
    private static int[][] readSprite(TextureAtlasSprite sprite) {
        try {
            NativeImage image = ((SpriteContentsAccessor) sprite.contents()).highresmap$originalImage();
            if (image == null || image.isClosed()) return new int[0][];
            int w = Math.min(sprite.contents().width(), image.getWidth());
            int h = Math.min(Math.min(sprite.contents().height(), w), image.getHeight());
            if (w <= 0 || h <= 0) return new int[0][];
            int[] all = image.getPixelsABGR();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int abgr = all[y * image.getWidth() + x];
                    pixels[y * w + x] = (abgr & 0xFF00FF00) | ((abgr & 0xFF) << 16) | ((abgr >>> 16) & 0xFF);
                }
            }
            // Nur quadratische Ausschnitte: Bei (seltenen) Bildern, die breiter als hoch sind, das linke Quadrat nehmen.
            if (h < w) {
                int[] square = new int[h * h];
                for (int y = 0; y < h; y++) System.arraycopy(pixels, y * w, square, y * h, h);
                pixels = square;
                w = h;
            }
            return new int[][] {pixels, new int[] {w}};
        } catch (RuntimeException e) {
            return new int[0][];
        }
    }

    /** Legt die Texturdatei für späteres Zeichnen und Exportieren in den Kartenordner. */
    private void copyTexture(Minecraft mc, Identifier name, String texture) {
        Path target = store.textureFile(texture);
        try {
            if (Files.isRegularFile(target)) return;
            Identifier source = Identifier.fromNamespaceAndPath(name.getNamespace(), "textures/" + name.getPath() + ".png");
            Optional<Resource> resource = mc.getResourceManager().getResource(source);
            if (resource.isEmpty()) return;
            Files.createDirectories(target.getParent());
            try (InputStream in = resource.get().open()) {
                Path temp = target.resolveSibling(target.getFileName() + ".tmp");
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException ignored) {
            // Eine nicht kopierbare Textur ist unten grau; sie darf den Scan nicht stoppen.
        }
    }

    /** Saves a generated picture below {@code textures/generated/}, named after its content. */
    private String saveGenerated(int[] argb, int size) {
        long hash = 0xcbf29ce484222325L;
        for (int c : argb) hash = (hash ^ c) * 0x100000001b3L;
        String texture = "generated/" + Long.toHexString(hash);
        Path target = store.textureFile(texture);
        try {
            if (!Files.isRegularFile(target)) {
                Files.createDirectories(target.getParent());
                Path temp = target.resolveSibling(target.getFileName() + ".tmp");
                try (OutputStream out = Files.newOutputStream(temp); PngWriter png = new PngWriter(out, size, size)) {
                    for (int y = 0; y < size; y++) png.writeRow(argb, y * size);
                }
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return texture;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Maps recorded before version 0.4.0 show grass and flowers from the side. Once per world, their pictures are replaced by
     * the view from above, so that areas you do not visit again look right too.
     */
    private void upgradeOldPictures(Minecraft mc) {
        Path done = store.root().resolve("palette.v2");
        if (Files.exists(done)) return;
        for (int id = 1; id < store.palette.size(); id++) {
            Palette.Entry entry = store.palette.get(id);
            if (entry == null || entry.isWater() || entry.texture().startsWith("generated/")) continue;
            try {
                BlockState state = BuiltInRegistries.BLOCK.getValue(Identifier.parse(entry.blockName())).defaultBlockState();
                if (state.isAir() || state.getBlock() instanceof LiquidBlock || isFullCube(state)) continue;
                Picture picture = picture(mc, state);
                if (picture == null || !picture.view().upright()) continue;
                String texture = saveGenerated(picture.view().argb(), picture.view().size());
                if (texture != null) store.palette.replace(id, texture, 0, Textures.averageColor(picture.view().argb()));
            } catch (IOException | RuntimeException e) {
                HighResMapClient.LOG.warn("Could not update map picture of {}", entry.blockName(), e);
            }
        }
        try {
            Files.createFile(done);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not note the map update", e);
        }
    }

    /**
     * Maps recorded before version 0.7.0 have gray textures (stone, grass, leaves …) far too bright. Once per world their
     * overview colours are computed again, and pictures made from them (slabs, walls, plants …) are darkened back.
     */
    private void upgradeGrayColors(Minecraft mc) {
        Path done = store.root().resolve("palette.v3");
        if (Files.exists(done)) return;
        for (int id = 1; id < store.palette.size(); id++) {
            Palette.Entry entry = store.palette.get(id);
            if (entry == null) continue;
            try {
                if (entry.texture().startsWith("generated/") && redrawPlant(mc, id, entry)) continue;
                if (!entry.texture().startsWith("generated/")) {
                    Path file = store.textureFile(entry.texture());
                    if (!Files.isRegularFile(file)) continue;
                    int[] pixels = Textures.readSquare(file, new int[1]);
                    if (pixels != null) store.palette.replace(id, entry.texture(), entry.flags(), Textures.averageColor(pixels));
                } else if (madeFromGray(mc, entry)) {
                    int[] size = new int[1];
                    int[] pixels = Textures.readSquare(store.textureFile(entry.texture()), size);
                    if (pixels == null) continue;
                    for (int i = 0; i < pixels.length; i++) {
                        int c = pixels[i], v = c & 255;
                        if (((c >> 16) & 255) == v && ((c >> 8) & 255) == v) {
                            int dark = darkened(v);
                            pixels[i] = (c & 0xFF000000) | (dark << 16) | (dark << 8) | dark;
                        }
                    }
                    String texture = saveGenerated(pixels, size[0]);
                    if (texture != null) store.palette.replace(id, texture, entry.flags(), Textures.averageColor(pixels));
                }
            } catch (IOException | RuntimeException e) {
                HighResMapClient.LOG.warn("Could not correct the colour of {}", entry.blockName(), e);
            }
        }
        try {
            Files.createFile(done);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not note the colour correction", e);
        }
    }

    /**
     * Grass and flowers were drawn as a solid round blob before version 0.7.0. Plants without growth stages are drawn again
     * right away; crops follow when you see them again.
     */
    private boolean redrawPlant(Minecraft mc, int id, Palette.Entry entry) throws IOException {
        BlockState state = BuiltInRegistries.BLOCK.getValue(Identifier.parse(entry.blockName())).defaultBlockState();
        if (state.isAir() || state.getBlock() instanceof LiquidBlock || isFullCube(state)) return false;
        for (var property : state.getProperties()) if (property.getName().equals("age")) return false;
        // Of a two block high plant the upper half is what you see.
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) state = state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
        Picture picture = picture(mc, state);
        if (picture == null || !picture.view().upright()) return false;
        String texture = saveGenerated(picture.view().argb(), picture.view().size());
        if (texture == null) return false;
        store.palette.replace(id, texture, 0, Textures.averageColor(picture.view().argb()));
        return true;
    }

    /** The reverse of the brightening: sRGB value to linear value. */
    private static int darkened(int v) {
        double s = v / 255.0;
        return (int) Math.round(255 * (s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4)));
    }

    /** Whether one of the textures on the block's model is a gray image. */
    private boolean madeFromGray(Minecraft mc, Palette.Entry entry) throws IOException {
        BlockState state = BuiltInRegistries.BLOCK.getValue(Identifier.parse(entry.blockName())).defaultBlockState();
        if (state.isAir()) return false;
        List<BlockStateModelPart> parts = new ArrayList<>();
        mc.getModelManager().getBlockStateModelSet().get(state).collectParts(RandomSource.create(42L), parts);
        for (BlockStateModelPart part : parts) {
            List<BakedQuad> quads = new ArrayList<>(part.getQuads(null));
            for (Direction direction : Direction.values()) quads.addAll(part.getQuads(direction));
            for (BakedQuad quad : quads) {
                Identifier name = quad.materialInfo().sprite().contents().name();
                Path file = store.textureFile(name.getNamespace() + "/" + name.getPath());
                if (!Files.isRegularFile(file)) continue;
                BufferedImage image = ImageIO.read(file.toFile());
                if (image != null && Textures.isGray(image)) return true;
            }
        }
        return false;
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
    private int saveTexture(Minecraft mc, Identifier name, String texture, TextureAtlasSprite sprite) {
        Integer cached = textureColors.get(texture);
        if (cached != null) return cached;
        copyTexture(mc, name, texture);
        int result = FALLBACK_COLOR;
        int[][] pixels = pixels(mc, sprite);
        if (pixels.length != 0) {
            result = Textures.averageColor(pixels[0]);
        } else {
            try {
                int[] filePixels = Textures.readSquare(store.textureFile(texture), new int[1]);
                if (filePixels != null) result = Textures.averageColor(filePixels);
            } catch (IOException | RuntimeException e) {
                // Der graue Ersatzwert unten; eine kaputte Textur darf den Scan nicht stoppen.
            }
        }
        textureColors.put(texture, result);
        return result;
    }

    /** Einmalige Klassen- und Kompressorkosten des Bildwegs früh und abseits des ersten Chunk-Scans. */
    public static void warmUp() {
        if (warmedUp) return;
        warmedUp = true;
        Thread thread = new Thread(() -> {
            try {
                int[] pixel = {0xFF808080};
                float[][] pos = {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}};
                float[][] uv = {{0, 0}, {0, 1}, {1, 1}, {1, 0}};
                TopView.draw(java.util.List.of(new TopView.Face(pos, uv, pixel, 1, false)));
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (PngWriter png = new PngWriter(bytes, 1, 1)) {
                    png.writeRow(pixel, 0);
                }
            } catch (IOException | RuntimeException ignored) {
                // Das Aufwärmen ist nur eine Tempo-Hilfe; Fehler hier bedeuten nichts.
            }
        }, "hrmp-palette-warmup");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    private static volatile boolean warmedUp;
}
