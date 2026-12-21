package io.github.josuam.highresmap.mixin;

import io.github.josuam.highresmap.share.Activity;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Notes only that a keyboard input happened; the key itself is never read or stored. */
@Mixin(KeyboardHandler.class)
abstract class KeyboardHandlerMixin {
    @Inject(method = "keyPress", at = @At("HEAD"))
    private void highResMap$keyPress(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (action != 0) Activity.input();
    }
}
