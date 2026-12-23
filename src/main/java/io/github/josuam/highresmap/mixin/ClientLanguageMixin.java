package io.github.josuam.highresmap.mixin;

import io.github.josuam.highresmap.ModLanguage;
import net.minecraft.client.resources.language.ClientLanguage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Die fest gewählte Sprache der Mod gilt nur für ihre eigenen Schlüssel; alles andere bleibt, wie das Spiel es sagt. */
@Mixin(ClientLanguage.class)
public abstract class ClientLanguageMixin {
    @Inject(method = "getOrDefault", at = @At("HEAD"), cancellable = true)
    private void hrmp$chosenLanguage(String key, String fallback, CallbackInfoReturnable<String> result) {
        String own = ModLanguage.get(key);
        if (own != null) result.setReturnValue(own);
    }
}
