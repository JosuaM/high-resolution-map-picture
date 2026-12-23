package com.terraformersmc.modmenu.api;

import net.minecraft.client.gui.screens.Screen;

/** Nur zum Übersetzen, siehe {@link ModMenuApi}. */
@FunctionalInterface
public interface ConfigScreenFactory<S extends Screen> {
    S create(Screen parent);
}
