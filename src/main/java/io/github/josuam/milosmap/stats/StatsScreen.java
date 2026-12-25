package io.github.josuam.milosmap.stats;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.josuam.milosmap.CompatScreen;
import io.github.josuam.milosmap.GuiStyle;
import io.github.josuam.milosmap.feature.Text;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/** {@code /mapstats}: Ranglisten, Profile mit Vergleich, Events und was gemeldet werden soll. */
final class StatsScreen extends CompatScreen {
    private enum Tab { RANKS, PROFILE, EVENTS, WATCH }

    private static final int ROW = 18, TOP = 62, BOTTOM = 30;
    private static final String[] KINDS = {"gesetzt", "abgebaut", "benutzt", "erlegt"};
    private static final long[] LENGTHS = {3_600_000, 86_400_000, 7 * 86_400_000L, 30 * 86_400_000L};

    /** Eine Zeile der Liste: Kopf oder Symbol, Text links, Wert rechts, Balken. */
    private record Row(String uuid, ItemStack icon, Component text, String right, float bar, Runnable click, boolean mine) {
        static Row heading(Component text) {
            return new Row(null, null, text, "", 0, null, false);
        }
    }

    private static final Map<String, ResolvableProfile> FACES = new HashMap<>();
    private static Tab tab = Tab.RANKS;
    private static int chosen;

    private final Screen parent;
    private final StatsFeature stats = StatsFeature.get();
    private final String me = Minecraft.getInstance().getUser().getProfileId().toString().replace("-", "");
    private final List<Row> rows = new ArrayList<>();
    private JsonArray players, events;
    private JsonObject profile, event;
    private String viewed = me;
    private boolean comparing, creating, sending;
    private Component status = Component.translatable("milosmap_stats.loading");
    private int scroll, kind, length = 1;
    private String eventName = "", eventTarget = "";

    StatsScreen(Screen parent) {
        super(Component.translatable("milosmap_stats.title"));
        this.parent = parent;
        reload();
    }

    void reload() {
        get("/uebersicht", answer -> {
            players = answer.getAsJsonArray("spieler");
            status = null;
            build();
        });
        get("/events", answer -> {
            events = answer.getAsJsonArray("events");
            build();
        });
    }

    private void get(String path, Consumer<JsonObject> done) {
        stats.fetch(path, done, this::failed);
    }

    private void failed(StatsApi.Failure failure) {
        sending = false;
        status = failure.code == 400 || failure.code == 409 || failure.code == 429 ? Component.translatable("milosmap_stats.event_failed") : Component.translatable(failure.code == 403 ? "milosmap_stats.no_member" : "milosmap_stats.unreachable");
    }

    private boolean joined() {
        return stats.consent().equals("ja");
    }

    private int panelWidth() { return Math.min(width - 12, 380); }

    private int left() { return (width - panelWidth()) / 2; }

    private Button button(Component text, int x, int y, int w, Runnable click) {
        return addRenderableWidget(Button.builder(text, b -> click.run()).bounds(x, y, w, 20).build());
    }

    @Override
    protected void init() {
        int x = left(), w = panelWidth(), each = w / Tab.values().length;
        for (Tab t : Tab.values()) {
            Button b = button(Component.translatable("milosmap_stats.tab." + t.name().toLowerCase(java.util.Locale.ROOT)), x + each * t.ordinal(), 20, each - 2, () -> {
                tab = t;
                scroll = 0;
                creating = comparing = false;
                event = null;
                viewed = me;
                profile = null;
                rebuild();
            });
            b.active = t != tab || creating || event != null || !viewed.equals(me);
        }
        if (!joined()) {
            button(Component.translatable("milosmap_stats.yes"), width / 2 - 104, height - 26, 100, () -> stats.answer(true));
            button(Component.translatable("milosmap_stats.no"), width / 2 + 4, height - 26, 100, () -> stats.answer(false));
        } else {
            button(Component.translatable("gui.done"), width / 2 - 50, height - 26, 100, this::onClose);
        }
        if (tab == Tab.RANKS) {
            button(Component.literal("<"), x, 41, 20, () -> cycle(-1));
            button(Component.literal(">"), x + w - 20, 41, 20, () -> cycle(1));
        } else if (tab == Tab.PROFILE && !viewed.equals(me)) {
            button(Component.translatable(comparing ? "milosmap_stats.tab.profile" : "milosmap_stats.compare"), x + w - 90, 41, 90, () -> {
                comparing = !comparing;
                scroll = 0;
                rebuild();
            });
        } else if (tab == Tab.EVENTS && creating) {
            form(x, w);
        } else if (tab == Tab.EVENTS && event == null) {
            button(Component.translatable("milosmap_stats.new_event"), x + w - 90, 41, 90, () -> {
                creating = true;
                eventTarget = looking();
                rebuild();
            });
        }
        build();
    }

    private void rebuild() {
        rebuildWidgets();
    }

    /** Der Block, auf den man schaut, sonst der Gegenstand in der Hand: meist genau das, worum es beim Event geht. */
    private static String looking() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK)
            return BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(hit.getBlockPos()).getBlock()).getPath();
        if (mc.player == null || mc.player.getMainHandItem().isEmpty()) return "";
        return BuiltInRegistries.ITEM.getKey(mc.player.getMainHandItem().getItem()).getPath();
    }

    private void form(int x, int w) {
        EditBox name = new EditBox(font, x + 4, TOP + 14, w - 8, 20, Component.translatable("milosmap_stats.event_name"));
        name.setMaxLength(60);
        name.setHint(Component.translatable("milosmap_stats.event_name"));
        name.setValue(eventName);
        name.setResponder(v -> eventName = v);
        addRenderableWidget(name);
        EditBox target = new EditBox(font, x + 4, TOP + 40, w - 8, 20, Component.translatable("milosmap_stats.event_target"));
        target.setMaxLength(60);
        target.setHint(Component.translatable("milosmap_stats.event_target"));
        target.setValue(eventTarget);
        target.setResponder(v -> eventTarget = v);
        addRenderableWidget(target);
        button(Component.translatable("milosmap_stats.event_kind." + KINDS[kind]), x + 4, TOP + 66, (w - 12) / 2, () -> {
            kind = (kind + 1) % KINDS.length;
            rebuild();
        });
        button(Component.translatable("milosmap_stats.event_length." + length), x + 8 + (w - 12) / 2, TOP + 66, (w - 12) / 2, () -> {
            length = (length + 1) % LENGTHS.length;
            rebuild();
        });
        button(Component.translatable("milosmap_stats.create"), x + 4, TOP + 92, w - 8, this::create);
    }

    private void create() {
        String target = eventTarget.strip().toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
        if (!target.isEmpty() && !target.contains(":")) target = "minecraft:" + target;
        if (sending || eventName.isBlank() || !target.isEmpty() && !target.matches("[a-z0-9_.-]{1,30}:[a-z0-9_./-]{1,50}")) return;
        // Weizen setzt man als Körner: gezählt wird der Block, also heißt auch das Ziel wie der Block.
        var key = net.minecraft.resources.Identifier.tryParse(target);
        if (KINDS[kind].equals("gesetzt") && key != null && BuiltInRegistries.ITEM.getOptional(key).orElse(null) instanceof net.minecraft.world.item.BlockItem item) {
            target = BuiltInRegistries.BLOCK.getKey(item.getBlock()).toString();
        }
        JsonObject body = new JsonObject();
        body.addProperty("name", eventName.strip());
        body.addProperty("art", KINDS[kind]);
        JsonArray targets = new JsonArray();
        if (!target.isEmpty()) targets.add(target);
        body.add("ziele", targets);
        long now = stats.now();
        body.addProperty("von", now);
        body.addProperty("bis", now + LENGTHS[length]);
        sending = true;
        status = null;
        stats.send("/events", body, answer -> {
            creating = sending = false;
            eventName = "";
            reload();
            rebuild();
        }, this::failed);
    }

    // ---------- Zeilen ----------
    private static List<String> keys() {
        List<String> keys = new ArrayList<>();
        for (String s : Labels.SUMS) keys.add("sum:" + s);
        for (String s : Labels.SKILLS) keys.add("surf:" + s + "_experience");
        return keys;
    }

    private void cycle(int by) {
        chosen = Math.floorMod(chosen + by, keys().size());
        scroll = 0;
        build();
    }

    private static long value(JsonObject player, String key) {
        JsonObject values = player.getAsJsonObject(key.startsWith("sum:") ? "w" : "skills");
        JsonElement v = values.get(key.startsWith("sum:") ? key.substring(4) : key);
        return v == null ? 0 : v.getAsLong();
    }

    private static String name(JsonObject player) {
        return Text.plain(player.get("name").getAsString(), 16);
    }

    private JsonObject player(String uuid) {
        if (players != null) for (JsonElement p : players) if (p.getAsJsonObject().get("uuid").getAsString().equals(uuid)) return p.getAsJsonObject();
        return null;
    }

    private List<JsonObject> ranked(String key) {
        List<JsonObject> list = new ArrayList<>();
        if (players != null) for (JsonElement p : players) if (value(p.getAsJsonObject(), key) > 0) list.add(p.getAsJsonObject());
        list.sort((a, b) -> Long.compare(value(b, key), value(a, key)));
        return list;
    }

    private void show(String uuid) {
        tab = Tab.PROFILE;
        viewed = uuid;
        profile = null;
        comparing = false;
        scroll = 0;
        rebuild();
    }

    private void build() {
        rows.clear();
        if (!joined()) return;
        switch (tab) {
            case RANKS -> ranks();
            case PROFILE -> profile();
            case EVENTS -> events();
            case WATCH -> watches();
        }
        scrollTo(scroll);
    }

    private void ranks() {
        String key = keys().get(chosen);
        List<JsonObject> list = ranked(key);
        long most = list.isEmpty() ? 1 : value(list.get(0), key);
        for (int i = 0; i < list.size(); i++) {
            JsonObject p = list.get(i);
            String uuid = p.get("uuid").getAsString();
            rows.add(new Row(uuid, null, Component.literal(i + 1 + ". " + name(p)), Labels.value(key, value(p, key)),
                    (float) value(p, key) / most, () -> show(uuid), uuid.equals(me)));
        }
    }

    private void profile() {
        JsonObject p = player(viewed);
        if (p == null) return;
        if (comparing) {
            JsonObject own = player(me);
            if (own == null) return;
            rows.add(new Row(me, null, Component.literal(name(own)), "", 0, null, true));
            rows.add(new Row(viewed, null, Component.literal(name(p)), "", 0, null, false));
            for (String key : keys()) {
                long a = value(own, key), b = value(p, key);
                if (a == 0 && b == 0) continue;
                rows.add(new Row(null, null, Labels.of(key), Labels.value(key, a) + " : " + Labels.value(key, b),
                        (float) a / Math.max(1, a + b), null, a > b));
            }
            return;
        }
        rows.add(new Row(viewed, null, Component.literal(name(p)), "", 0, null, viewed.equals(me)));
        for (String key : keys()) {
            long v = value(p, key);
            if (v == 0) continue;
            int place = 1;
            for (JsonObject other : ranked(key)) if (value(other, key) > v) place++;
            int which = keys().indexOf(key);
            rows.add(new Row(null, null, Labels.of(key).copy().append(" (#" + place + ")"), Labels.value(key, v), 0, () -> {
                chosen = which;
                tab = Tab.RANKS;
                scroll = 0;
                rebuild();
            }, false));
        }
        if (profile == null) {
            profile = new JsonObject();
            get("/spieler/" + viewed, answer -> {
                profile = answer;
                build();
            });
        }
        if (!profile.has("stats")) return;
        for (String art : new String[] {"mined", "used", "killed", "crafted"}) {
            JsonObject all = profile.getAsJsonObject("stats").getAsJsonObject("minecraft:" + art);
            if (all == null) continue;
            rows.add(Row.heading(Component.translatable("milosmap_stats.top." + art)));
            all.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().getAsLong(), a.getValue().getAsLong())).limit(8).forEach(e ->
                    rows.add(new Row(null, Labels.icon(e.getKey()), Labels.thing(e.getKey()), Labels.number(e.getValue().getAsLong()), 0, null, false)));
        }
    }

    private static String date(long ms) {
        return DateTimeFormatter.ofPattern("dd.MM. HH:mm").format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()));
    }

    private static ItemStack targetIcon(JsonObject e) {
        JsonArray targets = e.getAsJsonArray("ziele");
        return targets.isEmpty() ? null : Labels.icon(targets.get(0).getAsString());
    }

    private void events() {
        if (creating || events == null) return;
        if (event == null) {
            for (JsonElement element : events) {
                JsonObject e = element.getAsJsonObject();
                rows.add(new Row(null, targetIcon(e), Component.literal(Text.plain(e.get("name").getAsString(), 60)), date(e.get("von").getAsLong()), 0, () -> open(e), false));
            }
            return;
        }
        JsonObject e = event.getAsJsonObject("event");
        if (e == null) return;
        rows.add(Row.heading(Component.literal(Text.plain(e.get("name").getAsString(), 60))));
        rows.add(Row.heading(Component.literal(date(e.get("von").getAsLong()) + " – " + date(e.get("bis").getAsLong()))));
        JsonArray list = event.getAsJsonArray("spieler");
        if (list == null) return;
        long most = list.isEmpty() ? 1 : list.get(0).getAsJsonObject().get("wert").getAsLong(), total = 0;
        for (int i = 0; i < list.size(); i++) {
            JsonObject p = list.get(i).getAsJsonObject();
            String uuid = p.get("uuid").getAsString();
            long v = p.get("wert").getAsLong();
            total += v;
            rows.add(new Row(uuid, null, Component.literal(i + 1 + ". " + name(p)), Labels.number(v), (float) v / most, () -> show(uuid), uuid.equals(me)));
        }
        rows.add(new Row(null, targetIcon(e), Component.translatable("milosmap_stats.total"), Labels.number(total), 0, null, false));
    }

    private void open(JsonObject e) {
        event = new JsonObject();
        event.add("event", e);
        scroll = 0;
        rebuild();
        get("/events/" + e.get("id").getAsString(), answer -> {
            event = answer;
            build();
        });
    }

    private void watches() {
        rows.add(Row.heading(Component.translatable("milosmap_stats.watch_hint", StatsFeature.MOST_WATCHED)));
        List<String> watched = stats.watched();
        List<String> all = new ArrayList<>(keys());
        Map<String, Component> labels = new HashMap<>();
        if (events != null) for (JsonElement element : events) {
            JsonObject e = element.getAsJsonObject();
            String key = "event:" + e.get("id").getAsString();
            if (e.get("bis").getAsLong() < stats.now() && !watched.contains(key)) continue;
            all.add(0, key);
            labels.put(key, Component.literal(Text.plain(e.get("name").getAsString(), 60)));
        }
        // Auch Gelöschtes bleibt stehen, solange es ausgewählt ist: sonst ließe es sich nicht mehr abwählen.
        for (String key : watched) if (!all.contains(key)) all.add(0, key);
        for (String key : all) {
            Component label = labels.getOrDefault(key, stats.watchLabel(key));
            boolean on = watched.contains(key);
            rows.add(new Row(null, null, label, on ? "[x]" : "[  ]", 0, () -> {
                stats.toggleWatch(key, label.getString());
                build();
            }, on));
        }
    }

    // ---------- Zeichnen und Bedienen ----------
    private int visible() { return Math.max(1, (height - TOP - BOTTOM - 6) / ROW); }

    private void scrollTo(int to) {
        scroll = Math.max(0, Math.min(to, rows.size() - visible()));
    }

    private int rowAt(double x, double y) {
        if (x < left() || x >= left() + panelWidth() || y < TOP + 3 || y >= TOP + 3 + visible() * ROW) return -1;
        int i = scroll + (int) (y - TOP - 3) / ROW;
        return i < rows.size() ? i : -1;
    }

    @Override
    protected void drawScreen(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int x = left(), w = panelWidth();
        g.centeredText(font, title, width / 2, 7, GuiStyle.WHITE);
        GuiStyle.panel(g, x, TOP, w, height - TOP - BOTTOM);
        if (tab == Tab.RANKS) g.centeredText(font, Labels.of(keys().get(chosen)), width / 2, 47, GuiStyle.ACCENT);
        if (!joined()) {
            int y = TOP + 12;
            for (var line : font.split(Component.translatable("milosmap_stats.consent_text"), w - 24)) {
                g.text(font, line, x + 12, y, GuiStyle.WHITE);
                y += 11;
            }
        } else if (rows.isEmpty() && !creating) {
            g.centeredText(font, status != null ? status : Component.translatable("milosmap_stats.empty"), width / 2, TOP + 14, GuiStyle.MUTED);
        }
        if (creating && status != null) g.centeredText(font, status, width / 2, TOP + 118, GuiStyle.ACCENT);
        for (int n = 0; n < visible() && scroll + n < rows.size(); n++) {
            Row row = rows.get(scroll + n);
            int y = TOP + 3 + n * ROW, at = x + 6;
            boolean hovered = row.click != null && rowAt(mouseX, mouseY) == scroll + n;
            if (hovered || row.mine) g.fill(x + 3, y, x + w - 3, y + ROW - 1, hovered ? 0xFF303030 : 0xFF1E3320);
            if (row.bar > 0) g.fill(x + 3, y + ROW - 3, x + 3 + (int) ((w - 6) * Math.min(1, row.bar)), y + ROW - 1, 0xFF3C8C4A);
            if (row.uuid != null) {
                PlayerFaceExtractor.extractRenderState(g, face(row.uuid), at, y + 2, 12);
                at += 16;
            } else if (row.icon != null) {
                if (!row.icon.isEmpty()) g.item(row.icon, at, y);
                at += 20;
            }
            boolean heading = row.uuid == null && row.icon == null && row.right.isEmpty() && row.click == null;
            int room = x + w - 10 - font.width(row.right) - at;
            String text = row.text.getString();
            if (font.width(text) > room) text = font.plainSubstrByWidth(text, Math.max(0, room - 6)) + "…";
            g.text(font, text, at, y + 4, heading ? GuiStyle.ACCENT : GuiStyle.WHITE);
            g.text(font, row.right, x + w - 8 - font.width(row.right), y + 4, GuiStyle.WHITE);
        }
        drawWidgets(g);
    }

    private static ResolvableProfile face(String uuid) {
        return FACES.computeIfAbsent(uuid, id -> ResolvableProfile.createUnresolved(UUID.fromString(
                id.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"))));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubleClick) {
        int i = rowAt(click.x(), click.y());
        if (i >= 0 && rows.get(i).click != null && !creating) {
            GuiStyle.clickSound();
            rows.get(i).click.run();
            return true;
        }
        return super.mouseClicked(click, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        scrollTo(scroll - (int) Math.signum(scrollY) * 3);
        return true;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreenAndShow(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
