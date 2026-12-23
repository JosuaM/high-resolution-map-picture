package io.github.josuam.highresmap.tasks;

import io.github.josuam.highresmap.CompatScreen;
import io.github.josuam.highresmap.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Die angepinnte Liste mit der Maus an ihren Platz ziehen; das Spiel bleibt darunter zu sehen. */
final class PinMoveScreen extends CompatScreen {
    private final Screen back;
    private boolean dragging;
    /** Wo in der Liste sie angefasst wurde. */
    private double grabX, grabY;

    PinMoveScreen(Screen back) {
        super(Component.translatable("hrmp_tasks.set.pin_move"));
        this.back = back;
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose()).bounds(width / 2 - 40, height - 30, 80, 20).build());
    }

    private int[] area() {
        int h = TaskFeature.pinnedHeight();
        return new int[] {(int) Math.round(TaskFeature.share("tasksPinX") * (width - TaskFeature.PINNED_WIDTH)),
                (int) Math.round(TaskFeature.share("tasksPinY") * (height - h)), TaskFeature.PINNED_WIDTH, h};
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (super.mouseClicked(e, doubleClick)) return true;
        int[] a = area();
        if (e.x() < a[0] || e.x() >= a[0] + a[2] || e.y() < a[1] || e.y() >= a[1] + a[3]) return false;
        dragging = true;
        grabX = e.x() - a[0];
        grabY = e.y() - a[1];
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (!dragging) return super.mouseDragged(e, dx, dy);
        int h = TaskFeature.pinnedHeight();
        put("tasksPinX", (e.x() - grabX) / Math.max(1, width - TaskFeature.PINNED_WIDTH));
        put("tasksPinY", (e.y() - grabY) / Math.max(1, height - h));
        return true;
    }

    private static void put(String key, double share) {
        Settings.setOption(key, Double.toString(Math.max(0, Math.min(1, share))));
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        dragging = false;
        return super.mouseReleased(e);
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int[] a = area();
        TaskFeature.drawPinned(g, a[0], a[1], true);
        g.outline(a[0] - 1, a[1] - 1, a[2] + 2, a[3] + 2, 0xFFFFFFFF);
        g.centeredText(font, title.getString(), width / 2, height - 44, 0xFFFFFFFF);
        drawWidgets(g);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreenAndShow(back);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
