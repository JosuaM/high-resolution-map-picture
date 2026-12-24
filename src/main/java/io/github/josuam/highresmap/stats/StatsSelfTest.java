package io.github.josuam.highresmap.stats;

import java.util.List;

/** Prüft Zählen, Spielzeit-Lesen und Überholen ohne Minecraft (Teil von {@code ./gradlew selfTest}). */
public final class StatsSelfTest {
    private StatsSelfTest() {}

    public static void run() {
        long now = 1_000 * Counts.BUCKET_MS + 5;
        Counts counts = new Counts("lauf0001");
        counts.add(now, "gesetzt", "minecraft:wheat", 3);
        counts.add(now, "gesetzt", "minecraft:wheat", 2);
        counts.time(now, 1, true);
        counts.time(now, 1, false);
        List<Counts.Upload> first = counts.pending();
        require(first.size() == 1 && first.get(0).body().toString().equals(
                "{\"lauf\":\"lauf0001\",\"eimer\":[{\"t\":1000,\"gesetzt\":{\"minecraft:wheat\":5},\"zeit\":2,\"aktiv\":1}]}"), "bucket: " + first.get(0).body());
        // Was während des Sendens dazukommt, geht beim nächsten Mal noch einmal mit, als ganzer Stand.
        counts.add(now, "gesetzt", "minecraft:wheat", 1);
        counts.sent(first.get(0), now);
        require(counts.pending().get(0).body().toString().contains("\"minecraft:wheat\":6"), "changed while sending");
        counts.sent(counts.pending().get(0), now + Counts.BUCKET_MS);
        require(counts.pending().isEmpty() && counts.save(now + Counts.BUCKET_MS).size() == 0, "done buckets are forgotten");
        counts.add(now, "weg", "walk", 250);
        Counts again = new Counts("lauf0002");
        again.load(counts.save(now));
        require(again.pending().size() == 1 && again.pending().get(0).run().equals("lauf0001"), "survives a restart");

        // Zwischendurch gehen nur fertige Eimer raus.
        Counts half = new Counts("lauf0003");
        half.add(now, "gesetzt", "minecraft:wheat", 1);
        require(half.pending(now).isEmpty(), "the running bucket waits");
        half.add(now + Counts.BUCKET_MS, "gesetzt", "minecraft:wheat", 1);
        require(half.pending(now + Counts.BUCKET_MS).get(0).versions().keySet().equals(java.util.Set.of(1000L)), "only finished buckets");

        require(Playtime.seconds("Deine Spielzeit: 3 Tage, 4 Stunden und 5 Minuten") == 3 * 86400 + 4 * 3600 + 5 * 60, "long form");
        require(Playtime.seconds("12d 3h 2m 1s") == 12 * 86400 + 3 * 3600 + 121, "short form");
        require(Playtime.seconds("Keine Zahl 5 Münzen") == -1, "no time");
        require(Playtime.read(List.of("Spielzeit: 10h", "Davon aktiv: 7h")).seconds() == 7 * 3600, "active line");
        require(Playtime.read(List.of("Gesamt: 10h", "AFK: 4h")).seconds() == 6 * 3600, "total minus afk");
        require(Playtime.read(List.of("Du spielst seit 2h 30m")).seconds() == 9000, "single line");
        require(Playtime.read(List.of("Hallo")) == null, "nothing");
        require(Playtime.read(List.of("Ben: bin in 5 min da")) == null, "chat is not a play time");
        require(Playtime.read(List.of("Ben: bin in 5 min da", "Spielzeit: 3h")).seconds() == 3 * 3600, "play time after chat");

        List<String> before = List.of("a", "me", "b"), after = List.of("a", "b", "me");
        require(Ranks.changes(before, after, List.of("A", "B", "Ich"), "me", false).equals(List.of(new Ranks.Change(true, "B", 3))), "overtaken");
        require(Ranks.changes(after, before, List.of("A", "Ich", "B"), "me", false).equals(List.of(new Ranks.Change(false, "B", 2))), "climbed");
        require(Ranks.changes(before, before, List.of("A", "Ich", "B"), "me", true).isEmpty(), "unchanged");
        require(Ranks.changes(List.of("me", "b"), before, List.of("A", "Ich", "B"), "me", false).isEmpty(), "a new member has not overtaken anyone");
        require(Ranks.changes(List.of("me", "b"), before, List.of("A", "Ich", "B"), "me", true).size() == 1, "in an event everyone starts at 0");
        require(Ranks.changes(List.of(), before, List.of("A", "Ich", "B"), "me", true).isEmpty(), "first look says nothing");
    }

    private static void require(boolean ok, String what) {
        if (!ok) throw new AssertionError("Stats: " + what);
    }
}
