package com.terraformersmc.modmenu.api;

/**
 * Nur zum Übersetzen: der Teil der Schnittstelle von Mod Menu, den die Mod benutzt, ohne Mod Menu als Abhängigkeit
 * herunterzuladen. Kommt nicht in die JAR (build.gradle); im Spiel gilt die echte Schnittstelle aus Mod Menu.
 */
public interface ModMenuApi {
    default ConfigScreenFactory<?> getModConfigScreenFactory() {
        return screen -> null;
    }
}
