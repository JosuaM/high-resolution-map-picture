package de.ccinsel.karte;

import de.ccinsel.karte.kern.Palette;
import de.ccinsel.karte.kern.Speicher;
import de.ccinsel.karte.kern.Texturen;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * Übersetzt einen Block aus dem Spiel in einen Paletteneintrag: welche Textur man von oben sieht, wie der Block
 * behandelt wird und woher der Farbton kommt. Die Textur wird dabei aus dem aktuellen Ressourcenpaket gesichert.
 */
final class PaletteBauer {
    /** Was zu einem Blockzustand gehört. {@code tint} ist {@code null}, wenn der Block nicht eingefärbt wird. */
    record Info(int pal, BlockTintSource tint, boolean undurchsichtig) {}

    private static final Info NICHTS = new Info(0, null, false);

    private final Speicher speicher;
    private final Map<BlockState, Info> merk = new HashMap<>();

    PaletteBauer(Speicher speicher) { this.speicher = speicher; }

    /** {@code null}, wenn der Block von oben nicht zu sehen ist (Luft, unsichtbare Blöcke). */
    Info info(Minecraft mc, BlockState state) {
        Info i = merk.get(state);
        if (i == null) {
            try {
                i = berechnen(mc, state);
            } catch (RuntimeException e) {
                i = NICHTS; // Ein unbekannter Blocktyp darf die Erfassung nicht stoppen.
            }
            if (i == null) i = NICHTS;
            merk.put(state, i);
        }
        return i == NICHTS ? null : i;
    }

    private Info berechnen(Minecraft mc, BlockState state) {
        if (state.isAir()) return null;
        TextureAtlasSprite sprite;
        BlockTintSource tint = null;
        int flags;
        if (state.getBlock() instanceof LiquidBlock) {
            FluidModel fm = mc.getModelManager().getFluidStateModelSet().get(state.getFluidState());
            sprite = fm.stillMaterial().sprite();
            tint = fm.tintSource();
            flags = state.getFluidState().is(FluidTags.WATER) ? Palette.WASSER : Palette.UNDURCHSICHTIG;
        } else {
            if (state.getRenderShape() == RenderShape.INVISIBLE) return null;
            BakedQuad quad = obersteFlaeche(mc, state);
            if (quad == null) return null;
            sprite = quad.materialInfo().sprite();
            int ti = quad.materialInfo().tintIndex();
            if (ti >= 0) tint = mc.getBlockColors().getTintSource(state, ti);
            boolean blatt = state.is(BlockTags.LEAVES);
            boolean deckend = state.canOcclude() || blatt;
            flags = (deckend ? Palette.UNDURCHSICHTIG : 0) | (blatt ? Palette.BLATT : 0);
        }
        Identifier name = sprite.contents().name();
        String textur = name.getNamespace() + "/" + name.getPath();
        int mittel = textursichern(mc, name, textur);
        String blockName = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        int pal = speicher.palette.holen(textur, flags, mittel, blockName);
        if (pal == 0) return null;
        return new Info(pal, tint, (flags & Palette.UNDURCHSICHTIG) != 0 || (flags & Palette.BLATT) != 0);
    }

    /**
     * Die Fläche, die man von oben sieht. Erst die Oberseite eines vollen Blocks, dann nach oben zeigende Flächen, die nicht
     * am Blockrand liegen (Halbstufen, Teppiche, Treppen), dann irgendeine freie Fläche (Blumen, Gras, Fackeln), zuletzt
     * Seitenflächen am Blockrand.
     */
    private static BakedQuad obersteFlaeche(Minecraft mc, BlockState state) {
        BlockStateModel modell = mc.getModelManager().getBlockStateModelSet().get(state);
        List<BlockStateModelPart> teile = new ArrayList<>();
        modell.collectParts(RandomSource.create(42L), teile);
        for (BlockStateModelPart teil : teile) {
            List<BakedQuad> flaechen = teil.getQuads(Direction.UP);
            if (!flaechen.isEmpty()) return flaechen.get(0);
        }
        BakedQuad frei = null;
        for (BlockStateModelPart teil : teile) {
            // null = Flächen, die nicht an einem Blockrand abschneiden.
            for (BakedQuad q : teil.getQuads(null)) {
                if (q.direction() == Direction.UP) return q;
                if (frei == null) frei = q;
            }
        }
        if (frei != null) return frei;
        for (BlockStateModelPart teil : teile) {
            for (Direction d : Direction.values()) {
                List<BakedQuad> flaechen = teil.getQuads(d);
                if (!flaechen.isEmpty()) return flaechen.get(0);
            }
        }
        return null;
    }

    /** Legt die Textur-Datei im Kartenordner ab (falls noch nicht da) und gibt ihre mittlere Farbe zurück. */
    private int textursichern(Minecraft mc, Identifier name, String textur) {
        Path ziel = speicher.texturDatei(textur);
        try {
            if (!Files.isRegularFile(ziel)) {
                Identifier quelle = Identifier.fromNamespaceAndPath(name.getNamespace(), "textures/" + name.getPath() + ".png");
                Optional<Resource> res = mc.getResourceManager().getResource(quelle);
                if (res.isEmpty()) return 0x808080;
                Files.createDirectories(ziel.getParent());
                try (InputStream in = res.get().open()) {
                    Path temp = ziel.resolveSibling(ziel.getFileName() + ".tmp");
                    Files.copy(in, temp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    Files.move(temp, ziel, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
            int[] g = new int[1];
            int[] px = Texturen.lesenQuadratisch(ziel, g);
            return px == null ? 0x808080 : Texturen.mittelfarbe(px);
        } catch (IOException | RuntimeException e) {
            return 0x808080;
        }
    }
}
