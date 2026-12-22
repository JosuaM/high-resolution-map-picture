package io.github.josuam.highresmap.core;

import java.util.ArrayList;
import java.util.List;

/** Liest {@code CHANGELOG.md} der Mod: je Fassung eine Überschrift {@code ## 1.2.3}, darunter die Art und Stichpunkte. */
public final class Changelog {
    /** Die Kennzeichnung der Fassungen mit neuen Funktionen; reine Fehlerbehebungen zeigt {@code /map changelog} nicht. */
    public static final String MAJOR = "**Großes Update**";

    public record Entry(String version, List<String> lines) {}

    private Changelog() {}

    /** Die neueste Fassung mit neuen Funktionen, oder {@code null}. Die Datei führt die neueste oben. */
    public static Entry latestMajor(String text) {
        String version = null;
        boolean major = false;
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n")) {
            line = line.strip();
            if (line.startsWith("## ")) {
                if (major) break;
                version = line.substring(3).strip();
                lines.clear();
            } else if (line.equals(MAJOR)) {
                major = version != null;
            } else if (line.startsWith("- ")) {
                lines.add(line.substring(2));
            } else if (!line.isEmpty() && !lines.isEmpty() && !line.startsWith("**")) {
                lines.set(lines.size() - 1, lines.getLast() + " " + line); // umbrochener Stichpunkt
            }
        }
        return major ? new Entry(version, List.copyOf(lines)) : null;
    }
}
