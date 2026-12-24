package io.github.josuam.highresmap.panel;

import io.github.josuam.highresmap.waypoints.Points;
import io.github.josuam.highresmap.Settings;
import static io.github.josuam.highresmap.SidePanel.GAP;
import static io.github.josuam.highresmap.SidePanel.INNER;
import static io.github.josuam.highresmap.SidePanel.PAD;
import static io.github.josuam.highresmap.SidePanel.ROW;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.feature.MapView;
import io.github.josuam.highresmap.feature.PanelTab;
import io.github.josuam.highresmap.share.Manage;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;

/**
 * Die Verwaltung für Team und Besitzer, gegliedert wie im Web (bedienmodell §3): Übersicht, Spieler, Gebiete, Welten, Zugang.
 * Alles geht über die Verwaltungsbefehle des Kartenservers; er prüft das Recht, hier wird nur gezeigt, was man darf.
 */
public final class AdminPanel extends PanelTab {
    private static final int WHITE = GuiStyle.WHITE, MUTED = GuiStyle.MUTED, GOOD = GuiStyle.GOOD, BAD = GuiStyle.BAD;
    private static final int MOST = 40;
    private static final String T = "hrmp_admin.";

    private enum Section { OVERVIEW, PLAYERS, AREAS, WORLDS, ACCESS }

    private enum Kind { LOCK, PUBLIC, DELETE }

    /** Was das Menü nach dem Aufziehen eines Rechtecks vorgibt. */
    private record Prefill(Kind kind, int[] rect) {}

    private static Prefill prefill;
    /** Der Reiter, dessen Gebiete gerade auf der Karte umrandet werden, sonst {@code null}. */
    private static AdminPanel drawing;

    private SidePanel panel;
    private Section section = saved(Section.class, "admin.section", Section.OVERVIEW);
    private Kind kind = saved(Kind.class, "admin.kind", Kind.LOCK);

    /** Die zuletzt gewählte Seite bleibt über den Neustart. */
    private static <E extends Enum<E>> E saved(Class<E> type, String key, E fallback) {
        String name = Settings.option(key, fallback.name());
        for (E value : type.getEnumConstants()) if (value.name().equals(name)) return value;
        return fallback;
    }
    private JsonObject stand;
    private boolean loading, tried;
    private String status = "";
    private int statusColor = MUTED;
    private String name = "", uuid = "", discord = "", basis = "";
    private String x1 = "", z1 = "", x2 = "", z2 = "", area = "", from = "", to = "";
    /** Wann der Reiter zuletzt zu sehen war; die Karte kann ihn auch ohne {@link #leave} fallen lassen (Verbindung weg). */
    private long shownAt;
    /**
     * Das öffentliche Gebiet, das gerade bearbeitet wird, sonst {@code null}. Gemerkt wird das Gebiet selbst und nicht seine Nummer:
     * Nummern rücken beim Entfernen auf, und „Speichern“ träfe sonst ein anderes.
     */
    private JsonObject editing;

    public AdminPanel() {
        super("admin", "hrmp_admin.title", "admin");
    }

    @Override
    public boolean available() { return ShareClient.rights() != null; }

    private static boolean owner() { return "besitzer".equals(ShareClient.rights()); }

    /** Vom Menü der Karte: das gezogene Rechteck als Sperrzone, öffentliches Gebiet oder Löschzone. */
    public static void lockZone(int[] rect) { prefill = new Prefill(Kind.LOCK, rect.clone()); }

    public static void publicArea(int[] rect) { prefill = new Prefill(Kind.PUBLIC, rect.clone()); }

    public static void deleteZone(int[] rect) { prefill = new Prefill(Kind.DELETE, rect.clone()); }

    @Override
    public void tick(SidePanel panel) {
        shownAt = System.currentTimeMillis();
    }

    @Override
    public void leave(SidePanel panel) {
        drawing = null;
        editing = null;
    }

    @Override
    public void build(SidePanel panel) {
        this.panel = panel;
        shownAt = System.currentTimeMillis();
        if (prefill != null) take(prefill);
        drawing = section == Section.AREAS ? this : null;
        if (stand == null && !loading && !tried) load();

        List<Section> sections = new ArrayList<>(List.of(Section.OVERVIEW, Section.PLAYERS, Section.AREAS, Section.WORLDS));
        if (owner()) sections.add(Section.ACCESS);
        else if (section == Section.ACCESS) section = Section.OVERVIEW;
        for (int i = 0; i < sections.size(); i++) {
            Section s = sections.get(i);
            String id = s.name().toLowerCase(Locale.ROOT);
            panel.choice("admin_" + id, T + "section." + id, s == section, () -> {
                section = s;
                Settings.setOption("admin.section", s.name());
                editing = null;
                panel.unask();
                panel.rebuild();
            }, i % 2 == 1);
            if (i % 2 == 1 || i == sections.size() - 1) panel.gap(ROW + GAP);
        }
        if (!status.isEmpty()) panel.note(status, statusColor);
        panel.divider();
        if (stand == null) {
            panel.note(SidePanel.text(loading ? T + "loading" : T + "not_loaded"));
            if (!loading) panel.button("admin_reload", "refresh", T + "reload", this::reload, null);
            return;
        }
        switch (section) {
            case OVERVIEW -> overview();
            case PLAYERS -> players();
            case AREAS -> areas();
            case WORLDS -> worlds();
            case ACCESS -> access();
        }
    }

    // ----- Übersicht ---------------------------------------------------------------------------------------------------------

    private void overview() {
        JsonObject owner = object(stand, "besitzer");
        panel.note(SidePanel.text(T + "owner", owner == null ? "–" : text(owner, "name")), WHITE);
        List<String> team = new ArrayList<>();
        for (JsonObject t : list(stand, "team")) team.add(text(t, "name"));
        panel.note(SidePanel.text(T + "team", team.isEmpty() ? "–" : String.join(", ", team)));
        int players = 0, online = 0, banned = 0;
        for (JsonObject p : list(stand, "spieler")) {
            players++;
            if (flag(p, "online")) online++;
            if (flag(p, "gesperrt")) banned++;
        }
        panel.note(SidePanel.text(T + "counts", players, online, banned));
        int open = stand.has("offen") ? stand.get("offen").getAsInt() : 0;
        if (open > 0) panel.note(SidePanel.text(T + "open", open), 0xFFFFD060);
        if (!text(stand, "wartet").isEmpty()) {
            panel.note(SidePanel.text(T + "stuck", text(stand, "wartet")), BAD);
            panel.button("admin_continue", "refresh", T + "continue", () -> run(Manage.cmd("weiter")), null);
        }
        panel.button("admin_reload", "refresh", T + "reload", this::reload, null);
        panel.heading(T + "changes");
        List<JsonObject> changes = list(stand, "verlauf");
        for (int i = 0; i < Math.min(8, changes.size()); i++) {
            JsonObject c = changes.get(i);
            int x = c.get("x").getAsInt(), z = c.get("z").getAsInt();
            String when = HighResMapClient.clock(c.get("zeit").getAsLong() / 1000);
            panel.button("admin_change" + i, null, when + "  " + text(c, "name") + "  " + x + " " + z, () -> jump(x, z), null);
        }
        if (changes.isEmpty()) panel.note(SidePanel.text(T + "nothing"));
    }

    // ----- Spieler -----------------------------------------------------------------------------------------------------------

    private void players() {
        EditBox[] filled = new EditBox[2];
        panel.textBox(T + "name", name, 16, t -> {
            if (!t.equals(name) && !uuid.isEmpty()) {
                // Discord-ID und Basis stammen vom angeklickten Spieler: nicht auf den nächsten Namen übertragen.
                for (EditBox box : filled) box.setValue("");
                uuid = "";
            }
            name = t;
        });
        JsonObject member = find("mitglieder");
        List<String> is = new ArrayList<>();
        if (member != null) is.add(SidePanel.text(T + "is.member"));
        if (find("helfer") != null) is.add(SidePanel.text(T + "is.helper"));
        if (find("team") != null) is.add(SidePanel.text(T + "is.team"));
        JsonObject known = find("spieler");
        if (known != null && flag(known, "gesperrt")) is.add(SidePanel.text(T + "is.banned"));
        if (!is.isEmpty()) panel.note(String.join(" · ", is), WHITE);
        filled[0] = field("discord", discord, 20, t -> discord = t.trim());
        filled[1] = field("basis", basis, 80, t -> basis = t);
        panel.button("admin_member_save", "add", T + "member_save", () -> withPlayer(id -> {
            JsonObject c = player("mitglied", id);
            // Nur was ausgefüllt ist, ändert sich; eine leere Discord-ID trennt nicht aus Versehen.
            if (!discord.isEmpty()) c.addProperty("discord", discord);
            if (!basis.isEmpty()) c.addProperty("basis", basis);
            run(c);
        }), null);
        panel.halfButton("admin_helper_add", null, T + "helper_add", () -> withPlayer(id -> helper(id, true)), null, false);
        panel.halfButton("admin_helper_remove", null, T + "helper_remove", () -> withPlayer(id -> helper(id, false)), null, true);
        panel.gap(ROW + GAP);
        if (owner()) {
            panel.halfButton("admin_team_add", null, T + "team_add", () -> withPlayer(id -> run(player("team", id))), null, false);
            panel.halfButton("admin_team_remove", null, T + "team_remove", () -> withPlayer(id -> run(player("team_weg", id))), null, true);
            panel.gap(ROW + GAP);
        }
        people("team", T + "list.team");
        people("helfer", T + "list.helpers");
        people("mitglieder", T + "list.members");
        List<JsonObject> banned = new ArrayList<>();
        for (JsonObject p : list(stand, "spieler")) if (flag(p, "gesperrt")) banned.add(p);
        people(banned, "banned", T + "list.banned");
        panel.divider();
        panel.heading(T + "dangerous");
        panel.confirmed("admin_member_remove", "clear", T + "member_remove", () -> withPlayer(id -> run(player("mitglied_weg", id))));
        panel.confirmed("admin_ban", "lock", T + "ban", () -> withPlayer(id -> run(player("sperren", id))));
        panel.button("admin_unban", null, T + "unban", () -> withPlayer(id -> run(player("entsperren", id))), null);
        panel.confirmed("admin_revert", "eraser", T + "revert", () -> withPlayer(id -> run(player("zuruecknehmen", id))));
    }

    /** Wie {@code textBox}, gibt das Feld aber zurück, damit es sich leeren lässt, ohne neu aufzubauen. */
    private EditBox field(String key, String value, int most, Consumer<String> changed) {
        EditBox box = panel.box(T + key, value, most, panel.x(PAD), INNER, changed);
        panel.field(box);
        panel.gap(ROW + GAP);
        return box;
    }

    private void people(String field, String heading) {
        people(list(stand, field), field, heading);
    }

    private void people(List<JsonObject> people, String id, String heading) {
        if (people.isEmpty()) return;
        panel.heading(heading);
        for (int i = 0; i < Math.min(MOST, people.size()); i++) {
            JsonObject p = people.get(i);
            String words = text(p, "name") + (text(p, "basis").isEmpty() ? "" : " · " + text(p, "basis"));
            panel.button("admin_" + id + i, null, words.isEmpty() ? text(p, "uuid") : words, () -> {
                name = text(p, "name");
                uuid = text(p, "uuid");
                discord = text(p, "discord");
                basis = text(p, "basis");
                panel.rebuild();
            }, null);
        }
        if (people.size() > MOST) panel.note(SidePanel.text(T + "more", people.size() - MOST));
    }

    /** Der Eintrag dieser Liste zum gewählten oder getippten Spieler, sonst {@code null}. */
    private JsonObject find(String field) {
        for (JsonObject p : list(stand, field)) {
            if (uuid.isEmpty() ? !name.isEmpty() && text(p, "name").equalsIgnoreCase(name) : text(p, "uuid").equals(uuid)) return p;
        }
        return null;
    }

    /** Mit der UUID des Spielers: aus den Listen, sonst bei Mojang (dann kann der Kartenserver nicht das falsche Konto treffen). */
    private void withPlayer(Consumer<String> then) {
        if (!uuid.isEmpty()) {
            then.accept(uuid);
            return;
        }
        if (!name.matches("[A-Za-z0-9_]{1,16}")) {
            say(SidePanel.text(T + "need_name"), BAD);
            return;
        }
        List<String> known = new ArrayList<>();
        for (String field : new String[] {"spieler", "mitglieder", "team", "helfer"}) {
            for (JsonObject p : list(stand, field)) {
                if (text(p, "name").equalsIgnoreCase(name) && !known.contains(text(p, "uuid"))) known.add(text(p, "uuid"));
            }
        }
        if (known.size() == 1) {
            then.accept(known.getFirst());
            return;
        }
        if (known.size() > 1) {
            say(SidePanel.text(T + "ambiguous"), BAD);
            return;
        }
        String asked = name;
        say(SidePanel.text(T + "looking_up"), MUTED);
        Manage.uuidOf(asked).whenComplete((id, error) -> Minecraft.getInstance().execute(() -> {
            if (!asked.equals(name)) return;
            if (id == null) say(SidePanel.text(error == null ? T + "unknown" : "high_resolution_map_picture.share.team.failed"), BAD);
            else then.accept(id);
        }));
    }

    private JsonObject player(String was, String id) {
        JsonObject c = Manage.cmd(was);
        c.addProperty("uuid", id);
        if (!name.isEmpty()) c.addProperty("name", name);
        return c;
    }

    private void helper(String id, boolean on) {
        JsonObject c = player("helfer", id);
        c.addProperty("an", on);
        run(c);
    }

    // ----- Gebiete -----------------------------------------------------------------------------------------------------------

    private void take(Prefill p) {
        prefill = null;
        section = Section.AREAS;
        kind = p.kind();
        x1 = Integer.toString(Math.min(p.rect()[0], p.rect()[2]));
        z1 = Integer.toString(Math.min(p.rect()[1], p.rect()[3]));
        x2 = Integer.toString(Math.max(p.rect()[0], p.rect()[2]));
        z2 = Integer.toString(Math.max(p.rect()[1], p.rect()[3]));
        area = from = to = status = "";
        editing = null;
    }

    private void areas() {
        kindChoice(Kind.LOCK, false);
        kindChoice(Kind.PUBLIC, true);
        panel.gap(ROW + GAP);
        kindChoice(Kind.DELETE, false);
        panel.gap(ROW + GAP);
        panel.note(SidePanel.text(T + "kind." + kind.name().toLowerCase(Locale.ROOT) + ".note"));
        pair("x1", x1, t -> x1 = t, "z1", z1, t -> z1 = t);
        pair("x2", x2, t -> x2 = t, "z2", z2, t -> z2 = t);
        panel.textBox(T + "area_name", area, 60, t -> area = t);
        if (kind == Kind.PUBLIC) pair("from", from, t -> from = t, "to", to, t -> to = t);
        switch (kind) {
            case LOCK -> panel.button("admin_create", "lock", T + "create_lock", this::createLock, null);
            case PUBLIC -> panel.button("admin_create", "add", editing == null ? T + "create_public" : T + "save_public", this::createPublic, null);
            case DELETE -> panel.confirmed("admin_create", "eraser", T + "create_delete", this::createDelete);
        }
        panel.divider();
        panel.heading(T + "existing");
        switch (kind) {
            case LOCK -> locks();
            case PUBLIC -> publicAreas();
            case DELETE -> deletions();
        }
    }

    private void kindChoice(Kind k, boolean right) {
        String id = k.name().toLowerCase(Locale.ROOT);
        panel.choice("admin_kind_" + id, T + "kind." + id, k == kind, () -> {
            kind = k;
            Settings.setOption("admin.kind", k.name());
            editing = null;
            panel.unask();
            panel.rebuild();
        }, right);
    }

    private void pair(String leftKey, String left, Consumer<String> leftChanged, String rightKey, String right, Consumer<String> rightChanged) {
        panel.field(panel.box(T + leftKey, left, 9, panel.x(PAD), INNER / 2 - 2, t -> leftChanged.accept(t.trim())));
        panel.field(panel.box(T + rightKey, right, 9, panel.x(PAD + INNER / 2 + 2), INNER / 2 - 2, t -> rightChanged.accept(t.trim())));
        panel.gap(ROW + GAP);
    }

    /** Die gezeigte Dimension; Sperrzonen und Gebiete nennen die Welt daneben. */
    private String dimension() {
        String shown = Points.dimensionOf(panel.screen().layer());
        return shown == null ? Points.OVERWORLD : shown;
    }

    /** Löschzonen kennen keine Welt: der Name der Dimension trägt sie als Vorsatz („event_nether“). */
    private static String plain(String dimension) {
        return dimension.substring(dimension.lastIndexOf('_') + 1);
    }

    /** Die vier Ecken aus den Feldern, oder {@code null} mit Hinweis. */
    private int[] rect() {
        try {
            return new int[] {Integer.parseInt(x1), Integer.parseInt(z1), Integer.parseInt(x2), Integer.parseInt(z2)};
        } catch (NumberFormatException e) {
            say(SidePanel.text(T + "need_corners"), BAD);
            return null;
        }
    }

    private static void corners(JsonObject into, int[] r) {
        into.addProperty("x1", r[0]);
        into.addProperty("z1", r[1]);
        into.addProperty("x2", r[2]);
        into.addProperty("z2", r[3]);
    }

    private void createLock() {
        int[] r = rect();
        if (r == null) return;
        JsonObject data = new JsonObject();
        if (Members.world() != null) data.addProperty("welt", Members.world());
        data.addProperty("dimension", dimension());
        if (!area.isBlank()) data.addProperty("name", area.strip());
        corners(data, r);
        JsonObject request = new JsonObject();
        request.addProperty("aktion", "anlegen");
        request.addProperty("typ", "zone");
        request.add("daten", data);
        object(request);
    }

    private void locks() {
        List<JsonObject> zones = Members.objects().of("zone");
        for (int i = 0; i < zones.size(); i++) {
            JsonObject zone = zones.get(i);
            JsonObject d = object(zone, "daten");
            if (d == null) continue;
            row("lock" + i, text(d, "name"), text(zone, "dimension"), d, () -> {
                JsonObject request = new JsonObject();
                request.addProperty("aktion", "loeschen");
                request.addProperty("typ", "zone");
                request.add("objektId", zone.get("id"));
                request.add("rev", zone.get("rev"));
                object(request);
            });
        }
        if (zones.isEmpty()) panel.note(SidePanel.text(T + "nothing"));
    }

    private void createDelete() {
        int[] r = rect();
        if (r == null) return;
        JsonObject c = Manage.cmd("ausblenden");
        String shown = panel.screen().serverDimension();
        c.addProperty("dim", shown == null ? dimension() : shown);
        if (!area.isBlank()) c.addProperty("name", area.strip());
        corners(c, r);
        run(c);
    }

    private void deletions() {
        List<JsonObject> zones = list(stand, "gebiete");
        for (int i = 0; i < zones.size(); i++) {
            JsonObject zone = zones.get(i);
            row("delete" + i, text(zone, "name"), text(zone, "dim"), zone, () -> {
                JsonObject c = Manage.cmd("einblenden");
                c.add("id", zone.get("id"));
                c.add("gebiet", zone.get("id"));
                run(c);
            });
        }
        if (zones.isEmpty()) panel.note(SidePanel.text(T + "nothing"));
    }

    /** Die Welt, in der der Spieler steht, sonst die einzige; {@code null}, wenn das nicht feststeht. */
    private JsonObject currentWorld(JsonArray worlds) {
        for (JsonElement e : worlds) {
            JsonObject w = e.getAsJsonObject();
            if (Members.world() != null && w.has("id") && w.get("id").getAsInt() == Members.world()) return w;
        }
        return worlds.size() == 1 ? worlds.get(0).getAsJsonObject() : null;
    }

    private JsonArray allWorlds() {
        return stand.has("welten") && stand.get("welten").isJsonArray() ? stand.getAsJsonArray("welten") : new JsonArray();
    }

    private void createPublic() {
        int[] r = rect();
        if (r == null) return;
        JsonArray worlds = allWorlds().deepCopy();
        JsonObject world = currentWorld(worlds);
        if (world == null) {
            say(SidePanel.text(T + "no_world"), BAD);
            return;
        }
        JsonArray areas = world.getAsJsonArray("gebiete");
        JsonObject a = new JsonObject();
        a.addProperty("name", area.isBlank() ? SidePanel.text(T + "area_default", areas.size() + 1) : area.strip());
        int old = editing == null ? -1 : areas.asList().indexOf(editing);
        a.addProperty("dim", old >= 0 ? text(editing, "dim") : dimension());
        corners(a, r);
        if (!from.isEmpty() || !to.isEmpty()) {
            try {
                JsonObject height = new JsonObject();
                height.addProperty("von", Integer.parseInt(from));
                height.addProperty("bis", Integer.parseInt(to));
                a.add("hoehe", height);
            } catch (NumberFormatException e) {
                say(SidePanel.text(T + "need_height"), BAD);
                return;
            }
        }
        if (old >= 0) areas.set(old, a);
        else areas.add(a);
        editing = null;
        setWorlds(worlds);
    }

    private void publicAreas() {
        JsonObject world = currentWorld(allWorlds());
        if (world == null) {
            panel.note(SidePanel.text(T + "no_world"));
            return;
        }
        panel.note(text(world, "name"), WHITE);
        JsonArray areas = world.getAsJsonArray("gebiete");
        for (int i = 0; i < areas.size(); i++) {
            int at = i;
            JsonObject a = areas.get(i).getAsJsonObject();
            row("public" + i, text(a, "name"), text(a, "dim"), a, () -> {
                JsonArray worlds = allWorlds().deepCopy();
                currentWorld(worlds).getAsJsonArray("gebiete").remove(at);
                if (a.equals(editing)) editing = null;
                setWorlds(worlds);
            });
            panel.button("admin_edit" + i, "edit", T + "edit", () -> {
                editing = a;
                area = text(a, "name");
                x1 = a.get("x1").getAsString();
                z1 = a.get("z1").getAsString();
                x2 = a.get("x2").getAsString();
                z2 = a.get("z2").getAsString();
                JsonObject height = object(a, "hoehe");
                from = height == null ? "" : height.get("von").getAsString();
                to = height == null ? "" : height.get("bis").getAsString();
                panel.rebuild();
            }, null);
        }
        if (areas.isEmpty()) panel.note(SidePanel.text(T + "nothing"));
    }

    private void setWorlds(JsonArray worlds) {
        JsonObject c = Manage.cmd("welten_setzen");
        c.add("welten", worlds);
        run(c);
    }

    /** Eine Zeile der vorhandenen Gebiete: hinspringen, darunter entfernen (mit Rückfrage). */
    private void row(String id, String label, String dimension, JsonObject corners, Runnable remove) {
        int ax = corners.get("x1").getAsInt(), az = corners.get("z1").getAsInt(), bx = corners.get("x2").getAsInt(), bz = corners.get("z2").getAsInt();
        String words = (label.isEmpty() ? ax + " " + az : label) + (plain(dimension).equals(dimension()) ? "" : " (" + dimension + ")");
        panel.button("admin_go_" + id, "rect", words, () -> panel.screen().jumpTo(plain(dimension), (ax + bx) / 2, (az + bz) / 2), null);
        panel.confirmed("admin_remove_" + id, "clear", T + "remove", remove);
    }

    // ----- Welten und Zugang -------------------------------------------------------------------------------------------------

    private void worlds() {
        JsonArray worlds = allWorlds();
        JsonObject current = currentWorld(worlds);
        for (JsonElement e : worlds) {
            JsonObject w = e.getAsJsonObject();
            List<String> addresses = new ArrayList<>();
            for (JsonElement a : w.getAsJsonArray("adressen")) addresses.add(a.getAsString());
            boolean here = current != null && current.get("id").equals(w.get("id"));
            panel.note(SidePanel.text(T + "world", text(w, "name"), w.getAsJsonArray("gebiete").size()), here ? GOOD : WHITE);
            panel.note(String.join(", ", addresses));
        }
        if (worlds.isEmpty()) panel.note(SidePanel.text(T + "nothing"));
        panel.button("admin_areas_of", "rect", T + "areas_of", () -> {
            section = Section.AREAS;
            kind = Kind.PUBLIC;
            panel.rebuild();
        }, null);
        panel.note(SidePanel.text(T + "lobby_note"));
        panel.confirmed("admin_lobby", "lock", T + "lobby", () -> {
            Manage.lobby();
            say(SidePanel.text(T + "in_chat"), MUTED);
        });
    }

    private void access() {
        panel.note(SidePanel.text(T + "discover_note"));
        panel.halfButton("admin_discover_on", null, T + "discover_on", () -> {
            Manage.discover(true);
            say(SidePanel.text(T + "in_chat"), MUTED);
        }, null, false);
        panel.halfButton("admin_discover_off", null, T + "discover_off", () -> {
            Manage.discover(false);
            say(SidePanel.text(T + "in_chat"), MUTED);
        }, null, true);
        panel.gap(ROW + GAP);
        panel.divider();
        panel.heading(T + "dangerous");
        panel.note(SidePanel.text(T + "key_note"));
        panel.confirmed("admin_key", "lock", T + "new_key", () -> {
            Manage.key();
            say(SidePanel.text(T + "in_chat"), MUTED);
        });
    }

    // ----- Fragen und Antworten ----------------------------------------------------------------------------------------------

    private void reload() {
        stand = null;
        tried = false;
        status = "";
        load();
        panel.rebuild();
    }

    private void load() {
        CompletableFuture<JsonObject> asking = Manage.ask(Manage.cmd("stand"));
        tried = true;
        if (asking == null) return;
        loading = true;
        asking.whenComplete((answer, error) -> Minecraft.getInstance().execute(() -> {
            loading = false;
            if (answer != null && !answer.has("fehler")) stand = answer;
            else {
                status = SidePanel.text("high_resolution_map_picture.share.team.failed");
                statusColor = BAD;
            }
            refresh();
        }));
    }

    private void run(JsonObject command) {
        answered(Manage.ask(command));
    }

    private void object(JsonObject request) {
        answered(ShareClient.object(request));
    }

    private void answered(CompletableFuture<JsonObject> asking) {
        if (asking == null) {
            say(SidePanel.text("high_resolution_map_picture.share.team.no_right"), BAD);
            return;
        }
        say(SidePanel.text(T + "working"), MUTED);
        asking.whenComplete((answer, error) -> Minecraft.getInstance().execute(() -> {
            boolean good = error == null && answer != null && !answer.has("fehler") && (!answer.has("ok") || answer.get("ok").getAsBoolean());
            if (good) {
                status = SidePanel.text(T + "saved");
                statusColor = GOOD;
            } else {
                status = answer != null && answer.has("fehler")
                        ? SidePanel.text("high_resolution_map_picture.share.team.error", text(answer, "fehler"))
                        : SidePanel.text("high_resolution_map_picture.share.team.failed");
                statusColor = BAD;
            }
            refresh();
            // Der neue Stand kommt nach; bis dahin bleibt der alte sichtbar.
            tried = false;
            load();
        }));
    }

    private void say(String words, int color) {
        status = words;
        statusColor = color;
        refresh();
    }

    private void refresh() {
        if (Minecraft.getInstance().gui.screen() == panel.screen()) panel.rebuild();
    }

    private void jump(double x, double z) {
        panel.screen().centerOn(x, z);
    }

    // ----- Die Gebiete auf der Karte -----------------------------------------------------------------------------------------

    /** Umrandet, solange „Gebiete“ offen ist: öffentliche grün, Sperrzonen orange, Löschzonen rot. */
    public static void outlines(GuiGraphicsExtractor g, MapView view) {
        AdminPanel tab = drawing;
        if (tab == null || tab.stand == null || tab.panel == null || System.currentTimeMillis() - tab.shownAt > 500) return;
        String shown = Points.dimensionOf(view.layer());
        JsonObject world = tab.currentWorld(tab.allWorlds());
        if (world != null) for (JsonElement e : world.getAsJsonArray("gebiete")) outline(g, view, shown, e.getAsJsonObject(), "dim", e.getAsJsonObject(), 0xFF40E060);
        for (JsonObject zone : Members.objects().of("zone")) {
            JsonObject d = object(zone, "daten");
            JsonElement own = zone.get("welt");
            boolean elsewhere = Members.world() != null && own != null && !own.isJsonNull() && own.getAsInt() != Members.world();
            if (d != null && !elsewhere) outline(g, view, shown, zone, "dimension", d, 0xFFFFA030);
        }
        for (JsonObject zone : list(tab.stand, "gebiete")) outline(g, view, view.serverDimension(), zone, "dim", zone, 0xFFFF4040);
    }

    private static void outline(GuiGraphicsExtractor g, MapView view, String shown, JsonObject of, String key, JsonObject c, int color) {
        if (shown != null && !shown.equals(text(of, key))) return;
        int left = (int) view.screenX(Math.min(c.get("x1").getAsInt(), c.get("x2").getAsInt()));
        int top = (int) view.screenZ(Math.min(c.get("z1").getAsInt(), c.get("z2").getAsInt()));
        int right = (int) view.screenX(Math.max(c.get("x1").getAsInt(), c.get("x2").getAsInt()) + 1);
        int bottom = (int) view.screenZ(Math.max(c.get("z1").getAsInt(), c.get("z2").getAsInt()) + 1);
        if (right < 0 || bottom < 0 || left > view.width() || top > view.height()) return;
        g.outline(left, top, Math.max(2, right - left), Math.max(2, bottom - top), color);
    }

    // ----- Lesen aus den Antworten -------------------------------------------------------------------------------------------

    private static List<JsonObject> list(JsonObject of, String field) {
        List<JsonObject> list = new ArrayList<>();
        if (of != null && of.has(field) && of.get(field).isJsonArray()) for (JsonElement e : of.getAsJsonArray(field)) list.add(e.getAsJsonObject());
        return list;
    }

    private static JsonObject object(JsonObject of, String field) {
        return of.has(field) && of.get(field).isJsonObject() ? of.getAsJsonObject(field) : null;
    }

    private static String text(JsonObject of, String field) {
        JsonElement value = of.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static boolean flag(JsonObject of, String field) {
        JsonElement value = of.get(field);
        return value != null && value.isJsonPrimitive() && value.getAsBoolean();
    }
}
