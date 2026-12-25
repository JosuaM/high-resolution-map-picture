package io.github.josuam.milosmap.waypoints;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Prüft ohne Spiel und ohne Xaero, was die Wegpunkte lesen, rechnen und in Xaero tun. Läuft mit {@code ./gradlew selfTest}. */
public final class WaypointsSelfTest {
    private WaypointsSelfTest() {}

    /** Eine nachgebildete Minimap: je Welt Sets mit Wegpunkten. */
    private static final class Fake implements Minimap {
        String world = "server\noverworld";
        final Map<String, Map<String, List<Mark>>> worlds = new HashMap<>();

        List<Mark> list(String world, String set) {
            return worlds.computeIfAbsent(world, w -> new HashMap<>()).computeIfAbsent(set, s -> new ArrayList<>());
        }

        @Override public String world() { return world; }
        @Override public List<String> sets() { return List.of("gui.xaero_default"); }
        @Override public boolean contains(String world, String set, Mark mark) { return list(world, set).contains(mark); }
        @Override public boolean add(String world, String set, Mark mark) { return list(world, set).add(mark); }
        @Override public boolean remove(String world, String set, Mark mark) { return list(world, set).remove(mark); }
        @Override public void save(String world) {}
    }

    private static JsonObject set(String id, String name, int world) {
        return JsonParser.parseString("{\"id\":\"" + id + "\",\"typ\":\"waypoint_set\",\"rev\":1,\"welt\":" + world
                + ",\"sichtbarkeit\":\"oeffentlich\",\"daten\":{\"name\":\"" + name + "\"}}").getAsJsonObject();
    }

    private static JsonObject point(String id, String set, String title, String positions) {
        return JsonParser.parseString("{\"id\":\"" + id + "\",\"typ\":\"waypoint\",\"rev\":1,\"welt\":1,\"daten\":{\"set\":\"" + set
                + "\",\"titel\":\"" + title + "\",\"positionen\":" + positions + ",\"kopplung\":\"gekoppelt\",\"farbe\":\"#ff5555\"}}").getAsJsonObject();
    }

    private static void check(boolean right, String what) {
        if (!right) throw new IllegalStateException("Waypoints: " + what);
    }

    public static void run() throws Exception {
        List<JsonObject> groupObjects = List.of(set("s1", "Bahnhof von Vyt3xx", 1), set("s2", "Andere Welt", 2));
        List<JsonObject> pointObjects = new ArrayList<>(List.of(
                point("p1", "s1", "Tor", "{\"overworld\":{\"x\":-17,\"y\":70,\"z\":800}}"),
                point("p2", "s2", "Fremd", "{\"overworld\":{\"x\":0,\"z\":0}}")));
        List<Points.Group> groups = Points.groups(groupObjects, 1);
        List<Points.Point> points = Points.points(pointObjects, groups);
        check(groups.size() == 1 && points.size() == 1, "other worlds are not filtered out");
        Points.Point gate = points.getFirst();
        check(gate.at(Points.NETHER).equals(new Points.Pos(-3, 70, 100)), "Nether side wrong: " + gate.at(Points.NETHER));
        check(gate.at(Points.END) == null && gate.all().size() == 2, "a coupled point has two sides");
        check(Points.moved(gate, Points.NETHER, new Points.Pos(5, null, 6)).toString()
                .equals("{\"positionen\":{\"nether\":{\"x\":5,\"z\":6}},\"kopplung\":\"gekoppelt\"}"), "a coupled point keeps one side only");
        check(Points.decoupled(gate).getAsJsonObject("positionen").size() == 2, "decoupling stores both sides");
        check(Points.coupled(gate, Points.NETHER).getAsJsonObject("positionen").has("nether"), "coupling takes the side you stand on");
        check(Colors.of("#ff5555") == 12 && Colors.of("") == 14 && Colors.of("red") == 14, "colours");

        Fake xaero = new Fake();
        XaeroState state = new XaeroState();
        XaeroSync sync = new XaeroSync(state, xaero);
        String over = "server\noverworld", nether = "server\nnether", name = XaeroSync.online(groups.getFirst().name());
        check(name.equals("[Online] Bahnhof von Vyt3xx"), "online sets are recognisable in Xaero");
        XaeroSync.Result result = sync.fetch("m", groups.getFirst(), points, Points.OVERWORLD, false);
        check(result.added() == 1 && xaero.list(over, name).size() == 1 && xaero.list(nether, name).isEmpty(), "first fetch");
        xaero.world = nether;
        sync.update("m", groups, points, Points.NETHER, true);
        check(xaero.list(nether, name).size() == 1 && xaero.list(nether, name).getFirst().x() == -3, "the Nether side comes in the Nether");
        xaero.world = over;
        check(sync.fetch("m", groups.getFirst(), points, Points.OVERWORLD, false).added() == 0, "a point is entered once only");

        // Own deletions stay, until the set is restored.
        xaero.list(over, name).clear();
        sync.update("m", groups, points, Points.OVERWORLD, true);
        sync.fetch("m", groups.getFirst(), points, Points.OVERWORLD, false);
        check(xaero.list(over, name).isEmpty(), "a deleted point came back");
        check(sync.fetch("m", groups.getFirst(), points, Points.OVERWORLD, true).added() == 1, "restoring the set");

        // Changes of the team reach the points that are still as entered, not the ones you changed yourself.
        Minimap.Mark own = new Minimap.Mark(1, 2, 3, "Meins", 0);
        xaero.list(over, name).add(own);
        pointObjects.set(0, point("p1", "s1", "Neues Tor", "{\"overworld\":{\"x\":40,\"y\":70,\"z\":800}}"));
        pointObjects.add(point("p3", "s1", "Zweites", "{\"overworld\":{\"x\":8,\"z\":8}}"));
        points = Points.points(pointObjects, groups);
        sync.update("m", groups, points, Points.OVERWORLD, true);
        check(xaero.list(over, name).size() == 3 && xaero.list(over, name).contains(own)
                && xaero.list(over, name).stream().anyMatch(m -> m.name().equals("Neues Tor") && m.x() == 40), "live update: " + xaero.list(over, name));
        check(xaero.list(nether, name).stream().anyMatch(m -> m.x() == 5 && m.name().equals("Neues Tor")), "live update of the other dimension");

        // Not live any more: nothing changes.
        sync.liveGroup("m", "s1", false);
        pointObjects.set(0, point("p1", "s1", "Drittes Tor", "{\"overworld\":{\"x\":40,\"y\":70,\"z\":800}}"));
        sync.update("m", groups, Points.points(pointObjects, groups), Points.OVERWORLD, true);
        check(xaero.list(over, name).stream().noneMatch(m -> m.name().equals("Drittes Tor")), "changed although not live");

        // A single point into a set of your choice is moved there, not doubled.
        sync.put("m", points.stream().filter(p -> p.id().equals("p1")).findFirst().orElseThrow(), "Eigenes", Points.OVERWORLD);
        check(xaero.list(over, "Eigenes").size() == 1 && xaero.list(over, name).size() == 2, "moving a single point");
        sync.fetch("m", groups.getFirst(), points, Points.OVERWORLD, false);
        check(xaero.list(over, "Eigenes").size() == 1 && xaero.list(over, name).size() == 2, "the set fetch doubled it");

        // Gone on the map server: removed once everything is loaded, never before.
        pointObjects.removeIf(o -> o.get("id").getAsString().equals("p3"));
        points = Points.points(pointObjects, groups);
        sync.update("m", groups, points, Points.OVERWORLD, false);
        check(xaero.list(over, name).size() == 2, "removed before everything was loaded");
        sync.update("m", groups, points, Points.OVERWORLD, true);
        check(xaero.list(over, name).equals(List.of(own)), "a deleted point stayed: " + xaero.list(over, name));

        Path file = Files.createTempFile("waypoints", ".json");
        state.lastSet = "Eigenes";
        state.save(file);
        XaeroState again = XaeroState.load(file);
        check("Eigenes".equals(again.lastSet) && again.scope("m").points.containsKey("p1") && !again.empty("m") && again.empty("x"), "state is not kept");
        Files.delete(file);
    }
}
