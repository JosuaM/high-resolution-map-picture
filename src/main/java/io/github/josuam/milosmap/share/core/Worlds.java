package io.github.josuam.milosmap.share.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Which worlds a map takes blocks from, and in which areas. Only the owner of the map decides that: the mod asks the map
 * server and sends nothing from anywhere else.
 */
public record Worlds(List<World> list, Map<String, String> lobbies) {
    /** Further than a world reaches. */
    private static final int EDGE = 30_000_000;

    public Worlds(List<World> list) {
        this(list, Map.of());
    }

    /**
     * A part of a world. {@code yMin} and {@code yMax} (both or neither, inclusive): the owner of the map wants a cross-section here
     * instead of the surface, for example for a base inside a cave. The mod then looks only from {@code yMax} down to {@code yMin}
     * and reports the first block it sees there. That differs from the usual "what you see from above"; only the owner sets it.
     */
    public record Area(String name, String dimension, int x1, int z1, int x2, int z2, Integer yMin, Integer yMax) {
        public Area(String name, String dimension, int x1, int z1, int x2, int z2) {
            this(name, dimension, x1, z1, x2, z2, null, null);
        }

        /** Whether this area shows a cross-section instead of the surface. */
        public boolean sliced() {
            return yMin != null && yMax != null;
        }
    }

    /**
     * A world of the map is recognised by {@code id} (spawn point and heights; the name of a world is not visible to the mod).
     * Without an {@code id} it is every world on its server, and only the areas count.
     */
    public record World(String name, String id, List<String> addresses, List<Area> areas, List<Area> locked) {
        public World(String name, String id, List<String> addresses, List<Area> areas) {
            this(name, id, addresses, areas, List.of());
        }

        /**
         * This world as it is looked at: with {@code everywhere} also outside the areas (a map server that keeps that for its
         * members), and never inside the {@code zones}.
         */
        public World widened(boolean everywhere, List<Area> zones) {
            if (!everywhere && zones.isEmpty()) return this;
            List<Area> all = new ArrayList<>(areas);
            if (everywhere) {
                for (String dimension : new String[] {"overworld", "nether", "end"}) {
                    all.add(new Area("", dimension, -EDGE, -EDGE, EDGE, EDGE));
                }
            }
            return new World(name, id, addresses, List.copyOf(all), List.copyOf(zones));
        }

        /** Whether a lock zone of the map covers this column. */
        public boolean locked(String dimension, int x, int z) {
            dimension = Caves.surface(dimension);
            for (Area a : locked) if (a.dimension.equals(dimension) && x >= a.x1 && x <= a.x2 && z >= a.z1 && z <= a.z2) return true;
            return false;
        }

        boolean wildcard() {
            return id.isEmpty();
        }

        boolean onAddress(String address) {
            if (addresses.isEmpty()) return true;
            String here = bare(address);
            for (String allowed : addresses) if (here.equals(allowed) || here.endsWith("." + allowed)) return true;
            return false;
        }

        /** The area a column belongs to, or {@code null}. */
        public Area areaAt(String dimension, int x, int z) {
            if (locked(dimension, x, z)) return null;
            dimension = Caves.surface(dimension);
            for (Area a : areas) if (a.dimension.equals(dimension) && x >= a.x1 && x <= a.x2 && z >= a.z1 && z <= a.z2) return a;
            return null;
        }

        public boolean touchesChunk(String dimension, int cx, int cz) {
            int x = cx << 4, z = cz << 4;
            // Zones cover whole chunks.
            if (locked(dimension, x, z)) return false;
            dimension = Caves.surface(dimension);
            for (Area a : areas) if (a.dimension.equals(dimension) && x + 15 >= a.x1 && x <= a.x2 && z + 15 >= a.z1 && z <= a.z2) return true;
            return false;
        }

        public String areaNames() {
            List<String> names = new ArrayList<>();
            for (Area a : areas) if (!a.name.isEmpty()) names.add(a.name);
            return String.join(", ", names);
        }
    }

    /** The world named outright (not "every world of the server"), or {@code null}. Used to let one map's exact world win over another map's wildcard. */
    public World findExact(String address, String id) {
        if (address == null || id == null || id.isEmpty()) return null;
        for (World w : list) {
            if (!w.id.isEmpty() && w.id.equals(id) && w.onAddress(address)) return w;
        }
        return null;
    }

    /** The world a player is in, or {@code null} if it is none of this map. One that is named outright wins over "every world". */
    public World find(String address, String id) {
        if (address == null || id == null) return null;
        World any = null;
        for (World w : list) {
            if (!w.onAddress(address)) continue;
            if (w.id.equals(id)) return w;
            if (w.wildcard() && any == null) any = w;
        }
        return any;
    }

    /** What is kept about the last world of the map you were in, for {@link #remembered}. */
    public static String memory(String address, String id) {
        return address + " " + id;
    }

    /**
     * The world to assume when you join a server straight into the Nether or the End, where a world cannot be recognised: the
     * last one of the map behind this address, as long as the spawn point the server names is still the same. {@code null}
     * otherwise: then nothing is shared until you have been in the Overworld.
     */
    public static String remembered(String memory, String address, int spawnX, int spawnZ) {
        if (memory == null || address == null || !memory.startsWith(address + " ")) return null;
        String id = memory.substring(address.length() + 1);
        String[] parts = id.split("\\|");
        return parts.length >= 4 && parts[3].equals(spawnX + "," + spawnZ) ? id : null;
    }

    /** Whether any world of this map is behind this server address. */
    public boolean knowsAddress(String address) {
        for (World w : list) if (w.onAddress(address)) return true;
        return false;
    }

    public boolean isLobby(String address, String id) {
        if (address == null || id == null) return false;
        String here = bare(address), best = "";
        for (String allowed : lobbies.keySet()) {
            if (allowed.length() > best.length() && (here.equals(allowed) || here.endsWith("." + allowed))) best = allowed;
        }
        return id.equals(lobbies.get(best));
    }

    public String addresses() {
        List<String> all = new ArrayList<>();
        for (World w : list) for (String a : w.addresses) if (!all.contains(a)) all.add(a);
        return String.join(", ", all);
    }

    private static String bare(String address) {
        return address.trim().toLowerCase(Locale.ROOT).replaceFirst(":\\d{1,5}$", "").replaceFirst("\\.+$", "");
    }

    /** Reads the answer of the map server. {@code null} if it is not one, or if the map has no worlds yet. */
    public static Worlds parse(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            JsonObject answer = JsonParser.parseString(text).getAsJsonObject();
            JsonElement worlds = answer.get("welten");
            Map<String, String> lobbies = new HashMap<>();
            if (answer.has("lobbys") && answer.get("lobbys").isJsonObject()) {
                for (var entry : answer.getAsJsonObject("lobbys").entrySet()) {
                    lobbies.put(bare(entry.getKey()), entry.getValue().getAsString());
                }
            }
            if (worlds == null || !worlds.isJsonArray()) return lobbies.isEmpty() ? null : new Worlds(List.of(), Map.copyOf(lobbies));
            List<World> list = new ArrayList<>();
            for (JsonElement element : worlds.getAsJsonArray()) {
                JsonObject w = element.getAsJsonObject();
                List<String> addresses = new ArrayList<>();
                for (JsonElement a : w.getAsJsonArray("adressen")) addresses.add(bare(a.getAsString()));
                List<Area> areas = new ArrayList<>();
                for (JsonElement a : w.getAsJsonArray("gebiete")) {
                    JsonObject g = a.getAsJsonObject();
                    Integer yMin = null, yMax = null;
                    JsonElement height = g.get("hoehe");
                    if (height != null && height.isJsonObject()) {
                        int von = height.getAsJsonObject().get("von").getAsInt(), bis = height.getAsJsonObject().get("bis").getAsInt();
                        if (von <= bis) {
                            yMin = von;
                            yMax = bis;
                        }
                    }
                    areas.add(new Area(g.get("name").getAsString(), g.get("dim").getAsString(),
                            g.get("x1").getAsInt(), g.get("z1").getAsInt(), g.get("x2").getAsInt(), g.get("z2").getAsInt(), yMin, yMax));
                }
                list.add(new World(w.get("name").getAsString(), w.get("kennung").getAsString(), List.copyOf(addresses), List.copyOf(areas)));
            }
            return new Worlds(List.copyOf(list), Map.copyOf(lobbies));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * @param body what the map server answered, to remember for the next start; {@code null} if it did not answer
     * @param problem why there is no answer, {@code null} if there is one
     */
    public record Answer(String body, Sender.State problem) {}

    /** Asks the map server in the background which worlds and areas apply. The future never fails. */
    public static CompletableFuture<Answer> ask(Line line) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(line.worlds()).timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer " + line.key()).build();
        } catch (IllegalArgumentException e) {
            http.close();
            return CompletableFuture.completedFuture(new Answer(null, Sender.State.WRONG_KEY));
        }
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream()).handle((response, failure) -> {
            if (failure != null) return new Answer(null, Sender.State.UNREACHABLE);
            try (InputStream in = response.body()) {
                return switch (response.statusCode()) {
                    case 200 -> new Answer(new String(in.readNBytes(256 << 10), StandardCharsets.UTF_8), null);
                    case 401 -> new Answer(null, Sender.State.WRONG_KEY);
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
