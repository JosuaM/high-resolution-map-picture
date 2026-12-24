package io.github.josuam.highresmap.share.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The maps of one map server, as {@code GET /<host>/karten} answers publicly: {@code {"karten":[{"id","name"}, ...]}}.
 * Every map keeps its own worlds and areas ({@link Worlds}); this only knows which maps exist and which one a world
 * belongs to.
 */
public record Maps(List<Entry> list) {
    /** One map of the server. {@code name} is what the player sees; the id is what goes into the address. */
    public record Entry(String id, String name) {}

    /** The map a world belongs to, and the world within it. */
    public record Found(String map, Worlds.World world) {}

    /**
     * @param body what the map server answered, to remember for the next start; {@code null} if it did not answer
     * @param problem why there is no answer, {@code null} if there is one
     */
    public record Answer(String body, Sender.State problem) {}

    /** Reads the answer of the map server. {@code null} if it is not one. An empty list is an answer, not a failure. */
    public static Maps parse(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            JsonElement karten = JsonParser.parseString(text).getAsJsonObject().get("karten");
            if (karten == null || !karten.isJsonArray()) return null;
            List<Entry> list = new ArrayList<>();
            for (JsonElement element : karten.getAsJsonArray()) {
                JsonObject k = element.getAsJsonObject();
                String id = k.get("id").getAsString();
                if (!id.matches("[a-z0-9]{1,24}")) continue;
                JsonElement name = k.get("name");
                list.add(new Entry(id, name != null && name.isJsonPrimitive() ? name.getAsString() : id));
            }
            return new Maps(List.copyOf(list));
        } catch (RuntimeException e) {
            return null;
        }
    }

    public Entry entry(String id) {
        for (Entry e : list) if (e.id().equals(id)) return e;
        return null;
    }

    /**
     * Which map a world belongs to: a world named outright wins over "every world of the server", over all maps. Within
     * one rank the order of {@code maps} decides. {@code null} if no map claims it (or the world is not recognised yet).
     */
    public static Found find(List<Entry> maps, Map<String, Worlds> worldsByMap, String address, String id) {
        for (Entry e : maps) {
            Worlds w = worldsByMap.get(e.id());
            if (w != null && w.isLobby(address, id)) return null;
        }
        for (Entry e : maps) {
            Worlds w = worldsByMap.get(e.id());
            Worlds.World hit = w == null ? null : w.findExact(address, id);
            if (hit != null) return new Found(e.id(), hit);
        }
        for (Entry e : maps) {
            Worlds w = worldsByMap.get(e.id());
            Worlds.World hit = w == null ? null : w.find(address, id);
            if (hit != null) return new Found(e.id(), hit);
        }
        return null;
    }

    /** Asks the map server in the background for its maps. Public: no key needed. The future never fails. */
    public static CompletableFuture<Answer> ask(Line line) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(line.maps()).timeout(Duration.ofSeconds(20)).build();
        } catch (IllegalArgumentException e) {
            http.close();
            return CompletableFuture.completedFuture(new Answer(null, Sender.State.WRONG_ADDRESS));
        }
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream()).handle((response, failure) -> {
            if (failure != null) return new Answer(null, Sender.State.UNREACHABLE);
            try (InputStream in = response.body()) {
                return switch (response.statusCode()) {
                    case 200 -> new Answer(new String(in.readNBytes(64 << 10), StandardCharsets.UTF_8), null);
                    case 404 -> new Answer(null, Sender.State.WRONG_ADDRESS);
                    default -> new Answer(null, Sender.State.UNREACHABLE);
                };
            } catch (IOException e) {
                return new Answer(null, Sender.State.UNREACHABLE);
            }
        }).completeOnTimeout(new Answer(null, Sender.State.UNREACHABLE), 45, TimeUnit.SECONDS)
                .whenComplete((answer, failure) -> http.shutdownNow());
    }
}
