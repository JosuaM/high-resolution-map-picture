package io.github.josuam.highresmap.share;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.josuam.highresmap.share.core.Pictures;
import io.github.josuam.highresmap.share.core.Tex;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Writes the pictures of all blocks of the running game as the map shows them from above (one per block and one for every state
 * that looks different, before the tint): {@code [{"name": "minecraft:stone", "flags": 1, "png": base64}]}. It is started by
 * {@code ./gradlew exportBlockPictures} in a game without resource packs, so these are the pictures of the game itself, and
 * the script {@code texturen.mjs} puts them on the website. Game thread only; the mod does not use it while playing.
 */
public final class PictureExport {
    private PictureExport() {}

    /** What the mod takes a block for, as {@code flags:name}, {@code null} if it is not seen from above (for the game test). */
    public static String seenAs(Minecraft mc, BlockState state) {
        BlockLooks.Look look = new BlockLooks().of(mc, state);
        return look == null ? null : look.texture().key();
    }

    public static int run(Minecraft mc, Path file) throws IOException {
        BlockLooks looks = new BlockLooks();
        JsonArray list = new JsonArray();
        Set<String> written = new HashSet<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            List<BlockState> states = new ArrayList<>();
            states.add(block.defaultBlockState()); // the usual look first
            states.addAll(block.getStateDefinition().getPossibleStates());
            for (BlockState state : states) {
                BlockLooks.Look look = looks.of(mc, state);
                if (look == null) continue;
                Tex tex = look.texture();
                BlockLooks.Drawing drawing = looks.drawing(tex);
                if (drawing == null || !written.add(tex.name())) continue;
                JsonObject entry = new JsonObject();
                entry.addProperty("name", tex.name());
                entry.addProperty("flags", tex.flags());
                entry.addProperty("png", Base64.getEncoder().encodeToString(Pictures.png(drawing.argb(), drawing.size())));
                list.add(entry);
            }
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, list.toString());
        return list.size();
    }
}
