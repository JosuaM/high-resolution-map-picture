package io.github.josuam.milosmap.trail;

import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Prüft Verläufe ohne Minecraft (Teil von {@code ./gradlew selfTest}). */
public final class TrailSelfTest {
    private TrailSelfTest() {}

    public static void run() {
        List<History.Entry> entries = new ArrayList<>(List.of(point(0, "overworld", 0), point(20_000, "overworld", 30),
                // Ein Sprung, eine andere Dimension und eine lange Pause mit Abstand beginnen je einen neuen Weg.
                point(40_000, "overworld", 5000), point(60_000, "nether", 5000), point(80_000, "nether", 5010),
                point(2_000_000, "nether", 5200)));
        require(History.routes(entries).stream().map(List::size).toList().equals(List.of(2, 1, 2, 1)), "routes: " + History.routes(entries));
        entries.add(1, new History.Entry("positionsmodus", 10_000, false, null, "", 0, 0, 0, "", "aus"));
        require(History.routes(entries).get(0).size() == 1, "no line across the time the position was off");

        require("+5 cobblestone, -3 diamond".equals(History.moved(Map.of("diamond", 8), Map.of("diamond", 5, "cobblestone", 5),
                Map.of("cobblestone", 5), Map.of("diamond", 3))), "moved");
        // Was nur in der Kiste verschwindet, hat ein anderer genommen; was man nur selbst bekommt, kam von woanders.
        require(History.moved(Map.of("diamond", 8), Map.of(), Map.of(), Map.of()) == null, "somebody else");
        require(History.moved(Map.of(), Map.of(), Map.of(), Map.of("dirt", 3)) == null, "picked up");
        require("-2 diamond".equals(History.moved(Map.of("diamond", 8), Map.of(), Map.of(), Map.of("diamond", 2))), "partly somebody else");
        Map<String, Integer> many = new HashMap<>(), none = Map.of();
        for (int i = 0; i < 30; i++) many.put("very_long_item_name_" + i, 1);
        String words = History.moved(none, many, many, none);
        require(words != null && words.length() <= History.DETAILS && words.endsWith(", …"), "cut: " + words);

        History.Entry read = History.entry(JsonParser.parseString("{'folge':3,'typ':'aktion','zeit':'2026-12-23T10:00:05.000Z',"
                .concat("'clientZeit':'2026-12-23T10:00:00.000Z','sicherheit':'unsicher','welt':1,'dimension':'overworld','x':-3,'y':64,'z':7,")
                .concat("'block':'minecraft:chest','details':'-1 diamond'}")).getAsJsonObject());
        require(read != null && read.unsure() && read.world() == 1 && read.x() == -3 && read.time() == 1798020000000L, "entry: " + read);
        History.Entry gap = History.entry(JsonParser.parseString("{'typ':'luecke','zeit':'2026-12-23T10:00:00.000Z','sicherheit':'sicher'}").getAsJsonObject());
        require(gap != null && !gap.placed(), "an entry without a place");
        History.Segment segment = History.segment(JsonParser.parseString("{'id':'t1','rev':2,'daten':{'spieler':{'name':'Alex'},"
                .concat("'startAm':'2026-12-23T10:00:00.000Z','endeAm':null,'zaehler':{'bewegen':4,'block':2,'aktion':1,'luecken':0}}}")).getAsJsonObject());
        require(segment != null && segment.end() == 0 && segment.moves() == 4 && segment.actions() == 1, "segment: " + segment);

        require(LocalTrail.csv(List.of(read)).split("\n")[1].equals("2026-12-23T10:00:00Z,aktion,overworld,-3,64,7,minecraft:chest,-1 diamond,nein"),
                "csv: " + LocalTrail.csv(List.of(read)));
        files();
    }

    private static void files() {
        try {
            Path folder = Files.createTempDirectory("milosmap-trail"), file = folder.resolve("trail.jsonl");
            LocalTrail trail = new LocalTrail(file);
            trail.add(point(1, "minecraft_overworld", 1));
            trail.save().run();
            trail.add(point(2, "minecraft_overworld", 2));
            trail.save().run();
            require(trail.save() == null, "nothing new, nothing written");
            Files.writeString(file, "{\"type\":\"bew", StandardOpenOption.APPEND);
            require(new LocalTrail(file).entries().size() == 2, "read again, a torn line is skipped");
            LocalTrail after = new LocalTrail(file);
            after.add(point(3, "minecraft_overworld", 3));
            after.save().run();
            require(new LocalTrail(file).entries().size() == 3, "the entry after a torn line is kept");
            for (int i = 0; i < LocalTrail.MOST + 5000; i++) trail.add(point(10 + i, "minecraft_overworld", i));
            trail.save().run();
            LocalTrail again = new LocalTrail(file);
            require(again.entries().size() == LocalTrail.MOST && again.entries().get(LocalTrail.MOST - 1).x() == LocalTrail.MOST + 4999,
                    "only the newest are kept: " + again.entries().size());
            again.clear().run();
            require(!Files.exists(file) && again.entries().isEmpty(), "cleared");
            Files.delete(folder);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static History.Entry point(long time, String dimension, int x) {
        return new History.Entry(History.MOVE, time, false, null, dimension, x, 64, 0, "", "");
    }

    private static void require(boolean ok, String what) {
        if (!ok) throw new AssertionError("trail: " + what);
    }
}
