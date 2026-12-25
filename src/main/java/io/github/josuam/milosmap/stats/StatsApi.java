package io.github.josuam.milosmap.stats;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.josuam.milosmap.share.ShareClient;
import io.github.josuam.milosmap.share.core.Identity;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Duration;
import java.util.Base64;

/**
 * Die Verbindung zum Stats-Server des Clans (nicht zum Minecraft-Server). Angemeldet wird mit dem Mojang-Ausweis, den das
 * Spiel ohnehin hat; ein Passwort oder Zugangstoken ist nicht dabei. Alle Aufrufe blockieren: nur vom Stats-Thread.
 */
final class StatsApi {
    static final String ADDRESS = "https://stats-api.cc-insel.de";
    /** Öffentliche Mitgliederliste der Insel: Wer nicht darin steht, fragt den Stats-Server gar nicht erst. */
    static final String MEMBERS = "https://cc-insel.de/s26map/members.json";

    /** {@code code} 0: nicht erreichbar. */
    static final class Failure extends IOException {
        final int code;

        Failure(int code, String what) {
            super(what);
            this.code = code;
        }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private String session;
    private long until;
    /** So viel geht die Uhr dieses PCs gegenüber dem Server nach (ms). */
    private volatile long behind;
    /** CastCrafter kennt keine Gesamtwerte dieses Spielers: Sein eigener Statistik-Bildschirm darf sie liefern. */
    private volatile boolean totalsMissing;
    /** "offen", "ja" oder "nein", wie der Server es bei der Anmeldung sagt. */
    private volatile String consent = "offen";

    /** Nur für Tests: {@code -Dmilosmap.statsUrl}. */
    static String address() {
        String test = System.getProperty("milosmap.statsUrl");
        return test != null && test.startsWith("http://127.0.0.1:") ? test : ADDRESS;
    }

    String consent() { return consent; }

    boolean totalsMissing() { return totalsMissing; }

    /** Die Zeit des Servers: Eine falsch gestellte Uhr verschöbe sonst alles Gezählte aus den Events. */
    long now() { return System.currentTimeMillis() + behind; }

    boolean member(String uuid) throws IOException, InterruptedException {
        if (!address().equals(ADDRESS)) return true;
        HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(MEMBERS)).timeout(Duration.ofSeconds(15)).build(),
                HttpResponse.BodyHandlers.ofString());
        return answer.statusCode() == 200 && answer.body().replace("-", "").toLowerCase(java.util.Locale.ROOT).contains(uuid);
    }

    void login() throws IOException, InterruptedException {
        JsonObject start = send(HttpRequest.newBuilder(URI.create(address() + "/anmelden")));
        String random = start.get("zufall").getAsString();
        if (!random.matches("[a-z0-9]{1,12}-[0-9a-f]{24}-[A-Za-z0-9_-]{20,64}")) throw new Failure(0, "bad answer");
        Identity who = ShareClient.identity();
        Identity.Certificate c = who.certificate();
        // Nur gegen den Testserver auf diesem PC geht es ohne Ausweis (Spieltest).
        if (c == null && address().equals(ADDRESS)) throw new Failure(0, "no certificate");
        JsonObject body = new JsonObject();
        body.addProperty("zufall", random);
        body.addProperty("uuid", who.uuid().toString().replace("-", ""));
        body.addProperty("name", who.name());
        if (c != null) try {
            // Server-Adresse steht mit im Unterschriebenen, damit kein anderer Server die Antwort weiterreichen kann.
            String text = "insel-stats:v1:" + URI.create(address()).getHost() + ":" + random + ":" + who.name();
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(c.privateKey());
            signature.update(text.getBytes(StandardCharsets.UTF_8));
            Base64.Encoder base64 = Base64.getEncoder();
            body.addProperty("ablauf", c.expiresAt().toEpochMilli());
            body.addProperty("key", base64.encodeToString(c.publicKey().getEncoded()));
            body.addProperty("mojang", base64.encodeToString(c.mojangSignature()));
            body.addProperty("unterschrift", base64.encodeToString(signature.sign()));
        } catch (java.security.GeneralSecurityException e) {
            throw new Failure(0, "could not sign");
        }
        JsonObject answer = send(HttpRequest.newBuilder(URI.create(address() + "/anmelden")).POST(HttpRequest.BodyPublishers.ofString(body.toString())));
        session = answer.get("sitzung").getAsString();
        until = answer.get("bis").getAsLong();
        consent = answer.get("zustimmung").getAsString();
        if (answer.has("jetzt")) behind = answer.get("jetzt").getAsLong() - System.currentTimeMillis();
        noteTotals(answer);
    }

    private void noteTotals(JsonObject answer) {
        if (answer.has("gesamtFehlt")) totalsMissing = answer.get("gesamtFehlt").getAsBoolean();
    }

    JsonObject get(String path) throws IOException, InterruptedException {
        return call("GET", path, null);
    }

    JsonObject post(String path, JsonObject body) throws IOException, InterruptedException {
        JsonObject answer = call("POST", path, body);
        noteTotals(answer);
        return answer;
    }

    private JsonObject call(String method, String path, JsonObject body) throws IOException, InterruptedException {
        if (session == null || now() > until - 60_000) login();
        try {
            return once(method, path, body);
        } catch (Failure e) {
            if (e.code != 401) throw e;
            login();
            return once(method, path, body);
        }
    }

    private JsonObject once(String method, String path, JsonObject body) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create(address() + path)).header("Authorization", "Bearer " + session)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body.toString())));
    }

    private JsonObject send(HttpRequest.Builder request) throws IOException, InterruptedException {
        HttpResponse<String> answer = http.send(request.timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofString());
        if (answer.statusCode() != 200 || answer.body().length() > 2_000_000) throw new Failure(answer.statusCode(), "status " + answer.statusCode());
        try {
            return JsonParser.parseString(answer.body()).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new Failure(0, "bad answer");
        }
    }
}
