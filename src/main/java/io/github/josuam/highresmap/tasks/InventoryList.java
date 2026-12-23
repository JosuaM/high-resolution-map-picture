package io.github.josuam.highresmap.tasks;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.Icons;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.tasks.mixin.ContainerAccessor;
import java.util.List;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Die Aufgabenliste links neben dem Inventar: „Ich mach das“, Spielerkopf, Kästchen zum Abhaken; Löschen nur fürs Team hinter
 * einem Rechtsklick. Klicks auf die Liste bleiben bei ihr und erreichen das Inventar nicht, sie legen also auch nichts ab.
 */
public final class InventoryList {
    private static final int ROW = 24, HEAD = 14, MOST_WIDTH = 130, LEAST_WIDTH = 70, MOST = 7;

    private static String armed = "";
    private static boolean pressed;

    private InventoryList() {}

    /** Gezeigt, wenn eingeschaltet oder ein Event läuft. */
    static boolean wanted() {
        return Members.role() != null && (TaskFeature.option("taskInventory", false) || TaskFeature.running() != null);
    }

    static void register() {
        ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
            if (!(screen instanceof InventoryScreen || screen instanceof CreativeModeInventoryScreen)) return;
            armed = "";
            pressed = false;
            ScreenEvents.afterExtract(screen).register((s, g) -> {
                var window = mc.getWindow();
                draw(s, g, (int) mc.mouseHandler.getScaledXPos(window), (int) mc.mouseHandler.getScaledYPos(window));
            });
            ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> !click(s, event));
            ScreenMouseEvents.allowMouseRelease(screen).register((s, event) -> {
                boolean ours = pressed;
                pressed = false;
                return !ours;
            });
        });
    }

    /** {x, y, Breite, Zeilen} oder {@code null}: kein Platz, Rezeptbuch offen, nicht gewollt. */
    private static int[] area(Screen screen) {
        if (!Settings.enabled || !wanted()) return null;
        ContainerAccessor inventory = (ContainerAccessor) screen;
        int left = inventory.highResMap$left();
        // Ist das Rezeptbuch offen, steht das Inventar nicht mehr in der Mitte und links ist belegt.
        if (left != (screen.width - inventory.highResMap$width()) / 2) return null;
        int width = Math.min(MOST_WIDTH, left - 8);
        if (width < LEAST_WIDTH) return null;
        int rows = Math.min(MOST, shown().size());
        int height = HEAD + Math.max(1, rows) * ROW + 2;
        return new int[] {left - width - 4, Math.max(2, (screen.height - height) / 2), width, rows};
    }

    private static List<Tasks.Task> shown() {
        return TaskFeature.tasks().stream().filter(t -> !t.status().equals(Tasks.DONE)).toList();
    }

    private static void draw(Screen screen, GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int[] a = area(screen);
        if (a == null) return;
        Minecraft mc = Minecraft.getInstance();
        List<Tasks.Task> list = shown();
        int x = a[0], y = a[1], w = a[2], height = HEAD + Math.max(1, a[3]) * ROW + 2;
        GuiStyle.panel(g, x, y, w, height);
        g.text(mc.font, Component.translatable("hrmp_tasks.title").getString(), x + 5, y + 4, GuiStyle.WHITE);
        if (list.isEmpty()) g.text(mc.font, Component.translatable("hrmp_tasks.empty_short").getString(), x + 5, y + HEAD + 4, GuiStyle.MUTED);
        for (int i = 0; i < a[3]; i++) {
            Tasks.Task t = list.get(i);
            int top = y + HEAD + i * ROW;
            // Kästchen
            g.fill(x + 4, top + 2, x + 13, top + 11, 0xFF000000);
            g.outline(x + 4, top + 2, 9, 9, over(mouseX, mouseY, x + 2, top, 13, 13) ? GuiStyle.WHITE : 0xFF909090);
            g.text(mc.font, mc.font.plainSubstrByWidth(t.title(), w - 22), x + 17, top + 3, GuiStyle.WHITE);
            if (armed.equals(t.id())) {
                Icons.draw(g, "delete", x + 17, top + 12);
                g.text(mc.font, Component.translatable("hrmp_tasks.delete").getString(), x + 31, top + 14, 0xFFFF5555);
            } else if (t.status().equals(Tasks.TAKEN)) {
                TaskFeature.head(g, t.claimer(), x + 17, top + 13, 8);
                g.text(mc.font, mc.font.plainSubstrByWidth(t.claimer(), w - 32), x + 28, top + 13, GuiStyle.MUTED);
            } else if (TaskFeature.member()) {
                boolean hovered = over(mouseX, mouseY, x + 17, top + 12, w - 21, 11);
                g.text(mc.font, mc.font.plainSubstrByWidth(Component.translatable("hrmp_tasks.claim").getString(), w - 22), x + 17, top + 13,
                        hovered ? GuiStyle.WHITE : GuiStyle.ACCENT);
            }
        }
    }

    private static boolean over(double mouseX, double mouseY, int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    /** {@code true}: Der Klick gehört der Liste. */
    private static boolean click(Screen screen, MouseButtonEvent event) {
        int[] a = area(screen);
        if (a == null) return false;
        int x = a[0], y = a[1], w = a[2], height = HEAD + Math.max(1, a[3]) * ROW + 2;
        if (!over(event.x(), event.y(), x, y, w, height)) return false;
        pressed = true;
        int index = (int) Math.floor((event.y() - y - HEAD) / ROW);
        // Mit etwas am Mauszeiger passiert nichts.
        if (index < 0 || index >= a[3] || !((AbstractContainerScreen<?>) screen).getMenu().getCarried().isEmpty()) return true;
        Tasks.Task t = shown().get(index);
        int top = y + HEAD + index * ROW;
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            armed = TaskFeature.team() && !armed.equals(t.id()) ? t.id() : "";
            return true;
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return true;
        boolean wasArmed = armed.equals(t.id());
        armed = "";
        GuiStyle.clickSound();
        if (over(event.x(), event.y(), x + 2, top, 13, 13)) {
            if (TaskFeature.member()) TaskFeature.check(t, () -> {}, InventoryList::say);
        } else if (over(event.x(), event.y(), x + 17, top + 12, w - 21, 11)) {
            if (wasArmed && TaskFeature.team()) {
                io.github.josuam.highresmap.feature.Requests.send(io.github.josuam.highresmap.feature.Requests.request("loeschen", "task", t.object()),
                        answer -> {}, InventoryList::say);
            } else if (TaskFeature.member() && (t.status().equals(Tasks.OPEN) || t.claimerId().equals(TaskFeature.me()))) {
                TaskFeature.claim(t, () -> {}, InventoryList::say);
            }
        }
        return true;
    }

    private static void say(Component problem) {
        TaskFeature.say(problem, ChatFormatting.RED);
    }
}
