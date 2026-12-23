package io.github.josuam.highresmap.report;

/** Prüft das Bereinigen des Fehlerberichts ohne Minecraft (Teil von {@code ./gradlew selfTest}). */
public final class ReportSelfTest {
    private ReportSelfTest() {}

    public static void run() {
        // Alle Werte hier sind erfunden.
        String raw = String.join("\n",
                "Rest einer angeschnittenen Chatzeile",
                "[10:00:00] [main/INFO] (FabricLoader) Loading 54 mods:",
                "\t- fabric-api 1.0",
                "[10:00:01] [Render thread/INFO] (Minecraft) [System] [CHAT] <Fremde> geheimes Gespräch",
                "zweite Zeile der Nachricht",
                "[10:00:02] [Render thread/INFO] (Minecraft) [CHAT] noch eine",
                "[10:00:03] [Server thread/INFO] (Minecraft) <Fremde> in der LAN-Welt",
                "[10:00:03] [Server thread/INFO] (Minecraft) [Not Secure] <Fremde> ohne Unterschrift",
                "[10:00:04] [main/INFO]: Setting user: Spielerin",
                "[10:00:04] [main/INFO]: (Session ID is token:abc.def:0123456789abcdef0123456789abcdef)",
                "[10:00:04] [main/INFO]: [--accessToken, kurz123, --version, 26.4.1]",
                "[10:00:05] [main/INFO]: Authorization: Bearer abcDEF123 und access_token=qwertz987",
                "[10:00:05] [main/INFO]: wss://api.example.test/s26#AbCdEfGh1234567890xyz",
                "[10:00:06] [main/INFO]: Connecting to 192.168.4.20, 25565 und fe80:1:2:3:4:5:6:7",
                "[10:00:07] [main/INFO]: /Users/erika/Home/apps/karte, /Users/erika/Library und C:\\Users\\erika\\AppData, angemeldet als erika, mail erika@example.test",
                "[10:00:08] [main/ERROR]: java.lang.IllegalStateException: kaputt",
                "\tat io.github.josuam.highresmap.MapScreen.<init>(MapScreen.java:12)");
        String clean = Cleaner.log(raw, true, "erika", 100_000);
        for (String secret : new String[]{"geheimes", "zweite Zeile", "noch eine", "LAN-Welt", "Unterschrift", "angeschnittenen", "abc.def", "kurz123",
                "abcDEF123", "qwertz987", "AbCdEfGh1234567890xyz", "192.168.4.20", "fe80:1", "erika", "0123456789abcdef"}) {
            require(!clean.contains(secret), "still in the log: " + secret + "\n" + clean);
        }
        for (String kept : new String[]{"Loading 54 mods", "fabric-api 1.0", "Setting user: Spielerin", "26.4.1", "25565", "Home/apps/karte", "IllegalStateException",
                "MapScreen.java:12", "10:00:08", "<chat entfernt>"}) {
            require(clean.contains(kept), "lost from the log: " + kept + "\n" + clean);
        }
        require(clean.indexOf("<chat entfernt>") == clean.lastIndexOf("<chat entfernt>"), "one placeholder for chat in a row:\n" + clean);
        require(Cleaner.secrets("Username: user", "user").contains("user"), "a common login name stays");
        String tail = Cleaner.tail("eins\nzwei\ndrei\n", 7);
        require(tail.equals("drei\n"), "tail from a line start: " + tail);
        require(Cleaner.tail("eins\nzwei\n", 5).equals("zwei\n"), "tail that fits a line exactly");
        require(Cleaner.log("x".repeat(10), false, null, 4).length() == 4, "one long line is cut");
    }

    private static void require(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("Report: " + what);
    }
}
