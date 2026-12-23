package io.github.josuam.highresmap.core;

/**
 * „Beim Start verbinden“ (Entscheidung 0020, Ausnahme): genau einmal, wenn nach dem Spielstart zum ersten Mal das Hauptmenü
 * steht. Wer schon eine Welt, einen Verbindungsversuch oder einen Abbruch hinter sich hat, wird nie verbunden, auch nicht,
 * wenn das Hauptmenü erst danach erscheint.
 */
public final class AutoJoinRule {
    public enum Seen {
        /** Das Hauptmenü, fertig geladen. */
        TITLE,
        /** Eine Welt, ein Verbindungsaufbau oder eine Trennung: der Start ist vorbei. */
        GAME,
        /** Ladebildschirm, erste Einrichtung und alles andere davor. */
        OTHER
    }

    private boolean over;

    /** {@code true} höchstens einmal: jetzt darf verbunden werden. */
    public boolean due(Seen seen) {
        if (over || seen == Seen.OTHER) return false;
        over = true;
        return seen == Seen.TITLE;
    }
}
