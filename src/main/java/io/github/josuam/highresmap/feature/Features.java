package io.github.josuam.highresmap.feature;

import java.util.HashSet;
import java.util.Set;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.commands.TeamCommands;
import io.github.josuam.highresmap.daynight.DayNightFeature;
import io.github.josuam.highresmap.drawing.DrawingFeature;
import io.github.josuam.highresmap.friends.FriendsFeature;
import io.github.josuam.highresmap.help.HelpFeature;
import io.github.josuam.highresmap.inbox.InboxFeature;
import io.github.josuam.highresmap.minimap.MinimapFeature;
import io.github.josuam.highresmap.report.ReportFeature;
import io.github.josuam.highresmap.stats.StatsFeature;
import io.github.josuam.highresmap.tasks.TaskFeature;
import io.github.josuam.highresmap.trail.TrailFeature;
import io.github.josuam.highresmap.waypoints.Waypoints;
import java.util.List;
import java.util.function.Consumer;

/** Die Liste aller Funktionen. Ein Fehler in einer hält die anderen und das Spiel nicht auf. */
public final class Features {
    private static final List<Feature> ALL = List.of(new TeamCommands(), new Waypoints(), new ReportFeature(), new FriendsFeature(),
            new InboxFeature(), new DrawingFeature(), new DayNightFeature(), new TaskFeature(),
            new TrailFeature(), new HelpFeature(), new MinimapFeature(), new StatsFeature());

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
        if (reported.add(part.getClass().getName())) HighResMapClient.LOG.warn("Part of the mod failed: {}", part.getClass().getSimpleName(), e);
    }
}
