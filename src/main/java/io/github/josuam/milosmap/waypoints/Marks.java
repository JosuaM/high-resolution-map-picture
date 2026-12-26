package io.github.josuam.milosmap.waypoints;

import io.github.josuam.milosmap.ServerRules;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.feature.Cached;
import io.github.josuam.milosmap.share.Members;
import io.github.josuam.milosmap.tasks.Tasks;
import java.util.ArrayList;
import java.util.List;

/**
 * Wegpunkte und Todespunkte als einfache Marken, für die Minimap und die Markierungen in der Welt. Dieselben Objekte des
 * Kartenservers wie auf der großen Karte, nur gelesen.
 */
public final class Marks {
    /** {@code y} ist {@code null} ohne bekannte Höhe; {@code set} ist leer bei Todespunkten. */
    public record Mark(int x, Integer y, int z, String name, int color, boolean death, String set) {}

    private static final Cached<List<Mark>> MARKS = new Cached<>();

    private Marks() {}

    /** Nur für den Spieltest: Marken ohne Kartenserver. */
    private static volatile List<Mark> forTest;

    public static void useForTest(List<Mark> marks) {
        forTest = marks;
    }

    static boolean testing() {
        return forTest != null;
    }

    /** Alles, was die große Karte auf dieser Dimension ({@code overworld}, {@code nether}, {@code end}) zeigt. */
    public static List<Mark> in(String dimension) {
        if (ServerRules.blocked(ServerRules.Block.WAYPOINTS)) return List.of();
        if (forTest != null) return forTest;
        if (dimension == null) return List.of();
        List<Mark> own = OwnPointsFeature.marks(dimension, Waypoints.shown(), Settings.deathsInWorld);
        if (!Waypoints.connected()) return own;
        boolean waypoints = Waypoints.shown(), deaths = Members.member() && "on".equals(Settings.option("deathLayer", "on"));
        List<Mark> server = MARKS.get(() -> read(dimension, waypoints, deaths), dimension, Members.objects().revision(), Members.world(),
                Members.role(), waypoints, deaths);
        return joined(server, own);
    }

    /** Ein eigener Todespunkt, den auch der Kartenserver kennt, steht nur einmal da. */
    private static List<Mark> joined(List<Mark> server, List<Mark> own) {
        if (own.isEmpty()) return server;
        List<Mark> all = new ArrayList<>(server);
        for (Mark mark : own) {
            if (!mark.death() || server.stream().noneMatch(s -> s.death() && Math.abs(s.x() - mark.x()) <= 2 && Math.abs(s.z() - mark.z()) <= 2)) {
                all.add(mark);
            }
        }
        return all;
    }

    private static List<Mark> read(String dimension, boolean waypoints, boolean deaths) {
        List<Mark> marks = new ArrayList<>();
        if (waypoints) {
            for (Points.Point point : Waypoints.points()) {
                Points.Pos pos = point.at(dimension);
                if (pos != null) {
                    marks.add(new Mark(pos.x(), pos.y(), pos.z(), point.title(), 0xFF000000 | Colors.rgb(Colors.of(point.color())),
                            false, point.group()));
                }
            }
        }
        if (deaths) marks.addAll(deaths(dimension));
        return List.copyOf(marks);
    }

    /** Die Todespunkte dieser Welt und Dimension. */
    static List<Mark> deaths(String dimension) {
        if (ServerRules.blocked(ServerRules.Block.WAYPOINTS)) return List.of();
        if (forTest != null) return forTest.stream().filter(Mark::death).toList();
        List<Mark> own = OwnPointsFeature.marks(dimension, false, true);
        if (!Members.member()) return own;
        List<Mark> marks = new ArrayList<>();
        for (var object : Members.objects().of("death")) {
            Tasks.Death death = Tasks.death(object);
            if (death != null && dimension.equals(death.dimension())
                    && (death.world() == null || Members.world() == null || death.world().equals(Members.world()))) {
                marks.add(new Mark(death.x(), death.y(), death.z(), death.name(), 0xFFB03030, true, ""));
            }
        }
        return joined(marks, own);
    }
}
