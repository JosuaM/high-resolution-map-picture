package io.github.josuam.highresmap.inbox;

import java.util.Locale;
import com.google.gson.JsonObject;
import io.github.josuam.highresmap.feature.Text;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Die Nachrichten aus den Objekten der Art {@code inbox}. Ohne Minecraft, damit der Selbsttest sie prüfen kann. */
public final class Mail {
    public static final int TEXT = 500, PER_HOUR = 3;

    public record Person(String id, String name) {}

    public record Message(String id, int rev, Person from, Person to, String text, long created, boolean read, JsonObject object) {}

    private Mail() {}

    /** Ohne Bindestriche, klein: so führt der Server die Spieler. */
    public static String key(String uuid) {
        return uuid == null ? "" : uuid.replace("-", "").toLowerCase(Locale.ROOT);
    }

    /** {@code null} für alles, was keine lesbare Nachricht ist (etwa global gelöscht). */
    public static Message of(JsonObject object) {
        try {
            JsonObject data = object.getAsJsonObject("daten");
            if (!data.has("text")) return null;
            return new Message(object.get("id").getAsString(), object.get("rev").getAsInt(), person(data.getAsJsonObject("sender")),
                    person(data.getAsJsonObject("empfaenger")), Text.plain(data.get("text").getAsString(), 2000),
                    Instant.parse(object.get("erstelltAm").getAsString()).toEpochMilli(),
                    data.has("gelesenAm") && !data.get("gelesenAm").isJsonNull(), object);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Person person(JsonObject person) {
        String name = person.has("name") ? Text.plain(person.get("name").getAsString(), 32) : "";
        return new Person(key(person.get("id").getAsString()), name.isBlank() ? "?" : name);
    }

    /** Alle lesbaren, die neueste zuerst. */
    public static List<Message> all(List<JsonObject> objects) {
        List<Message> list = new ArrayList<>();
        for (JsonObject object : objects) {
            Message message = of(object);
            if (message != null) list.add(message);
        }
        list.sort(Comparator.comparingLong(Message::created).reversed());
        return list;
    }

    public static List<Message> received(List<JsonObject> objects, String me) {
        return all(objects).stream().filter(m -> m.to.id.equals(me)).toList();
    }

    public static List<Message> sent(List<JsonObject> objects, String me) {
        return all(objects).stream().filter(m -> m.from.id.equals(me)).toList();
    }

    /** Wie viele Nachrichten in dieser Stunde noch gehen (ohne Helferrecht). Der Server zählt genau, auch Ausgeblendetes. */
    public static int left(List<JsonObject> objects, String me, long now) {
        long recent = sent(objects, me).stream().filter(m -> m.created > now - 3_600_000L).count();
        return (int) Math.max(0, PER_HOUR - recent);
    }
}
