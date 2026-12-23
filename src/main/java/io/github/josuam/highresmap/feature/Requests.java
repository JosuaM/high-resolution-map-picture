package io.github.josuam.highresmap.feature;

import com.google.gson.JsonObject;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Schickt eine Objektanfrage an den Kartenserver, übernimmt die Antwort sofort in den Bestand und erklärt Fehler in Worten.
 * Antworten kommen auf dem Spielthread.
 */
public final class Requests {
    private static final List<String> KNOWN = List.of("konflikt", "limit", "rate", "kein_recht", "nicht_gefunden", "nicht_verbunden", "ungueltig");
    /** Ersetzt den Weg zum Server (Spieltest ohne Server). */
    private static Function<JsonObject, CompletableFuture<JsonObject>> way = ShareClient::object;

    private Requests() {}

    public static void useServer(Function<JsonObject, CompletableFuture<JsonObject>> other) {
        way = other == null ? ShareClient::object : other;
    }

    public static JsonObject request(String action, String type) {
        JsonObject request = new JsonObject();
        request.addProperty("aktion", action);
        if (type != null) request.addProperty("typ", type);
        return request;
    }

    /** Eine Anfrage zu einem vorhandenen Objekt, mit dessen Nummer. */
    public static JsonObject request(String action, String type, JsonObject object) {
        JsonObject request = request(action, type);
        request.addProperty("objektId", object.get("id").getAsString());
        request.addProperty("rev", object.get("rev").getAsInt());
        return request;
    }

    public static void send(JsonObject request, Consumer<JsonObject> done, Consumer<Component> failed) {
        CompletableFuture<JsonObject> answer = way.apply(request);
        if (answer == null) {
            failed.accept(error("nicht_verbunden", ""));
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        answer.whenComplete((result, failure) -> mc.execute(() -> {
            if (result == null || !result.has("ok") || !result.get("ok").getAsBoolean()) {
                String code = result != null && result.has("fehler") ? result.get("fehler").getAsString() : "nicht_verbunden";
                if (result != null && result.has("aktuellesObjekt") && result.get("aktuellesObjekt").isJsonObject())
                    keep(result.getAsJsonObject("aktuellesObjekt"));
                failed.accept(error(code, result != null && result.has("hinweis") ? result.get("hinweis").getAsString() : ""));
                return;
            }
            String action = request.get("aktion").getAsString();
            if (action.equals("loeschen") || action.equals("ausblenden")) gone(request.get("objektId").getAsString());
            else if (result.has("objekt") && result.get("objekt").isJsonObject()) keep(result.getAsJsonObject("objekt"));
            done.accept(result);
        }));
    }

    public static void keep(JsonObject object) {
        if (!object.has("id")) return;
        JsonObject event = new JsonObject();
        event.addProperty("objektId", object.get("id").getAsString());
        event.add("objekt", object);
        Members.objects().event(event);
    }

    private static void gone(String id) {
        JsonObject event = new JsonObject();
        event.addProperty("objektId", id);
        event.addProperty("geloescht", true);
        Members.objects().event(event);
    }

    private static Component error(String code, String hint) {
        MutableComponent text = Component.translatable("hrmp_inbox.error." + (KNOWN.contains(code) ? code : "other"), code);
        if (!hint.isBlank() && !hint.equals(code)) text.append(Component.literal(" (" + Text.plain(hint, 120) + ")"));
        return text;
    }
}
