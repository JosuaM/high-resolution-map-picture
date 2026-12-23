package io.github.josuam.highresmap.feature;

/**
 * Wo mit der rechten Maustaste geklickt wurde. {@code selection}: das gewählte Rechteck {x1, z1, x2, z2}, wenn der Klick darin
 * liegt oder es gerade gezogen wurde, sonst {@code null}. {@code dragged}: das Menü folgt auf das Ziehen eines Rechtecks.
 */
public record MapPoint(int blockX, int blockZ, int screenX, int screenY, String layer, int[] selection, boolean dragged) {}
