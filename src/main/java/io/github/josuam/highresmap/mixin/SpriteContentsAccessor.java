package io.github.josuam.highresmap.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Zugang zum bereits geladenen Texturbild, damit die Mod dieselbe PNG nicht noch einmal von der Platte lesen muss. */
@Mixin(SpriteContents.class)
public interface SpriteContentsAccessor {
    @Accessor("originalImage")
    NativeImage highresmap$originalImage();
}
