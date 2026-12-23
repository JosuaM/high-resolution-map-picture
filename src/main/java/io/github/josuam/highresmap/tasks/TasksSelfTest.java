package io.github.josuam.highresmap.tasks;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;

/** Prüft Aufgaben, Events und Todespunkte ohne Minecraft (Teil von {@code ./gradlew selfTest}). */
public final class TasksSelfTest {
    private TasksSelfTest() {}

    public static void run() {
        List<JsonObject> tasks = List.of(
                object("a", 1, "2026-12-23T10:00:00Z", "{'titel':'Alt','status':'offen','material':[{'text':'Holz','anzahl':'64','done':false},{'text':'Glas','anzahl':'2 Stacks','done':true}]}"),
                object("b", 1, "2026-12-23T11:00:00Z", "{'titel':'Neu','status':'offen'}"),
                object("c", 1, "2026-12-23T09:00:00Z", "{'titel':'Meins','status':'uebernommen','uebernommenVon':{'id':'0000-AB','name':'Steve'}}"),
                object("d", 1, "2026-12-23T12:00:00Z", "{'titel':'Fertig','status':'erledigt'}"),
                object("e", 2, "2026-12-23T12:00:00Z", "{'titel':'Andere Welt','status':'offen'}"));
        var list = Tasks.list(tasks, 1);
        require(list.stream().map(Tasks.Task::id).toList().equals(List.of("c", "b", "a", "d")), "order and world: " + list.stream().map(Tasks.Task::id).toList());
        require(list.get(0).claimerId().equals("0000ab") && list.get(0).claimer().equals("Steve"), "claimer");
        Tasks.Task old = list.get(2);
        require(old.material().get(0).words().equals("64× Holz") && old.material().get(1).words().equals("2 Stacks Glas"), "material words");
        var toggled = Tasks.toggled(old, 0);
        require(toggled.get(0).getAsJsonObject().get("done").getAsBoolean() && !old.material().get(0).done()
                && !old.object().getAsJsonObject("daten").getAsJsonArray("material").get(0).getAsJsonObject().get("done").getAsBoolean(), "toggle copies");

        List<JsonObject> events = List.of(
                object("x", 1, "2026-12-23T08:00:00Z", "{'name':'Erstes','zustand':'aktiv'}"),
                object("y", 1, "2026-12-23T09:00:00Z", "{'name':'Zweites','zustand':'aktiv'}"),
                object("z", 1, "2026-12-23T10:00:00Z", "{'name':'Vorbei','zustand':'beendet'}"));
        require(Tasks.running(events, 1).name().equals("Zweites"), "the newest running event");
        require(Tasks.running(events, 2) == null && Tasks.running(events, null) == null, "no event elsewhere");

        var death = Tasks.death(object("t", 1, "2026-12-23T10:00:00Z", "{'x':1,'y':-60,'z':2,'spieler':{'id':'AA-BB','name':'Alex'}}"));
        require(death != null && death.playerId().equals("aabb") && death.y() == -60, "death: " + death);
        require(Tasks.death(object("u", 1, "2026-12-23T10:00:00Z", "{}")) == null, "a removed death point");
    }

    private static JsonObject object(String id, int world, String at, String data) {
        JsonObject object = new JsonObject();
        object.addProperty("id", id);
        object.addProperty("welt", world);
        object.addProperty("erstelltAm", at);
        object.add("daten", JsonParser.parseString(data.replace('\'', '"')));
        return object;
    }

    private static void require(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("Tasks: " + what);
    }
}
