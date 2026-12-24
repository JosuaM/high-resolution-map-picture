package io.github.josuam.highresmap.stats;

import java.util.ArrayList;
import java.util.List;

/** Vergleicht eine Rangliste mit dem letzten Stand: Wer hat mich überholt, wen habe ich überholt. */
public final class Ranks {
    /** {@code overtaken}: {@code other} steht jetzt vor mir. */
    public record Change(boolean overtaken, String other, int place) {}

    private Ranks() {}

    /** Die Listen sind UUIDs/Namen von Platz 1 abwärts. Ohne früheren Stand (oder ohne mich darin) gibt es nichts zu melden.
     * {@code newcomers}: Wer vorher fehlte, stand auf 0 und hat wirklich überholt (Events); sonst ist er nur neu dabei. */
    public static List<Change> changes(List<String> beforeIds, List<String> nowIds, List<String> nowNames, String me, boolean newcomers) {
        List<Change> changes = new ArrayList<>();
        int was = beforeIds.indexOf(me), is = nowIds.indexOf(me);
        if (was < 0 || is < 0) return changes;
        for (int i = 0; i < nowIds.size(); i++) {
            String other = nowIds.get(i);
            if (other.equals(me)) continue;
            int otherWas = beforeIds.indexOf(other);
            boolean wasAhead = otherWas >= 0 && otherWas < was, isAhead = i < is;
            if (isAhead && !wasAhead && (otherWas >= 0 || newcomers)) changes.add(new Change(true, nowNames.get(i), is + 1));
            else if (!isAhead && wasAhead) changes.add(new Change(false, nowNames.get(i), is + 1));
        }
        return changes;
    }
}
