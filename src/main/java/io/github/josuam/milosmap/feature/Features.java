package io.github.josuam.milosmap.feature;

import java.util.HashSet;
import java.util.Set;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.commands.TeamCommands;
import io.github.josuam.milosmap.daynight.DayNightFeature;
import io.github.josuam.milosmap.drawing.DrawingFeature;
import io.github.josuam.milosmap.friends.FriendsFeature;
import io.github.josuam.milosmap.help.HelpFeature;
import io.github.josuam.milosmap.inbox.InboxFeature;
import io.github.josuam.milosmap.minimap.MinimapFeature;
import io.github.josuam.milosmap.report.ReportFeature;
import io.github.josuam.milosmap.stats.StatsFeature;
import io.github.josuam.milosmap.tasks.TaskFeature;
import io.github.josuam.milosmap.trail.TrailFeature;
import io.github.josuam.milosmap.waypoints.Waypoints;
import java.util.List;
import java.util.function.Consumer;

/** Die Liste aller Funktionen. Ein Fehler in einer hält die anderen und das Spiel nicht auf. */
public final class Features {
    private static final List<Feature> ALL = List.of(new TeamCommands(), new Waypoints(), new ReportFeature(), new FriendsFeature(),
            new InboxFeature(), new DrawingFeature(), new DayNightFeature(), new TaskFeature(),
            new TrailFeature(), new HelpFeature(), new MinimapFeature(), new StatsFeature(),
            new io.github.josuam.milosmap.radar.RadarFeature(), new io.github.josuam.milosmap.xaero.XaeroOffer(), new io.github.josuam.milosmap.waypoints.OwnPointsFeature());

    private Features() {}

    public static List<Feature> all() { return ALL; }

    /** Für alle, solange die Mod eingeschaltet ist. */
    public static void each(Consumer<Feature> call) {
        if (!Settings.enabled) return;
        for (Feature feature : ALL) {
            try {
                call.accept(feature);
            } catch (RuntimeException e) {
                failed(feature, e);
            }
        }
    }

    private static final Set<String> reported = new HashSet<>();

    /** Ein Fehler steht einmal im Log, nicht in jedem Bild. */
    public static void failed(Object part, RuntimeException e) {
        if (reported.add(part.getClass().getName())) MilosMapClient.LOG.warn("Part of the mod failed: {}", part.getClass().getSimpleName(), e);
    }
}
