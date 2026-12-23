package io.github.josuam.highresmap.feature;

import java.util.Arrays;
import java.util.function.Supplier;

/**
 * Ein Ergebnis, das erst neu gerechnet wird, wenn sich etwas ändert, wovon es abhängt. Für alles, was die Karte oder das HUD in
 * jedem Bild fragen und was aus den Objekten der Karte gelesen wird: Das Lesen aller Punkte je Bild ließ die Karte stocken.
 * Nur vom Spiel-Thread benutzen.
 */
public final class Cached<T> {
    private Object[] from;
    private T value;

    public T get(Supplier<T> make, Object... dependsOn) {
        if (from == null || !Arrays.equals(from, dependsOn)) {
            value = make.get();
            from = dependsOn;
        }
        return value;
    }
}
