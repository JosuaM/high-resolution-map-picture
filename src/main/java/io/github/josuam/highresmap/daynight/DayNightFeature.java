package io.github.josuam.highresmap.daynight;

import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.Icons;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.MapView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * Tag und Nacht auf der Karte: ein kleines Symbol unten rechts, Sonne oder Mond, mit der Uhrzeit der Minecraft-Welt beim
 * Darüberfahren. Die Zeit ist die, die der Client vom Server hat; Nether und End haben keine.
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

    @Override
    // Unter dem Seitenfeld: Das darf das Symbol verdecken.
    public void draw(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        Minecraft mc = Minecraft.getInstance();
        if (!shown() || mc.level == null || !Names.dimensionOf(view.layer()).endsWith("overworld")) return;
        long ticks = Math.floorMod(mc.level.getOverworldClockTime(), 24000L);
        // Über der Zeile mit den Koordinaten.
        int x = view.width() - BOX - 6, y = view.height() - 22 - BOX;
        GuiStyle.inset(g, x, y, BOX, BOX, false, false);
        Icons.draw(g, night(ticks) ? "night" : "sun", x + 3, y + 3);
        if (mouseX >= x && mouseX < x + BOX && mouseY >= y && mouseY < y + BOX) {
            String words = Component.translatable(night(ticks) ? "hrmp_daynight.night" : "hrmp_daynight.day", clock(ticks)).getString();
            GuiStyle.tooltip(g, view.font(), words, mouseX - view.font().width(words) - 14, mouseY - 14, view.width(), view.height());
        }
    }
}
