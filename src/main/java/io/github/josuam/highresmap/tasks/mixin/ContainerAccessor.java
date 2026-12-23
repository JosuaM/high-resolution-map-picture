package io.github.josuam.highresmap.tasks.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Nur lesen: wo das Inventar steht, damit die Aufgabenliste danebenpasst. */
@Mixin(AbstractContainerScreen.class)
public interface ContainerAccessor {
    @Accessor("leftPos")
    int highResMap$left();

    @Accessor("imageWidth")
    int highResMap$width();
}
