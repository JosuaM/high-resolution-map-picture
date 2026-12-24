package io.github.josuam.highresmap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Minecraft-looking surfaces of the map screen: vanilla buttons and dark panels with a gray rim. */
public final class GuiStyle {
    private static final Identifier BUTTON = Identifier.fromNamespaceAndPath("minecraft", "widget/button");
    private static final Identifier BUTTON_HIGHLIGHTED = Identifier.fromNamespaceAndPath("minecraft", "widget/button_highlighted");
    private static final Identifier BUTTON_DISABLED = Identifier.fromNamespaceAndPath("minecraft", "widget/button_disabled");

    public static final int WHITE = 0xFFFFFFFF;
    public static final int MUTED = 0xFFB0B0B0;
    public static final int GOOD = 0xFF80E090;
    public static final int BAD = 0xFFE0A0A0;
    public static final int ACCENT = 0xFF55FFFF;

    private GuiStyle() {}

    /** Der Klickton des Spiels, für alles, was wie ein Knopf wirkt. */
    public static void clickSound() {
        AbstractWidget.playButtonClickSound(Minecraft.getInstance().getSoundManager());
    }

    /** A normal button of the game. {@code active false} uses the disabled, darker sprite. */
    public static void button(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hovered, boolean active) {
        Identifier sprite = !active ? BUTTON_DISABLED : hovered ? BUTTON_HIGHLIGHTED : BUTTON;
        Compat.sprite(g, sprite, x, y, w, h);
    }

    /** The dark Minecraft menu surface: almost black, with a light gray outer rim and a dark inner rim. */
    public static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0xF0101010);
        g.outline(x, y, w, h, 0xFF8A8A8A);
        if (w > 2 && h > 2) g.outline(x + 1, y + 1, w - 2, h - 2, 0xFF303030);
    }

    /** A dark clickable row, as Minecraft's small selection menus use it. */
    public static void inset(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hovered, boolean chosen) {
        g.fill(x, y, x + w, y + h, chosen ? 0xFF203040 : hovered ? 0xFF252525 : 0xFF101010);
        g.outline(x, y, w, h, hovered || chosen ? 0xFFA0A0A0 : 0xFF505050);
    }

    /** One square button with one of the mod's Material icons in the middle. */
    public static void iconButton(GuiGraphicsExtractor g, int x, int y, String symbol, boolean hovered, boolean chosen) {
        button(g, x, y, 20, 20, hovered || chosen, true);
        Icons.draw(g, symbol, x + 4, y + 4);
    }

    /** Small black tooltip with a gray rim. */
    public static void tooltip(GuiGraphicsExtractor g, Font font, String words, int x, int y, int screenWidth, int screenHeight) {
        int w = font.width(words) + 8, h = 14;
        x = Math.max(2, Math.min(x, screenWidth - w - 2));
        y = Math.max(2, Math.min(y, screenHeight - h - 2));
        panel(g, x, y, w, h);
        g.text(font, words, x + 4, y + 3, WHITE);
    }
}
