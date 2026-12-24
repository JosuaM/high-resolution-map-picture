package io.github.josuam.highresmap;

import java.util.List;
import io.github.josuam.highresmap.feature.Features;
import io.github.josuam.highresmap.share.core.NetStats;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;

/**
 * What stands on the screen while you play, only when you asked for it: the progress of an image or import you started, the
 * gap display of your goal area and the network display.
 */
final class Hud {
    private static boolean wasRendering;
    private static long finished;

    private Hud() {}

    static void draw(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        // Beim Tippen im Chat bleibt alles stehen (die Minimap soll dabei nicht verschwinden).
        if (!Settings.enabled || mc.player == null || mc.gui.screen() != null && !(mc.gui.screen() instanceof ChatScreen)) return;
        Features.each(feature -> feature.hud(g));
        if (Settings.network) network(g, mc.font, g.guiWidth());
        Font font = mc.font;
        int y = 4;
        if (!Settings.hud || HighResMapClient.store() == null) {
            if (Settings.messung) messung(g, font, y);
            return;
        }
        long now = System.currentTimeMillis();
        boolean rendering = HighResMapClient.rendering;
        if (wasRendering && !rendering) finished = now;
        wasRendering = rendering;
        if (rendering || now - finished < 8000) {
            Component text = HighResMapClient.renderLine();
            if (!text.getString().isEmpty()) {
                int color = rendering ? 0xFFFFD060 : HighResMapClient.renderFailed ? 0xFFFF9090 : 0xFFB0E0B0;
                g.fill(2, y - 1, 6 + font.width(text), y + 9, 0x90101820);
                g.text(font, text, 4, y, color);
                y += 13;
            }
        }
        Component target = Guide.compactLine();
        if (target != null) {
            // Nur ein schlanker dunkler Hinweis: Zielsymbol, Richtung und Entfernung ohne große HUD-Fläche.
            int w = font.width(target);
            g.fill(2, y - 1, 22 + w, y + 13, 0xB0101820);
            Icons.draw(g, "target", 5, y + 1);
            g.text(font, target, 20, y + 2, 0xFFFFF080);
            y += 15;
        }
        if (Settings.messung) messung(g, font, y);
    }

    /** The measuring values of the map speed, one small line each, below everything else at the top left. */
    private static void messung(GuiGraphicsExtractor g, Font font, int y) {
        List<String> lines = Messung.zeilen();
        int w = 0;
        for (String line : lines) w = Math.max(w, font.width(line));
        g.fill(2, y - 1, 6 + w, y + lines.size() * 10 - 1, 0x90101820);
        for (String line : lines) {
            g.text(font, line, 4, y, 0xFFC0D8E8);
            y += 10;
        }
    }

    /** Sent (green, upwards) and received (blue, downwards) over the last minutes, two seconds per column, at the top right. */
    private static void network(GuiGraphicsExtractor g, Font font, int screen) {
        int columns = NetStats.SECONDS / 2, half = 16, w = columns + 4, x = screen - w - 4, y = 4;
        long now = System.currentTimeMillis() / 1000;
        long[][] values = new long[columns][2];
        long most = 1024; // an almost silent line stays flat
        for (int i = 0; i < columns; i++) {
            long[] a = NetStats.at(now, 2 * i + 1), b = NetStats.at(now, 2 * i + 2);
            values[i][0] = a[0] + b[0];
            values[i][1] = a[1] + b[1];
            most = Math.max(most, Math.max(values[i][0], values[i][1]));
        }
        double upRate = 0, downRate = 0;
        for (int ago = 1; ago <= 5; ago++) {
            long[] one = NetStats.at(now, ago);
            upRate += one[0] / 5.0;
            downRate += one[1] / 5.0;
        }
        long[] total = NetStats.total();
        String rate = "↑ " + NetStats.text(upRate) + "/s  ↓ " + NetStats.text(downRate) + "/s";
        String sum = "Σ ↑ " + NetStats.text(total[0]) + "  ↓ " + NetStats.text(total[1]);
        g.fill(x, y, x + w, y + 2 * half + 24, 0xB0101820);
        g.text(font, rate, x + 2, y + 2, 0xFFFFFFFF);
        int mid = y + 12 + half;
        g.fill(x + 2, mid, x + 2 + columns, mid + 1, 0xFF40505F);
        for (int i = 0; i < columns; i++) {
            int column = x + 2 + columns - 1 - i; // the newest on the right
            int up = (int) Math.ceil(values[i][0] * (double) half / most), down = (int) Math.ceil(values[i][1] * (double) half / most);
            if (up > 0) g.fill(column, mid - up, column + 1, mid, 0xFF60E080);
            if (down > 0) g.fill(column, mid + 1, column + 1, mid + 1 + down, 0xFF50B0FF);
        }
        g.text(font, sum, x + 2, y + 2 * half + 14, 0xFFB0C0D0);
    }
}
