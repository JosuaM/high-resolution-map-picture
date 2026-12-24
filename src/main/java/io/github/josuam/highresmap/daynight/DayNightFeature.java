package io.github.josuam.highresmap.daynight;

import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.MapView;
import net.minecraft.client.Minecraft;

/**
 * Tag und Nacht auf der Karte: oben rechts Sonne oder Mond, „Tag“ oder „Nacht“ und die Uhrzeit der Minecraft-Welt. Die Zeit ist die, die der Client vom Server hat; Nether und End haben keine.
 */
public final class DayNightFeature implements Feature {
    private static final String OPTION = "dayNight";
    private static final int BOX = 18;

    private static boolean shown() {
        return !"off".equals(Settings.option(OPTION, "on"));
    }

    /** Von den Ticks, an denen man schlafen kann, bis zum Morgen. */
    public static boolean night(long ticks) {
        return ticks >= 12542 && ticks < 23460;
    }

    /** {@code HH:mm}; Tick 0 ist 6 Uhr. */
    public static String clock(long ticks) {
        long minutes = (Math.floorMod(ticks, 24000L) * 60 / 1000 + 6 * 60) % (24 * 60);
        return String.format("%02d:%02d", minutes / 60, minutes % 60);
    }

    @Override
    public void settings(SidePanel panel) {
        panel.toggle("day_night", "hrmp_daynight.show", DayNightFeature::shown,
                () -> Settings.setOption(OPTION, shown() ? "off" : null));
    }

    /** Die Tageszeit für die Anzeige, oder {@code null}: abgeschaltet oder keine Zeit (Nether, End). */
    public static Long ticks(MapView view) {
        Minecraft mc = Minecraft.getInstance();
        if (!shown() || mc.level == null || !Names.dimensionOf(view.layer()).endsWith("overworld")) return null;
        return Math.floorMod(mc.level.getOverworldClockTime(), 24000L);
    }
}
