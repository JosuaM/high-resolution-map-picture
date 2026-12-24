package io.github.josuam.highresmap;

import io.github.josuam.highresmap.feature.Features;
import io.github.josuam.highresmap.feature.PanelTab;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * The one floating Minecraft-style window of the map screen: its frame, scrolling, input and the building blocks. What is in it
 * comes from the {@link PanelTab} that is open, one class per tab.
 */
public final class SidePanel {
    public static final int WIDTH = 220, ROW = 20, GAP = 3, PAD = 7, INNER = WIDTH - 2 * PAD;
    private static final int MARGIN = 8, TOP = 34, HEADER = 24;
    /** Platz für die Knopfspalte am rechten Rand ({@code MapScreen}). */
    public static final int RAIL = 28;
    private static final int WHITE = GuiStyle.WHITE, MUTED = GuiStyle.MUTED;

    @FunctionalInterface
    public interface Painter {
        void paint(GuiGraphicsExtractor g, int x, int y, int w, boolean hovered);
    }

    /** One thing in the panel. {@code press} gets where it was hit, from 0 (left) to 1 (right); sliders are also dragged. */
    private record Element(String id, int x, int y, int w, int h, Painter painter, DoubleConsumer press, boolean drag, String tip) {}

    private record Field(EditBox box, int y) {}

    private final MapScreen screen;
    private final Font font = Minecraft.getInstance().font;
    /** Die Reiter dieses Kartenschirms. */
    private final List<PanelTab> tabs;
    /** The open tab, or {@code null}: no window. */
    private PanelTab section;
    /** The elements that scroll, and those that always stay (the close cross of the window). */
    private final List<Element> content = new ArrayList<>(), fixed = new ArrayList<>();
    private final List<Field> fields = new ArrayList<>();
    private int y, scroll, height;
    private Element dragged;
    /** What waits for a second click. */
    private String confirm = "";

    SidePanel(MapScreen screen, List<PanelTab> tabs) {
        this.screen = screen;
        this.tabs = tabs;
    }

    // ----- Layout ----------------------------------------------------------------------------------------------------------

    public MapScreen screen() { return screen; }

    /** Die Reiter, die es gerade gibt, in der Reihenfolge der Leiste. */
    List<PanelTab> tabs() {
        return tabs.stream().filter(PanelTab::available).toList();
    }

    /** The open tab, or {@code null}. */
    PanelTab section() { return section; }

    boolean shows(PanelTab tab) { return section == tab; }

    /** Opens the tab with this id; an unknown or unavailable one (and {@code ""}) closes the window. */
    public void show(String id) {
        select(id);
        screen.rebuild();
    }

    /** The same while the screen is being built anyway. */
    void select(String id) {
        leave();
        section = null;
        for (PanelTab tab : tabs()) if (tab.id().equals(id)) section = tab;
        scroll = 0;
        confirm = "";
    }

    public void close() { show(""); }

    public void rebuild() { screen.rebuild(); }

    /** What applies only now that the section is left or the map is closed. */
    void leave() {
        if (section != null) section.leave(this);
    }

    private boolean wide() {
        return section != null && section.wide();
    }

    /** Breite des Fensters: schmal, oder fast der ganze Schirm. */
    public int width() {
        return wide() ? Math.max(WIDTH, screen.width - 2 * MARGIN - RAIL) : WIDTH;
    }

    private int top() {
        return wide() ? 6 : TOP;
    }

    private int left() {
        return wide() ? MARGIN : Math.max(4, screen.width - WIDTH - MARGIN - RAIL);
    }

    /** The screen position of a place {@code offset} pixels from the left edge of the window. */
    public int x(int offset) {
        return left() + offset;
    }

    /** Setzt die nächste Zeile (für Spalten nebeneinander). */
    public void moveTo(int line) { y = line; }

    /** Where the next building block goes. */
    public int y() { return y; }

    /** Leaves room, after building blocks that do not do it themselves. */
    public void gap(int pixels) { y += pixels; }

    /** So hoch ist das Fenster ohne Überschrift: was hier passt, muss nicht gescrollt werden. */
    public int viewHeight() {
        return height - HEADER;
    }

    /** Builds what belongs to the current section; called whenever the screen is (re)built. */
    void build(int screenHeight) {
        content.clear();
        fixed.clear();
        fields.clear();
        dragged = null;
        y = 0;
        // A tab may disappear while it is open (a right that was taken away, a world that was left).
        if (section != null && !section.available()) section = null;
        height = Math.max(120, screenHeight - top() - MARGIN);
        if (section == null) return;
        try {
            section.build(this);
        } catch (RuntimeException e) {
            Features.failed(section, e);
        }
        fixed.add(iconElement("panel_close", x(width() - PAD - 20), top() + 2, "clear", "high_resolution_map_picture.panel.close", this::close));
        scroll = Math.max(0, Math.min(scroll, y - viewHeight()));
        placeFields();
    }

    // ----- The building blocks ----------------------------------------------------------------------------------------------

    /** Anything of your own, at {@code offset} pixels from the left edge, in the current line; the line is not advanced. */
    public void row(String id, int offset, int w, int h, Painter painter, DoubleConsumer press, String tip) {
        content.add(new Element(id, x(offset), y, w, h, painter, press, false, tip));
    }

    public void heading(String key) {
        content.add(new Element(key, x(PAD), y, INNER, 10, (g, left, top, w, hovered) -> g.text(font, text(key), left, top + 1, MUTED), null, false, null));
        y += 12;
    }

    /** Ein Knopf an beliebiger Stelle der Zeile; die Zeile bleibt. */
    public void buttonAt(String id, String symbol, String key, int offset, int w, Runnable action, BooleanSupplier active, boolean chosen) {
        boolean translated = translated(key);
        content.add(new Element(id, x(offset), y, w, ROW, (g, left, top, ww, hovered) -> {
            boolean on = active == null || active.getAsBoolean();
            GuiStyle.button(g, left, top, ww, ROW, hovered || chosen, on);
            label(g, symbol, translated ? text(key) : key, left, top, ww, !on ? 0xFF606060 : chosen ? GuiStyle.ACCENT : WHITE);
        }, at -> { if (active == null || active.getAsBoolean()) action.run(); }, false, null));
    }

    /** Veränderlicher Text an beliebiger Stelle; die Zeile bleibt. */
    public void textAt(Supplier<String> words, IntSupplier color, int offset, int w, int lines) {
        content.add(new Element("text", x(offset), y, w, lines * 10, (g, left, top, ww, hovered) -> {
            List<String> rows = wrap(words.get(), ww);
            for (int i = 0; i < Math.min(lines, rows.size()); i++) g.text(font, rows.get(i), left, top + 1 + i * 10, color.getAsInt());
        }, null, false, null));
    }

    /** A thin line between the groups. */
    public void divider() {
        content.add(new Element("divider", x(PAD), y + 1, INNER, 5, (g, left, top, w, hovered) -> g.fill(left, top + 2, left + w, top + 3, 0xFF707070), null, false, null));
        y += 7;
    }

    /** Text that does not change while it is shown: it takes only the room it needs. */
    public void note(String words) {
        paragraph(() -> words, () -> MUTED, Math.max(1, wrap(words, INNER).size()));
    }

    /** The same in a colour of your own. */
    public void note(String words, int color) {
        paragraph(() -> words, () -> color, Math.max(1, wrap(words, INNER).size()));
    }

    /** Text of up to {@code lines} lines that may change while the panel is open; the room for all of them is kept. */
    public void paragraph(Supplier<String> words, IntSupplier color, int lines) {
        content.add(new Element("text", x(PAD), y, INNER, lines * 10, (g, left, top, w, hovered) -> {
            List<String> rows = wrap(words.get(), w);
            for (int i = 0; i < Math.min(lines, rows.size()); i++) g.text(font, rows.get(i), left, top + 1 + i * 10, color.getAsInt());
        }, null, false, null));
        y += lines * 10 + GAP;
    }

    /** A button over the whole width. {@code key}: a translation key of the mod, or the words themselves. */
    public void button(String id, String symbol, String key, Runnable action, BooleanSupplier active) {
        boolean translated = translated(key);
        content.add(new Element(id, x(PAD), y, INNER, ROW, (g, left, top, w, hovered) -> {
            boolean on = active == null || active.getAsBoolean();
            GuiStyle.button(g, left, top, w, ROW, hovered, on);
            label(g, symbol, translated ? text(key) : key, left, top, w, on ? WHITE : 0xFF606060);
        }, at -> { if (active == null || active.getAsBoolean()) action.run(); }, false, null));
        y += ROW + GAP;
    }

    public void button(String id, String symbol, String label, Runnable action) {
        button(id, symbol, label, action, null);
    }

    private static boolean translated(String key) {
        return key.startsWith(HighResMapClient.MOD_ID + ".") || key.startsWith("hrmp_");
    }

    /** One half-width button; the caller advances with {@link #gap} after a pair. */
    public void halfButton(String id, String symbol, String keyOrLabel, Runnable action, BooleanSupplier active, boolean right) {
        boolean translated = translated(keyOrLabel);
        content.add(new Element(id, x(right ? PAD + INNER / 2 + 2 : PAD), y, INNER / 2 - 2, ROW, (g, left, top, w, hovered) -> {
            boolean on = active == null || active.getAsBoolean();
            GuiStyle.button(g, left, top, w, ROW, hovered, on);
            label(g, symbol, translated ? text(keyOrLabel) : keyOrLabel, left, top, w, on ? WHITE : 0xFF606060);
        }, at -> { if (active == null || active.getAsBoolean()) action.run(); }, false, null));
    }

    /** One of two buttons next to each other, the chosen one marked; the caller advances with {@link #gap} after the pair. */
    public void choice(String id, String key, boolean chosen, Runnable action, boolean right) {
        content.add(new Element(id, x(right ? PAD + INNER / 2 + 1 : PAD), y, INNER / 2 - 1, ROW, (g, left, top, w, hovered) -> {
            GuiStyle.button(g, left, top, w, ROW, hovered || chosen, true);
            center(g, font.plainSubstrByWidth(text(key), w - 4), left, top + 6, w, chosen ? GuiStyle.ACCENT : WHITE);
        }, f -> action.run(), false, null));
    }

    /** One small square icon button in an evenly spread row; the caller advances with {@link #gap}. */
    public void actionIcon(String id, String symbol, String tip, Runnable action, int index, int count) {
        int step = count <= 1 ? 0 : (INNER - 20) / (count - 1);
        content.add(new Element(id, x(PAD + index * step), y, 20, ROW, (g, left, top, w, hovered) ->
                GuiStyle.iconButton(g, left, top, symbol, hovered, false), at -> action.run(), false, tip));
    }

    /** A small square icon button at {@code offset} pixels from the left edge, in the current line. */
    public void icon(String id, int offset, String symbol, String tip, Runnable action) {
        content.add(iconElement(id, x(offset), y, symbol, tip, action));
    }

    private Element iconElement(String id, int x, int top, String symbol, String tip, Runnable action) {
        return new Element(id, x, top, 20, ROW, (g, left, ay, w, hovered) ->
                GuiStyle.iconButton(g, left, ay, symbol, hovered, false), f -> action.run(), false, tip);
    }

    /** Whether {@code id} waits for its second click. */
    public boolean asked(String id) { return confirm.equals(id); }

    /** {@code true}: this was the second click, do it. Otherwise it is noted and waits for one. */
    public boolean secondClick(String id) {
        if (!confirm.equals(id)) { confirm = id; return false; }
        confirm = "";
        return true;
    }

    /** Nothing waits for a second click any more. */
    public void unask() { confirm = ""; }

    /** A button that asks for a second click before it does something you cannot take back with one. */
    public void confirmed(String id, String symbol, String key, Runnable action) {
        content.add(new Element(id, x(PAD), y, INNER, ROW, (g, left, top, w, hovered) -> {
            boolean asked = asked(id);
            GuiStyle.button(g, left, top, w, ROW, hovered || asked, true);
            if (asked) g.outline(left, top, w, ROW, 0xFFFF6060);
            label(g, symbol, text(asked ? "high_resolution_map_picture.panel.sure" : key), left, top, w, WHITE);
        }, at -> { if (secondClick(id)) action.run(); }, false, null));
        y += ROW + GAP;
    }

    public void toggle(String id, String key, BooleanSupplier on, Runnable action) {
        toggle(id, key, on, action, null);
    }

    public void toggle(String id, String key, BooleanSupplier on, Runnable action, String tip) {
        content.add(new Element(id, x(PAD), y, INNER, ROW, (g, left, top, w, hovered) -> {
            GuiStyle.button(g, left, top, w, ROW, hovered, true);
            g.text(font, font.plainSubstrByWidth(text(key), w - 38), left + 7, top + 6, WHITE);
            boolean is = on.getAsBoolean();
            int sx = left + w - 27;
            g.fill(sx, top + 6, sx + 18, top + 14, is ? 0xFF3FA43F : 0xFF303030);
            g.outline(sx, top + 6, 18, 8, 0xFF101010);
        }, at -> action.run(), false, tip));
        y += ROW + GAP;
    }

    /** One half-width toggle; the caller advances with {@link #gap} after a pair. */
    public void halfToggle(String id, String key, BooleanSupplier on, Runnable action, boolean right) {
        content.add(new Element(id, x(right ? PAD + INNER / 2 + 2 : PAD), y, INNER / 2 - 2, ROW, (g, lx, top, ww, hovered) -> {
            GuiStyle.button(g, lx, top, ww, ROW, hovered, true);
            center(g, font.plainSubstrByWidth(text(key), ww - 28), lx, top + 6, ww - 24, WHITE);
            boolean is = on.getAsBoolean();
            int sx = lx + ww - 22;
            g.fill(sx, top + 6, sx + 14, top + 14, is ? 0xFF3FA43F : 0xFF303030);
            g.outline(sx, top + 6, 14, 8, 0xFF101010);
        }, at -> action.run(), false, null));
    }

    public void slider(String id, Supplier<String> words, double start, DoubleConsumer change) {
        double[] value = {Math.max(0, Math.min(1, start))};
        content.add(new Element(id, x(PAD), y, INNER, ROW + 2, (g, left, top, w, hovered) -> {
            GuiStyle.inset(g, left, top, w, ROW + 2, hovered, false);
            g.text(font, font.plainSubstrByWidth(words.get(), w - 10), left + 6, top + 3, WHITE);
            g.fill(left + 6, top + 16, left + w - 6, top + 18, 0xFF303030);
            int knob = left + 6 + (int) Math.round(value[0] * (w - 12));
            g.fill(left + 6, top + 16, knob, top + 18, 0xFF707070);
            g.fill(knob - 2, top + 13, knob + 2, top + 21, WHITE);
            g.outline(knob - 2, top + 13, 4, 8, 0xFF303030);
        }, at -> {
            // The pointer counts on the track, which starts a little inside.
            value[0] = Math.max(0, Math.min(1, (at * INNER - 6) / (INNER - 12)));
            change.accept(value[0]);
        }, true, null));
        y += ROW + 2 + GAP;
    }

    public void textBox(String hintKey, String value, int most, Consumer<String> changed) {
        field(box(hintKey, value, most, x(PAD), INNER, changed));
        y += ROW + GAP;
    }

    /** A text field of the screen at {@code x} (see {@link #x}); put it into the window with {@link #field}. */
    public EditBox box(String hintKey, String value, int most, int x, int w, Consumer<String> changed) {
        EditBox box = new EditBox(font, x, 0, w, ROW, Component.translatable(hintKey));
        box.setMaxLength(most);
        box.setValue(value);
        box.setHint(Component.translatable(hintKey));
        box.setResponder(changed);
        screen.add(box);
        return box;
    }

    /** Puts a text field into the current line, so that it scrolls with the rest. The line is not advanced. */
    public void field(EditBox box) {
        fields.add(new Field(box, y));
    }

    public Font font() { return font; }

    public void label(GuiGraphicsExtractor g, String symbol, String words, int x, int top, int w, int color) {
        if (symbol == null) {
            center(g, font.plainSubstrByWidth(words, w - 8), x, top + 6, w, color);
            return;
        }
        Icons.draw(g, symbol, x + 5, top + 4);
        g.text(font, font.plainSubstrByWidth(words, w - 28), x + 22, top + 6, color);
    }

    public void center(GuiGraphicsExtractor g, String words, int x, int top, int w, int color) {
        g.text(font, words, x + (w - font.width(words)) / 2, top, color);
    }

    public static String text(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    public List<String> wrap(String words, int w) {
        List<String> rows = new ArrayList<>();
        for (String line : words.split("\n")) {
            if (line.isEmpty()) continue;
            StringBuilder row = new StringBuilder();
            for (String word : line.split(" ")) {
                if (!row.isEmpty() && font.width(row + " " + word) > w) {
                    rows.add(row.toString());
                    row.setLength(0);
                }
                if (!row.isEmpty()) row.append(' ');
                // Ein Wort, das allein zu breit ist (eine Adresse etwa), wird getrennt statt über den Rand zu laufen.
                while (font.width(word) > w) {
                    String part = font.plainSubstrByWidth(word, w);
                    if (part.isEmpty()) break;
                    rows.add(part);
                    word = word.substring(part.length());
                }
                row.append(word);
            }
            rows.add(row.toString());
        }
        return rows;
    }

    // ----- Drawing and input ------------------------------------------------------------------------------------------------

    private void placeFields() {
        for (Field f : fields) {
            int top = top() + HEADER + f.y() - scroll;
            f.box().setY(top);
            f.box().setVisible(section != null && top >= top() + HEADER - 2 && top + ROW <= top() + HEADER + viewHeight() + 2);
        }
    }

    void tick() {
        if (section == null) return;
        try {
            section.tick(this);
        } catch (RuntimeException e) {
            Features.failed(section, e);
        }
    }

    /** The background and everything of the panel except the text fields, which the screen draws afterwards. */
    void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (section == null) return;
        int left = left();
        GuiStyle.panel(g, left, top(), width(), height);
        String title = text(section.titleKey());
        g.text(font, title, left + PAD + 2, top() + 7, WHITE);
        g.fill(left + PAD, top() + HEADER - 3, left + width() - PAD, top() + HEADER - 2, 0xFF707070);
        String tip = null;
        int topBound = top() + HEADER, bottom = top() + HEADER + viewHeight();
        g.enableScissor(left + 1, topBound, left + width() - 1, bottom);
        for (Element e : content) {
            int top = top() + HEADER + e.y() - scroll;
            if (top + e.h() < topBound || top > bottom) continue;
            boolean hovered = inside(e, mouseX, mouseY, top) && mouseY >= topBound && mouseY < bottom;
            e.painter().paint(g, e.x(), top, e.w(), hovered);
            if (hovered && e.tip() != null) tip = e.tip();
        }
        g.disableScissor();
        for (Element e : fixed) {
            boolean hovered = inside(e, mouseX, mouseY, e.y());
            e.painter().paint(g, e.x(), e.y(), e.w(), hovered);
            if (hovered && e.tip() != null) tip = e.tip();
        }
        // More below: a slim Minecraft-style scrollbar says so.
        if (y > viewHeight()) {
            int trackTop = topBound + 2, trackHeight = viewHeight() - 4;
            int knobHeight = Math.max(12, trackHeight * viewHeight() / y);
            int knobY = trackTop + (trackHeight - knobHeight) * scroll / Math.max(1, y - viewHeight());
            int sx = left + width() - 5;
            g.fill(sx, trackTop, sx + 2, trackTop + trackHeight, 0xFF303030);
            g.fill(sx, knobY, sx + 2, knobY + knobHeight, 0xFFA0A0A0);
        }
        if (tip != null) GuiStyle.tooltip(g, font, text(tip), mouseX + 8, mouseY - 16, screen.width, screen.height);
    }

    private static boolean inside(Element e, double mouseX, double mouseY, int top) {
        return mouseX >= e.x() && mouseX < e.x() + e.w() && mouseY >= top && mouseY < top + e.h();
    }

    /** Whether the mouse is inside the floating window (so the map must not move). */
    boolean contains(double mouseX, double mouseY) {
        return section != null && mouseX >= left() && mouseX < left() + width() && mouseY >= top() && mouseY < top() + height;
    }

    /** A click in the panel. Later elements lie on top of earlier ones (the arrows on the resolution). */
    boolean click(double mouseX, double mouseY) {
        for (List<Element> list : List.of(fixed, content)) {
            boolean scrolls = list == content;
            for (int i = list.size() - 1; i >= 0; i--) {
                Element e = list.get(i);
                int top = scrolls ? top() + HEADER + e.y() - scroll : e.y();
                if (e.press() == null || !inside(e, mouseX, mouseY, top)
                        || scrolls && (mouseY < top() + HEADER || mouseY >= top() + HEADER + viewHeight())) continue;
                if (e.drag()) dragged = e;
                // In the game log, so that "nothing happens when I click" can be looked up.
                HighResMapClient.LOG.info("Map menu: {}", e.id());
                AbstractWidget.playButtonClickSound(Minecraft.getInstance().getSoundManager());
                act(e, (mouseX - e.x()) / e.w());
                return true;
            }
        }
        return false;
    }

    /**
     * Die Beschriftungen stehen beim Aufbau fest: nach jedem Klick neu aufbauen, sonst zeigt der Knopf den alten Stand. Nicht
     * beim Ziehen eines Reglers, und nicht, wenn der Klick den Schirm verlassen hat.
     */
    private void act(Element e, double at) {
        e.press().accept(at);
        if (!e.drag() && Minecraft.getInstance().gui.screen() == screen) screen.rebuild();
    }

    boolean drag(double mouseX) {
        if (dragged == null) return false;
        dragged.press().accept((mouseX - dragged.x()) / dragged.w());
        return true;
    }

    boolean release() {
        boolean was = dragged != null;
        dragged = null;
        if (was && section != null) section.released(this);
        return was;
    }

    void scroll(double amount) {
        scroll = (int) Math.max(0, Math.min(Math.max(0, y - viewHeight()), scroll - amount * 24));
        placeFields();
    }

    /** Presses the element with this id (for the game test). */
    boolean press(String id, double at) {
        for (List<Element> list : List.of(fixed, content)) {
            for (Element e : list) {
                if (!e.id().equals(id) || e.press() == null) continue;
                act(e, at);
                return true;
            }
        }
        return false;
    }
}
