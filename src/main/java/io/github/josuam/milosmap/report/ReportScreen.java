package io.github.josuam.milosmap.report;

import com.google.gson.JsonObject;
import io.github.josuam.milosmap.CompatScreen;
import io.github.josuam.milosmap.share.Diagnostics;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Zeigt alles, was der Fehlerbericht enthält, und sendet erst auf „Senden“. */
public final class ReportScreen extends CompatScreen {
    private static final int LINE = 10, TOP = 62, BOTTOM = 46;

    private final Screen parent;
    private JsonObject data;
    private List<String> plain = List.of();
    private final List<FormattedCharSequence> wrapped = new ArrayList<>();
    private int scroll;
    private String note = "";
    private Component status;
    private boolean sent;
    private Button send, back;

    ReportScreen(Screen parent) {
        super(Component.translatable("milosmap_report.title"));
        this.parent = parent;
        JsonObject game = Report.game();
        CompletableFuture.supplyAsync(() -> {
            JsonObject whole = Report.files(game);
            return new Object[]{whole, Report.lines(whole)};
        }).whenComplete((done, error) -> Minecraft.getInstance().execute(() -> {
            if (error != null) {
                status = Component.translatable("milos_map.diagnostics.failed").withStyle(net.minecraft.ChatFormatting.RED);
                return;
            }
            data = (JsonObject) done[0];
            @SuppressWarnings("unchecked") List<String> lines = (List<String>) done[1];
            plain = lines;
            wrap();
        }));
    }

    /** Was gesendet würde, sobald es zusammengestellt ist; sonst {@code null}. */
    public JsonObject data() { return data; }

    private int boxWidth() { return Math.min(width - 20, 600); }

    @Override
    protected void init() {
        int w = boxWidth(), x = (width - w) / 2;
        EditBox box = new EditBox(font, x, 36, w, 20, Component.translatable("milosmap_report.note"));
        box.setMaxLength(Report.NOTE_CHARS);
        box.setHint(Component.translatable("milosmap_report.note"));
        box.setValue(note);
        box.setResponder(value -> note = value);
        addRenderableWidget(box);
        setInitialFocus(box);
        int half = Math.min(150, w / 2 - 4);
        send = addRenderableWidget(Button.builder(Component.translatable("milosmap_report.send"), b -> send())
                .bounds(width / 2 - half - 4, height - 26, half, 20).build());
        back = addRenderableWidget(Button.builder(Component.translatable(sent ? "gui.done" : "gui.cancel"), b -> onClose())
                .bounds(width / 2 + 4, height - 26, half, 20).build());
        wrap();
        tick();
    }

    private void wrap() {
        wrapped.clear();
        if (width == 0) return;
        for (String line : plain) {
            List<FormattedCharSequence> parts = font.split(Component.literal(line), boxWidth() - 14);
            if (parts.isEmpty()) wrapped.add(FormattedCharSequence.EMPTY);
            else wrapped.addAll(parts);
        }
        scrollTo(scroll);
    }

    private int visible() { return Math.max(1, (height - TOP - BOTTOM - 8) / LINE); }

    private void scrollTo(int line) {
        scroll = Math.max(0, Math.min(line, wrapped.size() - visible()));
    }

    @Override
    public void tick() {
        if (send != null) send.active = data != null && !sent && Diagnostics.blocked() == null;
    }

    private void send() {
        if (data == null || sent) return;
        JsonObject whole = data.deepCopy();
        String words = Cleaner.secrets(note.strip(), System.getProperty("user.name"));
        if (!words.isEmpty()) whole.addProperty("notiz", words.length() <= Report.NOTE_CHARS ? words : words.substring(0, Report.NOTE_CHARS));
        Report.fit(whole);
        send.active = false;
        Diagnostics.send(whole, message -> status = message, () -> {
            sent = true;
            back.setMessage(Component.translatable("gui.done"));
        });
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        scrollTo(scroll - (int) Math.round(scrollY * 3));
        return true;
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        g.fill(0, 0, width, height, 0xF00E1216);
        int w = boxWidth(), x = (width - w) / 2, bottom = height - BOTTOM;
        g.centeredText(font, title.getString(), width / 2, 8, 0xFFFFFFFF);
        g.centeredText(font, Component.translatable("milosmap_report.intro").getString(), width / 2, 22, 0xFF9FB0C0);
        g.fill(x, TOP, x + w, bottom, 0xFF05070A);
        if (data == null && status == null) g.centeredText(font, Component.translatable("milosmap_report.collecting").getString(), width / 2, TOP + 10, 0xFF9FB0C0);
        for (int i = 0; i < visible() && scroll + i < wrapped.size(); i++)
            g.text(font, wrapped.get(scroll + i), x + 6, TOP + 5 + i * LINE, 0xFFD6DEE6);
        if (wrapped.size() > visible()) {
            int track = bottom - TOP - 4, size = Math.max(8, track * visible() / wrapped.size());
            int at = TOP + 2 + (track - size) * scroll / (wrapped.size() - visible());
            g.fill(x + w - 4, at, x + w - 2, at + size, 0xFF6B7885);
        }
        if (status != null) g.centeredText(font, status, width / 2, bottom + 6, 0xFFFFFFFF);
        drawWidgets(g);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreenAndShow(parent);
    }
}
