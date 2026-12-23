package io.github.josuam.highresmap.waypoints;

import java.util.List;

/**
 * Was die Mod von Xaeros Minimap braucht. {@code world} ist Xaeros Schlüssel der Welt, in der man gerade steht (je
 * Dimension eine eigene). Im Selbsttest steht eine Nachbildung dahinter.
 */
public interface Minimap {
    /** Ein Wegpunkt, wie er in Xaero steht. {@code y} {@code null}: ohne Höhe. {@code color}: Xaeros Farbnummer. */
    record Mark(int x, Integer y, int z, String name, int color) {}

    /** {@code null}, solange Xaero fehlt oder noch keine Welt kennt. */
    String world();

    /** Die Sets der Welt, in der man steht. */
    List<String> sets();

    /** Ob genau dieser Wegpunkt so im Set steht. */
    boolean contains(String world, String set, Mark mark);

    boolean add(String world, String set, Mark mark);

    boolean remove(String world, String set, Mark mark);

    /** Schreibt die geänderte Welt in Xaeros Dateien. */
    void save(String world);
}
