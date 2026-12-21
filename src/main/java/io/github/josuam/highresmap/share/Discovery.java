package io.github.josuam.highresmap.share;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.share.core.Identity;
import io.github.josuam.highresmap.share.core.Line;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Finds a fitting public map server for the Minecraft server you are on. The mod itself contains no island address:
 * it only reads the public directory list of its own public project, which points to map servers that offer discovery.
 * Nothing is sent to the Minecraft server. Before anything is shown, the mod compares only its own name and UUID with
 * public member fingerprints. The real Mojang proof and the personal key are exchanged only after the player clicks.
 */
public final class Discovery {
    private static final URI INDEX = URI.create("https://raw.githubusercontent.com/JosuaM/high-resolution-map-picture/main/entdecken.json");
    private static final long RETRY_MS = 300_000;
    private static final int MOST_BYTES = 128 << 10;

    private record Server(URI directory, String authority, boolean secure) {}
    private record Offer(Server server, String map, String name) {}
    private record Request(String address, String ip, String uuid, String name) {}
    private record HttpAnswer(int status, String body) {}

    private static String server = "";
    private static int generation;
    private static CompletableFuture<Offer> finding;
    private static boolean offered;
    private static long nextAt;
    private static final Set<String> joining = ConcurrentHashMap.newKeySet();

    private Discovery() {}

    /** Leaving a server starts the lookup afresh. */
    public static void reset() {
        generation++;
        server = "";
        finding = null;
        offered = false;
        nextAt = 0;
    }

    /**
     * Once per tick while there is no connection line. A found connection is only offered; nothing connects by itself.
     * Game thread.
     */
    public static void tick(String address) {
        if (!ShareConfig.line.isBlank()) return;
        Minecraft mc = Minecraft.getInstance();
        if (address == null || mc.getUser() == null) {
            reset();
            return;
        }
        if (!address.equals(server)) {
            generation++;
            server = address;
            finding = null;
            offered = false;
            nextAt = 0;
        }
        if (offered || finding != null || System.currentTimeMillis() < nextAt) return;
        String uuid = mc.getUser().getProfileId().toString().replace("-", "").toLowerCase(Locale.ROOT);
        Request request = new Request(address, ShareClient.currentServerIp(), uuid, mc.getUser().getName());
        int started = generation;
        CompletableFuture<Offer> current = CompletableFuture.supplyAsync(() -> find(request));
        finding = current;
        current.whenComplete((offer, failure) -> Minecraft.getInstance().execute(() -> {
            if (finding != current) return;
            finding = null;
            if (started != generation || !ShareConfig.line.isBlank()) return;
            if (failure == null && offer != null) {
                offered = true;
                offer(offer);
            } else {
                nextAt = System.currentTimeMillis() + RETRY_MS;
            }
        }));
    }

    /** The lookup itself, in the background. No server address is put into a request: every directory answers its whole public list. */
    private static Offer find(Request request) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        try {
            JsonObject index = json(fetch(http, INDEX, MOST_BYTES).body());
            JsonElement verzeichnisse = index == null ? null : index.get("verzeichnisse");
            if (verzeichnisse == null || !verzeichnisse.isJsonArray()) return null;
            List<Server> servers = new ArrayList<>();
            for (JsonElement element : verzeichnisse.getAsJsonArray()) {
                if (!element.isJsonPrimitive() || servers.size() >= 8) continue;
                Server found = server(element.getAsString());
                if (found != null) servers.add(found);
            }
            for (Server s : servers) {
                Offer offer = findOn(http, s, request);
                if (offer != null) return offer;
            }
            return null;
        } catch (IOException | InterruptedException | NoSuchAlgorithmException | RuntimeException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return null;
        } finally {
            http.shutdown();
        }
    }

    private static Offer findOn(HttpClient http, Server s, Request request) throws IOException, InterruptedException, NoSuchAlgorithmException {
        JsonObject answer = json(fetch(http, s.directory(), MOST_BYTES).body());
        JsonElement karten = answer == null ? null : answer.get("karten");
        if (karten == null || !karten.isJsonArray()) return null;
        for (JsonElement element : karten.getAsJsonArray()) {
            if (!element.isJsonObject()) continue;
            JsonObject karte = element.getAsJsonObject();
            String id = text(karte, "id");
            if (!id.matches("[a-z0-9]{1,24}") || !member(karte.get("mitglieder"), request)) continue;
            if (!matches(karte.get("server"), request, false) && !matches(karte.get("ips"), request, true)) continue;
            String name = text(karte, "name");
            return new Offer(s, id, name.isBlank() ? id : name);
        }
        return null;
    }

    private static boolean matches(JsonElement list, Request request, boolean ips) {
        if (list == null || !list.isJsonArray()) return false;
        for (JsonElement element : list.getAsJsonArray()) {
            if (!element.isJsonPrimitive()) continue;
            String candidate = bare(element.getAsString());
            if (candidate.isEmpty()) continue;
            if (!ips && hostMatches(request.address(), candidate)) return true;
            if (ips && request.ip() != null && request.ip().equals(candidate)) return true;
        }
        return false;
    }

    private static boolean hostMatches(String host, String candidate) {
        host = bare(host);
        return isIp(candidate) ? host.equals(candidate) : host.equals(candidate) || host.endsWith("." + candidate);
    }

    private static boolean member(JsonElement list, Request request) throws NoSuchAlgorithmException {
        if (list == null || !list.isJsonArray()) return false;
        String uuid = "u:" + sha256(request.uuid());
        String name = "n:" + sha256(request.name().toLowerCase(Locale.ROOT));
        for (JsonElement element : list.getAsJsonArray()) {
            if (!element.isJsonPrimitive()) continue;
            String fingerprint = element.getAsString();
            if (fingerprint.equals(uuid) || fingerprint.equals(name)) return true;
        }
        return false;
    }

    private static void offer(Offer offer) {
        String command = "/map join " + offer.server().authority() + " " + offer.map();
        MutableComponent button = Component.translatable("high_resolution_map_picture.discover.button")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true).withClickEvent(new ClickEvent.RunCommand(command)));
        ShareClient.say(Component.translatable("high_resolution_map_picture.discover.found", offer.name(), button));
    }

    /** {@code /map join <host> <map>} behind the clickable offer: asks for a personal line and stores it only after success. */
    public static int join(String authority, String map) {
        if (!authority.matches("[A-Za-z0-9.-]{1,120}(?::[0-9]{1,5})?") || !map.matches("[a-z0-9]{1,24}")) {
            ShareClient.say(Component.translatable("high_resolution_map_picture.discover.failed").withStyle(ChatFormatting.RED));
            return 0;
        }
        String key = authority + "/" + map;
        if (!joining.add(key)) {
            ShareClient.say(Component.translatable("high_resolution_map_picture.discover.wait"));
            return 0;
        }
        ShareClient.say(Component.translatable("high_resolution_map_picture.discover.checking"));
        CompletableFuture.runAsync(() -> {
            try {
                String line = fetchLine(authority, map);
                Minecraft.getInstance().execute(() -> {
                    Component problem = ShareClient.share(true, line);
                    ShareClient.say(problem != null ? problem
                            : Component.translatable("high_resolution_map_picture.msg.share_on").withStyle(ChatFormatting.GREEN));
                });
            } catch (CertificateMissing e) {
                tell("high_resolution_map_picture.discover.no_certificate");
            } catch (NotMember e) {
                tell("high_resolution_map_picture.discover.not_member");
            } catch (Exception e) {
                tell("high_resolution_map_picture.discover.failed");
            } finally {
                joining.remove(key);
            }
        });
        return 1;
    }

    private static void tell(String translation) {
        Minecraft.getInstance().execute(() -> ShareClient.say(Component.translatable(translation).withStyle(ChatFormatting.RED)));
    }

    private static String fetchLine(String authority, String map) throws Exception {
        boolean local = authority.startsWith("localhost") || authority.startsWith("127.0.0.1");
        String scheme = local ? "http" : "https";
        Line proof = Line.parse(scheme + "://" + authority + "/" + map + "/#beitritt");
        if (proof == null) throw new IOException("bad address");
        Identity who = ShareClient.identity();
        if (who.certificate() == null) throw new CertificateMissing();
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        try {
            HttpAnswer challenge = fetch(http, URI.create(scheme + "://" + authority + "/" + map + "/beitritt"), 4096);
            JsonObject first = json(challenge.body());
            String random = first == null || !first.has("zufall") ? "" : first.get("zufall").getAsString();
            if (!random.matches("[0-9a-f]{64}")) throw new IOException("bad challenge");
            JsonObject answer = JsonParser.parseString(who.answer(proof, random)).getAsJsonObject();
            answer.addProperty("zufall", random);
            HttpAnswer joined = post(http, URI.create(scheme + "://" + authority + "/" + map + "/beitritt"), answer.toString());
            JsonObject body = json(joined.body());
            String fehler = body != null && body.has("fehler") ? body.get("fehler").getAsString() : "";
            if (joined.status() == 403 && fehler.equals("kein Mitglied")) throw new NotMember();
            if (joined.status() != 200 || body == null || !body.has("zeile")) throw new IOException("join refused");
            String line = body.get("zeile").getAsString();
            Line parsed = Line.parse(line);
            if (parsed == null || !parsed.host().equals(authority) || !parsed.map().equals(map)) throw new IOException("bad line");
            return line;
        } finally {
            http.shutdown();
        }
    }

    private static Server server(String text) {
        try {
            URI uri = new URI(text.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            boolean local = host.equals("localhost") || host.equals("127.0.0.1");
            if (host.isEmpty() || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) return null;
            if (!scheme.equals("https") && !(scheme.equals("http") && local)) return null;
            if (!uri.getRawPath().endsWith("/entdecken")) return null;
            int port = uri.getPort();
            if (port == (scheme.equals("https") ? 443 : 80)) port = -1;
            return new Server(uri, port < 0 ? host : host + ":" + port, scheme.equals("https"));
        } catch (Exception e) {
            return null;
        }
    }

    private static HttpAnswer fetch(HttpClient http, URI uri, int max) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15)).build();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(max + 1);
            if (bytes.length > max) throw new IOException("answer too large");
            return new HttpAnswer(response.statusCode(), new String(bytes, StandardCharsets.UTF_8));
        }
    }

    private static HttpAnswer post(HttpClient http, URI uri, String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(MOST_BYTES + 1);
            if (bytes.length > MOST_BYTES) throw new IOException("answer too large");
            return new HttpAnswer(response.statusCode(), new String(bytes, StandardCharsets.UTF_8));
        }
    }

    private static JsonObject json(String text) {
        try {
            JsonElement element = JsonParser.parseString(text);
            return element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String text(JsonObject object, String field) {
        JsonElement element = object.get(field);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    private static String bare(String address) {
        String bare = address == null ? "" : address.trim().toLowerCase(Locale.ROOT);
        if (bare.endsWith(":25565")) bare = bare.substring(0, bare.length() - 6);
        while (bare.endsWith(".")) bare = bare.substring(0, bare.length() - 1);
        return bare;
    }

    private static boolean isIp(String text) {
        return text.matches("\\d{1,3}(?:\\.\\d{1,3}){3}") || text.matches("[0-9a-f:]{2,64}") && text.contains(":");
    }

    private static String sha256(String text) throws NoSuchAlgorithmException {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder(digest.length * 2);
        for (byte b : digest) out.append(String.format("%02x", b));
        return out.toString();
    }

    private static class CertificateMissing extends Exception {}
    private static class NotMember extends Exception {}
}
