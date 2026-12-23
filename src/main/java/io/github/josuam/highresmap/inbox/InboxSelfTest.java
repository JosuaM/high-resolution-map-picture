package io.github.josuam.highresmap.inbox;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.josuam.highresmap.feature.Text;
import java.time.Instant;
import java.util.List;

/** Prüft das Postfach ohne Minecraft (Teil von {@code ./gradlew selfTest}). */
public final class InboxSelfTest {
    private InboxSelfTest() {}

    public static void run() {
        String me = Mail.key("11111111-2222-3333-4444-555555555555");
        require(me.equals("11111111222233334444555555555555"), "uuid without dashes: " + me);
        long now = Instant.parse("2026-12-23T12:00:00Z").toEpochMilli();
        List<JsonObject> objects = List.of(
                message("a", "99999999222233334444555555555555", me, "Hallo §cdu\u0007", "2026-12-23T10:00:00Z", null),
                message("b", me, "99999999222233334444555555555555", "Antwort", "2026-12-23T11:30:00Z", "2026-12-23T11:31:00Z"),
                message("c", me, "99999999222233334444555555555555", "alt", "2026-12-23T10:00:00Z", null),
                JsonParser.parseString("{\"id\":\"weg\",\"typ\":\"inbox\",\"rev\":2,\"daten\":{}}").getAsJsonObject());
        require(Mail.all(objects).stream().map(Mail.Message::id).toList().getFirst().equals("b"), "newest first");
        require(Mail.all(objects).size() == 3, "a removed message has no text and is left out");
        var received = Mail.received(objects, me);
        require(received.size() == 1 && !received.getFirst().read() && received.getFirst().text().equals("Hallo cdu"), "received: " + received);
        require(Mail.sent(objects, me).size() == 2, "sent");
        require(Mail.left(objects, me, now) == 2, "one sent in the last hour leaves two: " + Mail.left(objects, me, now));
        require(Text.plain("a\nb\u202ec", 10).equals("a\nbc"), "plain text keeps line breaks, drops direction marks");
        require(Text.plain("abcdef", 3).equals("abc"), "plain text is cut");
    }

    private static JsonObject message(String id, String from, String to, String text, String at, String read) {
        JsonObject data = new JsonObject(), sender = new JsonObject(), receiver = new JsonObject(), object = new JsonObject();
        sender.addProperty("id", from);
        sender.addProperty("name", "Von");
        receiver.addProperty("id", to);
        receiver.addProperty("name", "An");
        data.add("sender", sender);
        data.add("empfaenger", receiver);
        data.addProperty("text", text);
        data.addProperty("gelesenAm", read);
        object.addProperty("id", id);
        object.addProperty("rev", 1);
        object.addProperty("erstelltAm", at);
        object.add("daten", data);
        return object;
    }

    private static void require(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("Inbox: " + what);
    }
}
