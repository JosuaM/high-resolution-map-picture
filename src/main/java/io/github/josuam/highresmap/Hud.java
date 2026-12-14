package io.github.josuam.highresmap;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** The small status lines at the top left while you play: live mode, running job, upload and your target area. */
final class Hud {
    private static boolean wasRendering;
    private static long finished;

    private record Line(Component text, int color) {}

    private Hud() {}

    static void draw(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (!Settings.hud || mc.player == null || mc.gui.screen() != null || HighResMapClient.store() == null) return;
        List<Line> lines = new ArrayList<>();
        long now = System.currentTimeMillis();
        boolean rendering = HighResMapClient.rendering;
        if (wasRendering && !rendering) finished = now;
        wasRendering = rendering;
        if (Settings.webEnabled && Settings.webLive) {
            lines.add(new Line(Component.translatable(Website.areas().isEmpty() ? "high_resolution_map_picture.hud.live_no_area" : "high_resolution_map_picture.hud.live"), 0xFF60E080));
        }
        if (rendering || now - finished < 8000) {
            Component text = HighResMapClient.renderLine();
            if (!text.getString().isEmpty()) lines.add(new Line(text, rendering ? 0xFFFFD060 : HighResMapClient.renderFailed ? 0xFFFF9090 : 0xFFB0E0B0));
        }
        if (Settings.webEnabled) {
            Website.Status s = Website.status();
            // Old news disappears: success after ten minutes, a failure after a few seconds (the error history keeps it).
            // A waiting or running upload stays.
            boolean recent = switch (s.state()) {
                case "done" -> now / 1000 - s.time() < 600;
                case "failed" -> Website.failureIsNew();
                default -> true;
            };
            Component upload = Website.line();
            if (recent && !upload.getString().isEmpty()) lines.add(new Line(upload, Website.failed() ? 0xFFFF9090 : 0xFFB0D0F0));
        }
        Component target = Guide.line();
        if (target != null) lines.add(new Line(target, 0xFFFF9090));

        Font font = mc.font;
        int y = 4;
        for (Line line : lines) {
            g.fill(2, y - 1, 6 + font.width(line.text()), y + 9, 0x90101820);
            g.text(font, line.text(), 4, y, line.color());
            y += 11;
        }
    }
}
