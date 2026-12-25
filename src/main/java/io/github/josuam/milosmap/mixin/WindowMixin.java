package io.github.josuam.milosmap.mixin;

import com.mojang.blaze3d.platform.Window;
import io.github.josuam.milosmap.MapScreen;
import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDL_Event;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Zwei Finger auf dem Touchpad auseinander und zusammen: das Spiel kennt die Geste nicht, die offene Karte zoomt damit. */
@Mixin(Window.class)
public abstract class WindowMixin {
    @Inject(method = "handleEvent", at = @At("HEAD"))
    private void milosmap$pinch(SDL_Event event, CallbackInfo info) {
        if (event.type() != SDLEvents.SDL_EVENT_PINCH_UPDATE) return;
        float scale = event.pinch().scale();
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.gui.screen() instanceof MapScreen map) map.pinch(scale);
        });
    }
}
