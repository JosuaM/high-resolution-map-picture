package io.github.josuam.milosmap.stats;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Liest die Antwort auf {@code /playtime}, die der Spieler selbst eingegeben hat. So schreibt CastCrafter sie:
 *
 * <pre>
 * » | Total: 2393h 41m 39s
 * » | Login streak: 14 days (best: 19 days)
 * » | — » | - survival: 2092h 10m 23s
 * » | — » |     Survival Season 2026: 919h 23m 58s
 * </pre>
 *
 * Welche Gruppen und Server darunter stehen, hängt davon ab, wo jemand mitgespielt hat; gelesen wird deshalb nur die Form,
 * nie ein fester Name. Ohne Zeile „Total“ ist es keine Antwort auf {@code /playtime} (im Chat stehen auch andere Zeiten).
 */
public final class Playtime {
    private static final int MOST_GROUPS = 12, MOST_ENTRIES = 80, NAME = 60;

    /** „Name: 3h 04m 05s“; der Name darf selbst Doppelpunkte haben („XP Event: 100 Millionen XP“). */
    private static final Pattern LINE = Pattern.compile("^(.*\\S)\\s*:\\s*((?:\\d{1,6}\\s*[dhms]\\b\\s*)+)$");
    private static final Pattern PART = Pattern.compile("(\\d{1,6})\\s*([dhms])");
    /** Rahmen vor dem Text („» | — » |“); der Bindestrich bleibt, er kennzeichnet eine Gruppe. */
    private static final Pattern FRAME = Pattern.compile("^[^\\p{L}\\p{N}\\-]+");

    public record Entry(String name, long seconds) {}

    public record Group(String name, long seconds, List<Entry> entries) {}

    public record Reading(long seconds, List<Group> groups) {
        /** So geht es an den Stats-Server: {@code {"sek":…,"gruppen":[[Name, Sekunden, [[Name, Sekunden]…]]…]}}. */
        public JsonObject json() {
            JsonArray all = new JsonArray();
            for (Group group : groups) {
                JsonArray entries = new JsonArray();
                for (Entry entry : group.entries()) entries.add(pair(entry.name(), entry.seconds()));
                JsonArray one = pair(group.name(), group.seconds());
                one.add(entries);
                all.add(one);
            }
            JsonObject json = new JsonObject();
            json.addProperty("sek", seconds);
            json.add("gruppen", all);
            return json;
        }

        private static JsonArray pair(String name, long seconds) {
            JsonArray pair = new JsonArray();
            pair.add(name);
            pair.add(seconds);
            return pair;
        }
    }

    private Playtime() {}

    /** {@code messages}: Chatmeldungen, jede darf mehrere Zeilen haben. {@code null}, wenn keine Antwort dabei ist. */
    public static Reading read(List<String> messages) {
        long total = -1;
        List<Group> groups = new ArrayList<>();
        int entries = 0;
        for (String message : messages) {
            for (String raw : message.split("\n")) {
                String text = FRAME.matcher(raw.replaceAll("§.", "")).replaceFirst("").strip();
                boolean group = text.startsWith("-");
                if (group) text = text.substring(1).strip();
                Matcher m = LINE.matcher(text);
                if (!m.matches()) continue;
                String name = m.group(1).substring(0, Math.min(NAME, m.group(1).length()));
                long seconds = seconds(m.group(2));
                String low = name.toLowerCase(Locale.ROOT);
                if (total < 0) {
                    if (!group && (low.equals("total") || low.equals("gesamt"))) total = seconds;
                } else if (group) {
                    if (groups.size() < MOST_GROUPS) groups.add(new Group(name, seconds, new ArrayList<>()));
                } else if (!groups.isEmpty() && entries++ < MOST_ENTRIES) {
                    groups.getLast().entries().add(new Entry(name, seconds));
                }
            }
        }
        return total > 0 ? new Reading(total, groups) : null;
    }

    private static long seconds(String text) {
        Matcher m = PART.matcher(text);
        long sum = 0;
        while (m.find()) {
            long factor = switch (m.group(2)) { case "d" -> 86400; case "h" -> 3600; case "m" -> 60; default -> 1; };
            sum += Long.parseLong(m.group(1)) * factor;
        }
        return sum;
    }
}
