package io.github.josuam.highresmap.stats;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Liest die Spielzeit ohne AFK aus der Antwort auf {@code /playtime}, die der Spieler selbst eingegeben hat. Wie der Server
 * sie genau schreibt, ist nicht festgelegt: Gesucht wird nach Zeitangaben, die Zeile mit „ohne AFK“ oder „aktiv“ gewinnt.
 */
public final class Playtime {
    private static final Pattern PART = Pattern.compile(
            "(\\d{1,6})\\s*(tage?n?|days?|d|stunden?|std|hours?|h|minuten?|minutes?|min|m|sekunden?|seconds?|sek|sec|s)(?![a-zäöü])");

    /** Worum es in der Zeile gehen muss: Im Chat stehen auch andere Zeiten („bin in 5 min da“). */
    private static final Pattern ABOUT = Pattern.compile("spielzeit|playtime|play time|gespielt|spielst|played|playing|online");

    public record Reading(long seconds, String line) {}

    private Playtime() {}

    /** Die Sekunden aller Zeitangaben einer Zeile, {@code -1} wenn keine darin steht. */
    static long seconds(String line) {
        Matcher m = PART.matcher(line.toLowerCase(Locale.ROOT));
        long sum = -1;
        while (m.find()) {
            String unit = m.group(2);
            long factor = unit.startsWith("t") || unit.startsWith("d") ? 86400 : unit.startsWith("st") || unit.startsWith("h") ? 3600
                    : unit.startsWith("m") ? 60 : 1;
            sum = Math.max(sum, 0) + Long.parseLong(m.group(1)) * factor;
        }
        return sum;
    }

    /** {@code null}, wenn keine Zeile passt. */
    public static Reading read(List<String> lines) {
        Reading active = null, first = null, total = null, afk = null;
        for (String line : lines) {
            long seconds = seconds(line);
            if (seconds < 0) continue;
            String low = line.toLowerCase(Locale.ROOT);
            Reading reading = new Reading(seconds, line);
            boolean without = low.contains("ohne afk") || low.contains("without afk") || low.contains("excluding afk") || low.contains("exkl")
                    || low.matches(".*\\b(aktiv|active)(e|zeit)?\\b.*");
            if (without) active = reading;
            else if (low.contains("afk")) afk = reading;
            else if (low.contains("gesamt") || low.contains("total") || low.contains("insgesamt")) total = reading;
            if (first == null && !low.contains("afk") && ABOUT.matcher(low).find()) first = reading;
        }
        if (active != null) return active;
        if (total != null && afk != null && total.seconds() >= afk.seconds()) return new Reading(total.seconds() - afk.seconds(), total.line() + " | " + afk.line());
        return first;
    }
}
