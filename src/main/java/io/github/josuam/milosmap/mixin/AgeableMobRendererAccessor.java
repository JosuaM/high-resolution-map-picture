package io.github.josuam.milosmap.mixin;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.AgeableMobRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Das Modell der erwachsenen Tiere: für die Köpfe auf der Karte, auch wenn zuletzt ein Junges gezeichnet wurde. */
@Mixin(AgeableMobRenderer.class)
public interface AgeableMobRendererAccessor {
    @Accessor("adultModel")
    EntityModel<?> milosmap$adultModel();
}
