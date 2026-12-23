package io.github.josuam.highresmap.report;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Macht Texte des Fehlerberichts sauber, bevor man sie sieht und sendet: keine Chatzeilen, Zugangsschlüssel, Sitzungstoken,
 * IP-Adressen, Benutzernamen in Pfaden oder Mailadressen. Der Kartenserver filtert noch einmal; verlassen darf man sich darauf
 * nicht. Ohne Minecraft, damit der Selbsttest sie prüfen kann.
 */
public final class Cleaner {
    /** Eine neue Meldung im Log; alles danach ohne Uhrzeit gehört noch zu ihr. */
    private static final Pattern ENTRY = Pattern.compile("^\\[\\d{2}:\\d{2}:\\d{2}].*");
    /** Chat: die Zeilen des Spiels, dazu die Formen, in denen die eigene Welt (LAN) Gesagtes mitschreibt. */
    private static final Pattern CHAT = Pattern.compile(
            "\\[CHAT]|\\[Not Secure]|(?:\\)|]:) (?:\\[[^\\]]{1,24}] )*(?:<[^<>]{1,48}> |\\* \\S)", Pattern.CASE_INSENSITIVE);
    private static final String REMOVED = "<chat entfernt>";

    private record Rule(Pattern pattern, String with) {}

    private static Rule rule(String pattern, String with) {
        return new Rule(Pattern.compile(pattern, Pattern.CASE_INSENSITIVE), with);
    }

    private static final List<Rule> RULES = List.of(
            rule("(?<![A-Za-z0-9_-])eyJ[A-Za-z0-9_-]{5,}(?:\\.[A-Za-z0-9_-]+){1,4}", "<token>"),
            rule("\\b(Bearer)\\s+[^\\s\"',]+", "$1 <entfernt>"),
            rule("(session ?id(?: is)?\\s*[:=]?\\s*)(?!<)[^\\s\"',)\\]]+", "$1<entfernt>"),
            rule("(--(?:accessToken|xuid|clientId|uuid|userProperties|session)(?:\\s*[,=]\\s*|\\s+))(?!<)[^\\s,\\]]+", "$1<entfernt>"),
            rule("((?:access[_-]?token|refresh[_-]?token|token|secret|passwor[dt]|schl(?:ue|ü)ssel|api[_-]?key|authorization)"
                    + "[\"']?(?:\\s*[:=,]\\s*|\\s+(?=[A-Za-z0-9._~+/=-]{16}))[\"']?)(?!Bearer\\b|<)[^\\s\"',;)\\]}]+", "$1<entfernt>"),
            rule("#[A-Za-z0-9_-]{16,}", "#<entfernt>"),
            rule("(?<![A-Za-z0-9])[0-9a-f]{8}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{12}(?![A-Za-z0-9])", "<uuid>"),
            rule("((?:/|\\\\{1,2})(?-i:[Uu]sers|home)(?:/|\\\\{1,2}))(?!<)[^/\\\\\\r\\n\"']+", "$1<nutzer>"),
            rule("(?<![\\w.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\w]|\\.\\d)", "<ip>"),
            rule("(?<![\\w:])(?:(?:[0-9a-f]{1,4}:){4,7}[0-9a-f]{1,4}|(?:[0-9a-f]{1,4}:){1,6}:(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,5})?)(?![\\w:])", "<ip>"),
            rule("[\\w.+-]{1,64}@[\\w-]{1,64}(?:\\.[\\w-]{1,64})+", "<mail>"));

    /** Lange Zeichenketten aus Groß, Klein und Ziffern (oder nur Hex) sind fast immer Schlüssel. */
    private static final Pattern LONG = Pattern.compile("(?<![A-Za-z0-9_-])[A-Za-z0-9_-]{32,}(?![A-Za-z0-9_-])");
    /** Anmeldenamen, die zu gewöhnlich sind, um sie überall im Text zu ersetzen. */
    private static final List<String> PLAIN_NAMES = List.of("user", "admin", "root", "home", "mojang", "minecraft", "game");

    private Cleaner() {}

    /** Geheimnisse und Persönliches heraus. {@code userName}: der Anmeldename am Rechner, darf {@code null} sein. */
    public static String secrets(String text, String userName) {
        String out = text;
        for (Rule rule : RULES) out = rule.pattern.matcher(out).replaceAll(rule.with);
        out = LONG.matcher(out).replaceAll(found -> {
            String word = found.group();
            boolean key = word.matches("[0-9a-fA-F]+")
                    || word.matches(".*[a-z].*") && word.matches(".*[A-Z].*") && word.matches(".*\\d.*");
            return key ? "<schluessel>" : word;
        });
        if (userName != null && userName.length() >= 3 && !PLAIN_NAMES.contains(userName.toLowerCase(java.util.Locale.ROOT))) {
            out = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(userName) + "(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                    .matcher(out).replaceAll("<nutzer>");
        }
        return out;
    }

    /**
     * Ein Stück vom Ende eines Logs: Chat ganz heraus (auch die Folgezeilen), Geheimnisse ersetzt, höchstens {@code most}
     * Zeichen vom Ende, ab einem Zeilenanfang. {@code cut}: das Stück beginnt mitten im Log.
     */
    public static String log(String raw, boolean cut, String userName, int most) {
        String[] lines = raw.split("\\r?\\n");
        boolean entries = false;
        for (String line : lines) {
            if (ENTRY.matcher(line).matches()) {
                entries = true;
                break;
            }
        }
        StringBuilder out = new StringBuilder();
        // Vor der ersten vollständigen Meldung eines angeschnittenen Logs kann der Rest einer Chatzeile stehen.
        boolean skip = cut && entries, placed = false;
        for (String line : lines) {
            if (!entries || ENTRY.matcher(line).matches()) {
                skip = CHAT.matcher(line).find();
                // Mehrere Chatzeilen nacheinander ergeben einen Platzhalter.
                if (skip && !placed) out.append(REMOVED).append('\n');
                placed = skip;
            }
            if (!skip) out.append(line).append('\n');
        }
        return tail(secrets(out.toString(), userName), most);
    }

    /** Höchstens {@code most} Zeichen vom Ende, ab einem Zeilenanfang. */
    public static String tail(String text, int most) {
        if (text.length() <= most) return text;
        int from = text.length() - Math.max(0, most);
        int line = text.indexOf('\n', from - 1);
        // Steht der erste Umbruch erst ganz am Ende, bliebe nichts übrig: dann lieber mitten in der Zeile beginnen.
        return line < 0 || line == text.length() - 1 ? text.substring(from) : text.substring(line + 1);
    }
}
