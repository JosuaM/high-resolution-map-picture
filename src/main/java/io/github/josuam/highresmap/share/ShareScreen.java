package io.github.josuam.highresmap.share;

import io.github.josuam.highresmap.CompatScreen;
import io.github.josuam.highresmap.share.core.Line;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/** {@code /map connect}: one field for the line of the map server and one switch. */
public final class ShareScreen extends CompatScreen {
    private EditBox field;
    private Button toggle;
    private Button joinButton;
    private Component problem;

    public ShareScreen() {
        super(Component.translatable("high_resolution_map_picture.share.title"));
    }

    private int boxWidth() {
        return Math.min(320, width - 20);
    }

    private int top() {
        return Math.max(12, height / 2 - 100);
    }

    @Override
    protected void init() {
        int w = boxWidth(), x = (width - w) / 2, y = top() + 68;
        String typed = field == null ? "" : field.getValue();
        field = new EditBox(font, x, y, w, 20, Component.translatable("high_resolution_map_picture.share.field"));
        field.setMaxLength(512);
        field.setValue(typed);
        hideKey(field);
        Line saved = Line.parse(ShareConfig.line);
        field.setHint(saved == null ? Component.translatable("high_resolution_map_picture.share.field.empty")
                : Component.translatable("high_resolution_map_picture.share.field.saved", saved.label()));
        addRenderableWidget(field);
        toggle = addRenderableWidget(Button.builder(label(), b -> flip()).bounds(x, y + 26, w, 20).build());
        addRenderableWidget(Button.builder(positionLabel(), b -> {
            ShareClient.showPosition(!ShareConfig.position);
            b.setMessage(positionLabel());
        }).bounds(x, y + 50, w, 20).build());
        joinButton = null;
        offerButton();
        addRenderableWidget(Button.builder(Component.translatable("high_resolution_map_picture.share.done"), b -> onClose())
                .bounds(width / 2 - 60, Math.min(height - 24, y + 134), 120, 20).build());
    }

    /** The found connection as a button, when the lookup of {@code /map connect} comes back while the screen is open. */
    @Override
    public void tick() {
        if (joinButton == null) offerButton();
    }

    private void offerButton() {
        String[] offer = Discovery.offer();
        if (offer == null) return;
        int w = boxWidth(), x = (width - w) / 2, y = top() + 68;
        joinButton = addRenderableWidget(Button.builder(Component.translatable("high_resolution_map_picture.discover.connect", offer[2]), b -> {
            Discovery.join(offer[0], offer[1]);
            onClose();
        }).bounds(x, y + 74, w, 20).build());
    }

    /** The key behind the # stays unreadable, also on a stream or a screenshot. */
    public static void hideKey(EditBox field) {
        field.addFormatter((visible, offset) -> {
            int hash = field.getValue().indexOf('#');
            StringBuilder shown = new StringBuilder(visible);
            for (int i = 0; i < shown.length(); i++) if (hash >= 0 && offset + i > hash) shown.setCharAt(i, '*');
            return FormattedCharSequence.forward(shown.toString(), Style.EMPTY);
        });
    }

    private Component label() {
        return Component.translatable(ShareConfig.enabled ? "high_resolution_map_picture.share.on" : "high_resolution_map_picture.share.off");
    }

    private Component positionLabel() {
        return Component.translatable(ShareConfig.position ? "high_resolution_map_picture.share.position_on" : "high_resolution_map_picture.share.position_off");
    }

    /** The switch (public for the game test). */
    public void flip() {
        problem = null;
        if (ShareConfig.enabled) {
            ShareConfig.enabled = false;
        } else {
            String typed = field.getValue().trim();
            String line = typed.isEmpty() ? ShareConfig.line : typed;
            Line parsed = Line.parse(line);
            if (parsed == null) {
                problem = Component.translatable(typed.isEmpty() ? "high_resolution_map_picture.share.problem.no_line" : "high_resolution_map_picture.share.problem.bad_line");
                return;
            }
            // What another map server said about its maps, worlds and areas does not apply to this one.
            if (!line.equals(ShareConfig.line)) ShareConfig.clearRemote();
            ShareConfig.line = line;
            ShareConfig.enabled = true;
            field.setValue("");
            field.setHint(Component.translatable("high_resolution_map_picture.share.field.saved", parsed.label()));
        }
        ShareConfig.save();
        ShareClient.restart();
        toggle.setMessage(label());
    }

    /** Puts text into the field, as pasting does (for the game test). */
    public void paste(String text) {
        field.setValue(text);
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.fill(0, 0, width, height, 0xC00E1216);
        int w = boxWidth(), x = (width - w) / 2, y = top();
        g.centeredText(font, title.getString(), width / 2, y, 0xFFFFFFFF);
        paragraph(g, Component.translatable("high_resolution_map_picture.share.explain"), x, y + 16, w, 0xFF9FB0C0);
        drawWidgets(g);
        Component line = problem != null ? problem : ShareClient.status();
        // With an offer the button sits at y + 142: the standing line goes underneath it instead of through it.
        paragraph(g, line, x, y + (joinButton == null ? 146 : 166), w, problem != null ? 0xFFE0A0A0 : ShareClient.working() ? 0xFF8FD694 : 0xFFE0D0A0);
        // While there is no line and no offer: why the lookup found nothing, so that a missing offer can be understood here.
        if (joinButton == null && ShareConfig.line.isBlank() && problem == null && ShareClient.currentServer() != null) {
            paragraph(g, Component.translatable("high_resolution_map_picture.discover.state", Discovery.whyText()), x, y + 166, w, 0xFF9FB0C0);
        }
    }

    private void paragraph(GuiGraphicsExtractor g, Component text, int x, int y, int w, int color) {
        for (String row : wrap(text.getString(), w)) {
            g.text(font, row, x, y, color);
            y += 10;
        }
    }

    private List<String> wrap(String text, int w) {
        List<String> rows = new ArrayList<>();
        StringBuilder row = new StringBuilder();
        for (String word : text.split(" ")) {
            if (!row.isEmpty() && font.width(row + " " + word) > w) {
                rows.add(row.toString());
                row.setLength(0);
            }
            if (!row.isEmpty()) row.append(' ');
            row.append(word);
        }
        if (!row.isEmpty()) rows.add(row.toString());
        return rows;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreenAndShow(null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
