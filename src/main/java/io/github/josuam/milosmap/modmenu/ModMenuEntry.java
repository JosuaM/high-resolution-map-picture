package io.github.josuam.milosmap.modmenu;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import io.github.josuam.milosmap.MilosMapClient;

/** Der Knopf im Mod Menu. Wird nur geladen, wenn Mod Menu installiert ist. */
public final class ModMenuEntry implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return MilosMapClient::homeScreen;
    }
}
