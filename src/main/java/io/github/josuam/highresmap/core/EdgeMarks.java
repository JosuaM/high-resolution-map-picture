package io.github.josuam.highresmap.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;

/** Die Marken am Kartenrand für das, was außerhalb liegt: wo sie sitzen und welche als eine erscheinen. */
public final class EdgeMarks {
    private EdgeMarks() {}

    /**
     * Wo die Marke des Punktes {@code x, z} liegt: auf dem Rand des freien Rechtecks, auf dem Weg dorthin von
     * {@code fromX, fromZ} (der Kartenmitte). Mit Seitenfeld auf schmalem Schirm kann diese Mitte außerhalb des
     * Rechtecks liegen; dann gilt dessen eigene Mitte. {@code null}, wenn es keinen Weg gibt (der Punkt ist der Start).
     */
    public static double[] place(double x, double z, double fromX, double fromZ, double minX, double maxX, double minZ, double maxZ) {
        if (fromX <= minX || fromX >= maxX) fromX = (minX + maxX) / 2;
        if (fromZ <= minZ || fromZ >= maxZ) fromZ = (minZ + maxZ) / 2;
        double dx = x - fromX, dz = z - fromZ;
        if (dx == 0 && dz == 0) return null;
        double sx = dx == 0 ? Double.POSITIVE_INFINITY : ((dx < 0 ? minX : maxX) - fromX) / dx;
        double sz = dz == 0 ? Double.POSITIVE_INFINITY : ((dz < 0 ? minZ : maxZ) - fromZ) / dz;
        double scale = Math.min(sx, sz);
        return new double[] {fromX + dx * scale, fromZ + dz * scale};
    }

    /**
     * Der erste einer Gruppe gibt ihr den Platz; die anderen liegen in beiden Richtungen näher als {@code apart} an ihm.
     * So sind die Plätze zweier Gruppen immer mindestens {@code apart} voneinander entfernt.
     */
    public static <T> List<List<T>> group(List<T> items, ToDoubleFunction<T> x, ToDoubleFunction<T> z, double apart) {
        List<List<T>> groups = new ArrayList<>();
        for (T item : items) {
            List<T> home = null;
            for (List<T> group : groups) {
                T first = group.get(0);
                if (Math.abs(x.applyAsDouble(item) - x.applyAsDouble(first)) < apart && Math.abs(z.applyAsDouble(item) - z.applyAsDouble(first)) < apart) {
                    home = group;
                    break;
                }
            }
            if (home == null) groups.add(home = new ArrayList<>());
            home.add(item);
        }
        return groups;
    }
}
