package io.github.josuam.highresmap.mixin;

import io.github.josuam.highresmap.share.Activity;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Notes only that a mouse input happened; the button itself is never read or stored. */
@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
    @Inject(method = "onButton", at = @At("HEAD"))
    private void highResMap$onButton(long window, MouseButtonInfo button, int action, CallbackInfo ci) {
        if (action != 0) Activity.input();
    }

    @Inject(method = "onScroll", at = @At("HEAD"))
    private void highResMap$onScroll(long window, double x, double y, CallbackInfo ci) {
        Activity.input();
    }
}
