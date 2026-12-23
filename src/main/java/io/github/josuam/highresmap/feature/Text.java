package io.github.josuam.highresmap.feature;

/** Fremde Texte (vom Kartenserver) werden nur als reiner Text gezeigt. */
public final class Text {
    private Text() {}

    /** Ohne Formatzeichen (§) und Steuerzeichen außer Zeilenumbrüchen, höchstens {@code most} Zeichen. */
    public static String plain(String text, int most) {
        if (text == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length() && out.length() < most; i++) {
            char c = text.charAt(i);
            if (c == '§' || c != '\n' && (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT)) continue;
            out.append(c);
        }
        return out.toString();
    }
}
