package io.github.josuam.milosmap.share.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Keeps one connection to the map server and sends what is in the {@link Outbox}, one part at a time. Runs on its own thread;
 * whatever goes wrong there ends up as a {@link State} and never reaches the game.
 */
public final class Sender implements AutoCloseable {
    public enum State {
        CONNECTING, CONNECTED, UNREACHABLE, WRONG_ADDRESS, WRONG_KEY,
        NO_CERTIFICATE, CERTIFICATE_EXPIRED, CERTIFICATE_NOT_MOJANG, CERTIFICATE_SIGNATURE, CERTIFICATE_REFUSED, BANNED,
        MOD_TOO_OLD, SERVER_TOO_OLD, PROTOCOL, TOO_MANY, WRONG_WORLD, AREAS_CHANGED, MAP_FULL, REFUSED_DATA, STOPPED
    }

    /** The version of the protocol this mod speaks. A map server that needs another one says so (close code 4005). */
    public static final int PROTOCOL = 4;
    /** Spoken to a map server that does not know {@link #PROTOCOL} yet: blocks and positions, nothing else. */
    public static final int OLDEST_PROTOCOL = 3;

    /**
     * What a map server of protocol 4 adds to its welcome.
     *
     * @param everywhere it also takes what lies outside the areas and keeps it for members only
     * @param zones the lock zones: nothing from there is sent
     * @param world the number of the world on the map server, {@code null} if the map has none
     * @param unread unread messages in the mailbox
     */
    public record Welcome(boolean everywhere, JsonArray zones, Integer world, String role, boolean helper, int unread, boolean caves) {
        public Welcome(boolean everywhere, JsonArray zones, Integer world, String role, boolean helper, int unread) {
            this(everywhere, zones, world, role, helper, unread, false);
        }
    }

    /** The key for the members' channel of the map server, valid until {@code until} (milliseconds). */
    public record Token(String token, long until) {}

    public interface Listener {
        /** @param detail technical words for the log and for reporting a problem, never the key */
        void state(State state, String detail);

        /** The map server has taken a part. @param millis from noticing the oldest change in it to the server's answer */
        void sent(int columns, long millis);

        /** The map server names an address that says which version of the mod is the newest one, and this is what it says. */
        default void release(Release newest) {}

        /** The map server answered a question about which chunks it needs ({@link Reconciler}). */
        default void sync(JsonObject answer) {}

        /** The right the map server confirmed in its welcome: "besitzer", "team" or {@code null} for none. */
        default void rights(String rights) {}

        /** The additions of a map server of protocol 4, or {@code null} if this one speaks only protocol 3. */
        default void welcome(Welcome welcome) {}

        /** An object of the map was created, changed or removed ({@code objektNeu}). */
        default void object(JsonObject event) {}
    }

    /**
     * Columns of an old map that go out when nothing else is waiting. All methods are called on the thread of the sender.
     */
    public interface Bulk {
        /** The next part, whole chunks that fit into one part; empty if there is none right now. */
        List<Outbox.Item> next(Map<String, Integer> known);

        /** The map server has answered this part. */
        void done(List<Outbox.Item> items);

        /** It could not be sent: it is the next one again. */
        void back(List<Outbox.Item> items);
    }

    private volatile Bulk bulk;

    /** {@code null} ends it. */
    public void bulk(Bulk source) {
        bulk = source;
    }

    private static final long ACK_TIMEOUT_MS = 20_000;
    private static final long PING_MS = 50_000;
    /** The map server answers every ping: this long without a word from it means that the line is dead, even if nobody closed it. */
    private static final long SILENCE_MS = PING_MS + 25_000;
    private static final long FULL_PAUSE_MS = 600_000;
    /**
     * How long the map server may stay unreachable before it is told: the way there (and the server itself) drops a line
     * now and then for a few seconds, and that is no reason to alarm anyone. Only the self test shortens it.
     */
    static long quietOutageMs = 15_000;
    /** At least this long before trying again after something that may well be over later (only the self test shortens it). */
    static long laterPauseMs = 30_000;

    /** A message from the server, or the end of the connection ({@code text} is then the reason). */
    private record Event(int closeCode, String text) {}

    /** Ends a connection attempt for good: trying again would give the same answer. */
    private static final class Final extends Exception {
        final State state;

        Final(State state, String detail) {
            super(detail);
            this.state = state;
        }
    }

    /** Ends a connection attempt for now: it says more than "cannot be reached", and it is tried again after a pause. */
    private static final class Later extends IOException {
        final State state;

        Later(State state, String detail) {
            super(detail);
            this.state = state;
        }
    }

    private final Line line;
    /** The Minecraft server address and the world behind it this connection sends from. The map server checks both. */
    private final String address, world;
    /** The numeric address the game is really connected to, for the automatic discovery of this world ({@code null}: unknown). */
    private final String ip;
    private final Supplier<Identity> identity;
    private final Listener listener;
    private final Outbox outbox;
    private final Thread thread;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private volatile boolean running = true;
    private volatile boolean busy;
    /** Number of the current connection if its map server compares chunks, otherwise 0. */
    private volatile int syncing;
    /** Whether the map server of the current connection wants to know how old a compared picture is. */
    private volatile boolean aging;
    /** Number of the current connection if its map server keeps biomes, otherwise 0. */
    private volatile int biomes;
    /** Number of the current connection if its map server shows positions, otherwise 0. */
    private volatile int placing;
    /** The newest message about where you are that still has to go out; only the newest one counts. */
    private final AtomicReference<String> place = new AtomicReference<>();
    /** At least this long between two of them, as long as the map server does not say otherwise ({@code ortTakt}). */
    private static final long PLACE_MS = 2000;
    private volatile long placeMs = PLACE_MS;
    /** Falls back to {@link #OLDEST_PROTOCOL} once the map server says it does not know the newer one. */
    private volatile int protocol = PROTOCOL;
    /** Number of the current connection if it speaks protocol 4, otherwise 0. */
    private volatile int extended;
    /** The switch "show where I am": part of the sign-in, and told when it changes. */
    private volatile boolean positions = true;
    private volatile Token token;
    /** The block list of a map server as it was last fetched, with the server's mark for that version of it. */
    private record KnownBlocks(String address, String tag, Map<String, Integer> numbers) {}

    private static volatile KnownBlocks knownBlocks;
    private long tokenAskedAt;
    /** Messages of protocol 4 on their way, and the object requests the map server still has to answer (by their id). */
    private final LinkedBlockingQueue<String> toSay = new LinkedBlockingQueue<>();
    private final Map<Integer, CompletableFuture<JsonObject>> asked = new ConcurrentHashMap<>();
    private final AtomicInteger objectIds = new AtomicInteger();
    /** Said as the last message before the connection is closed. */
    private volatile String farewell;
    private volatile int refused;
    private int connections;
    private final LinkedBlockingQueue<String> toTell = new LinkedBlockingQueue<>();
    /** Where profiles of players are linked, as the map server said it ({@code {name, profil}}), or {@code null}. */
    private volatile JsonObject playerSource;
    /** "besitzer" or "team" while the map server lets this player manage the map, otherwise {@code null}. */
    private volatile String rights;
    /** Management commands on their way, and the ones the map server still has to answer (by their id). */
    private final LinkedBlockingQueue<String> toManage = new LinkedBlockingQueue<>();
    private final Map<Integer, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
    /** Far above the numbers a command carries as its own {@code id} (see {@link #manage}), so that the two never meet. */
    private final AtomicInteger manageIds = new AtomicInteger(1_000_000_000);
    private final Pace pace = new Pace();
    private State last;
    /** When the current outage began; {@code -1} while the last try worked. */
    private long downAt = -1;

    public Sender(Line line, String address, String world, Outbox outbox, Supplier<Identity> identity, Listener listener) {
        this(line, address, world, null, outbox, identity, listener);
    }

    public Sender(Line line, String address, String world, String ip, Outbox outbox, Supplier<Identity> identity, Listener listener) {
        this.line = line;
        this.address = address;
        this.world = world;
        this.ip = ip;
        this.outbox = outbox;
        this.identity = identity;
        this.listener = listener;
        thread = new Thread(this::run, "milosmap-share");
        thread.setDaemon(true);
    }

    public Sender start() {
        thread.start();
        return this;
    }

    @Override
    public void close() {
        running = false;
        // With a last message still to say, the loop ends by itself within a moment.
        if (farewell == null || extended == 0) thread.interrupt();
    }

    /**
     * Ends the connection and waits, at most this long, until the sender has put the part that was on its way back into the
     * outbox: only then does the outbox hold everything that still has to be sent.
     */
    public void close(long waitMs) {
        close();
        try {
            thread.join(waitMs);
            if (thread.isAlive()) thread.interrupt();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 0 while chunks cannot be compared with the map server, otherwise a number that is new for every connection. */
    public int syncing() {
        return syncing;
    }

    /** 0 while the map server keeps no biomes, otherwise a number that is new for every connection. */
    public int biomes() {
        return biomes;
    }

    /** Sends a message as it is. */
    public void say(String message) {
        if (biomes != 0) toSay.add(message);
    }

    /** Whether the map server takes the age of a picture along with a question ({@link Reconciler#ages}). */
    public boolean aging() {
        return aging;
    }

    /** 0 while the map server does not show positions, otherwise a number that is new for every connection. */
    public int placing() {
        return placing;
    }

    /** How long at least between two messages about where you are. */
    public long placeMs() {
        return placeMs;
    }

    /** Where you are now ({@code null}: do not show me). Replaces what has not gone out yet. */
    public void place(String dimension, Number x, Number z, boolean afk) {
        if (placing == 0) return;
        place.set(dimension == null ? "{\"ort\":null}" : "{\"ort\":{\"d\":\"" + dimension + "\",\"x\":" + x + ",\"z\":" + z + ",\"afk\":" + afk + "}}");
    }

    /** 0 unless the connection speaks protocol 4, otherwise a number that is new for every connection. */
    public int extended() {
        return extended;
    }

    /** The switch "show where I am". */
    public void positions(boolean on) {
        if (positions == on) return;
        positions = on;
        if (extended != 0) toSay.add("{\"positionen\":" + on + "}");
    }

    /**
     * The key for the members' channel, {@code null} without protocol 4. Shortly before it runs out a fresh one is asked for.
     */
    public Token token() {
        Token current = token;
        if (extended == 0 || current == null) return null;
        long now = System.currentTimeMillis();
        if (current.until() - now < 120_000 && now - tokenAskedAt > 10_000) {
            tokenAskedAt = now;
            toSay.add("{\"mitgliederToken\":true}");
        }
        return current.until() > now ? current : null;
    }

    /**
     * An object request ({@code aktion}, {@code typ}, {@code daten} and so on as the map server documents them). The answer
     * completes the future; without protocol 4 it completes at once with {@code {ok:false}}.
     */
    public CompletableFuture<JsonObject> object(JsonObject request) {
        if (extended == 0) {
            JsonObject no = new JsonObject();
            no.addProperty("ok", false);
            no.addProperty("fehler", "nicht_verbunden");
            return CompletableFuture.completedFuture(no);
        }
        int id = objectIds.incrementAndGet();
        CompletableFuture<JsonObject> answer = new CompletableFuture<>();
        asked.put(id, answer);
        toSay.add(objectMessage(id, request));
        answer.whenComplete((r, e) -> asked.remove(id));
        return answer.orTimeout(20, TimeUnit.SECONDS);
    }

    /** The people of the map (for members): {@code {ok, personen}}. Without protocol 4 it completes at once with {@code {ok:false}}. */
    public CompletableFuture<JsonObject> people() {
        if (extended == 0) {
            JsonObject no = new JsonObject();
            no.addProperty("ok", false);
            return CompletableFuture.completedFuture(no);
        }
        int id = objectIds.incrementAndGet();
        CompletableFuture<JsonObject> answer = new CompletableFuture<>();
        asked.put(id, answer);
        toSay.add("{\"personen\":{\"id\":" + id + "}}");
        answer.whenComplete((r, e) -> asked.remove(id));
        return answer.orTimeout(20, TimeUnit.SECONDS);
    }

    public JsonObject playerSource() {
        return playerSource;
    }

    private static String objectMessage(int id, JsonObject request) {
        JsonObject inner = request.deepCopy();
        inner.addProperty("id", id);
        JsonObject wrap = new JsonObject();
        wrap.add("objekt", inner);
        return wrap.toString();
    }

    /** An object request to be said right before the connection is closed ({@code null}: none). Call before {@link #close()}. */
    public void farewell(JsonObject request) {
        farewell = request == null ? null : objectMessage(0, request);
    }

    /** How many parts the map server has refused for good. */
    public int refused() {
        return refused;
    }

    /** Sends a message of the {@link Reconciler} to the map server. */
    public void tell(String message) {
        if (message != null && syncing != 0) toTell.add(message);
    }

    /** The right this player has on the map: "besitzer", "team" or {@code null}. */
    public String rights() {
        return rights;
    }

    /**
     * Sends a management command ({@code was} as the map server documents it) over this connection. The answer completes
     * the future; while this player may not manage the map it completes at once with {@code {fehler}}.
     */
    public CompletableFuture<JsonObject> manage(JsonObject command) {
        if (command == null || rights == null) {
            JsonObject refused = new JsonObject();
            refused.addProperty("fehler", "kein Recht");
            return CompletableFuture.completedFuture(refused);
        }
        // "einblenden" names the area to show again in "id", which the map server also answers with: it must not be overwritten.
        int id = command.has("id") ? command.get("id").getAsInt() : manageIds.incrementAndGet();
        CompletableFuture<JsonObject> answer = new CompletableFuture<>();
        pending.put(id, answer);
        command.addProperty("id", id);
        JsonObject wrap = new JsonObject();
        wrap.add("verwalten", command);
        toManage.add(wrap.toString());
        answer.whenComplete((r, e) -> pending.remove(id));
        return answer.orTimeout(20, TimeUnit.SECONDS);
    }

    /** How often a part may carry the surroundings, how many tokens must be free and how fast they refill (see {@link Pace#backgroundPace}). */
    public void backgroundPace(long gapMs, int need, long refillMs) {
        pace.backgroundPace(gapMs, need, refillMs);
    }

    /** Whether it has given up or was closed: this sender never connects again. */
    public boolean ended() {
        return !running || !thread.isAlive();
    }

    /** Whether no part is on its way to the map server. */
    public boolean idle() {
        return !busy;
    }

    private void report(State state, String detail) {
        if (!running || state == last) return;
        last = state;
        if (state == State.CONNECTED) downAt = -1;
        listener.state(state, detail);
    }

    private void run() {
        long pause = 2000;
        try {
            while (running) {
                long since = System.currentTimeMillis();
                try {
                    session();
                } catch (Final e) {
                    report(e.state, e.getMessage());
                    return;
                } catch (Later e) {
                    report(e.state, e.getMessage());
                    pause = Math.max(pause, laterPauseMs);
                } catch (IOException | ExecutionException | TimeoutException | RuntimeException e) {
                    // A short outage is only "connecting" again; a long one is told as unreachable, once.
                    long now = System.currentTimeMillis();
                    if (downAt < 0) downAt = now;
                    if (now - downAt >= quietOutageMs) report(State.UNREACHABLE, String.valueOf(e));
                    else report(State.CONNECTING, "again");
                }
                if (!running) return;
                if (System.currentTimeMillis() - since > 60_000) pause = 2000;
                Thread.sleep(pause);
                pause = Math.min(120_000, pause * 2);
            }
        } catch (InterruptedException e) {
            // switched off or left the server
        } catch (Throwable e) {
            report(State.STOPPED, String.valueOf(e));
        } finally {
            http.shutdownNow();
        }
    }

    /** One connection, from the handshake until it ends. */
    private void session() throws Final, IOException, ExecutionException, TimeoutException, InterruptedException {
        if (last == null || last == State.CONNECTED) report(State.CONNECTING, line.label());
        LinkedBlockingQueue<Event> events = new LinkedBlockingQueue<>();
        WebSocket socket;
        try {
            socket = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(15)).buildAsync(line.socket(), new Inbox(events)).get(20, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof WebSocketHandshakeException h && h.getResponse().statusCode() == 404) throw new Final(State.WRONG_ADDRESS, "HTTP 404");
            throw e;
        }
        try {
            JsonObject hello = new JsonObject();
            hello.addProperty("schluessel", line.key());
            int speaking = protocol;
            hello.addProperty("p", speaking);
            if (speaking >= 4) hello.addProperty("objektformat", 1);
            say(socket, hello.toString());
            String random;
            try {
                random = text(json(answer(events)), "zufall");
            } catch (Final e) {
                if (e.state != State.SERVER_TOO_OLD || speaking == OLDEST_PROTOCOL) throw e;
                protocol = OLDEST_PROTOCOL;
                throw new IOException("an older map server: again with protocol " + OLDEST_PROTOCOL);
            }
            // Only this shape is ever signed with the player's key.
            if (random == null || !random.matches("[0-9a-f]{64}")) throw new IOException("unexpected answer to the key");

            Identity who = identity.get();
            String proof;
            try {
                proof = who.answer(line, random);
            } catch (java.security.GeneralSecurityException e) {
                throw new Final(State.CERTIFICATE_SIGNATURE, "cannot sign: " + e);
            }
            JsonObject answer = JsonParser.parseString(proof).getAsJsonObject();
            JsonObject where = new JsonObject();
            where.addProperty("adresse", address);
            where.addProperty("kennung", world);
            if (ip != null) where.addProperty("ip", ip);
            answer.add("welt", where);
            boolean shown = positions;
            if (speaking >= 4) answer.addProperty("positionen", shown);
            say(socket, answer.toString());
            JsonObject welcome;
            try {
                welcome = json(answer(events));
            } catch (Final e) {
                if (e.state != State.CERTIFICATE_REFUSED) throw e;
                // An older map server does not say why; the two most common reasons can be told from here.
                State why = e.state;
                if (who.certificate() == null) why = State.NO_CERTIFICATE;
                else if (who.certificate().expiresAt().isBefore(Instant.now())) why = State.CERTIFICATE_EXPIRED;
                String detail = e.getMessage() + " (" + who.describe() + ")";
                // Mojang's services or a game that hangs for a moment: the game may well have a certificate a little later.
                if (why == State.NO_CERTIFICATE || why == State.CERTIFICATE_EXPIRED) throw new Later(why, detail);
                throw new Final(why, detail);
            }
            if (!welcome.has("ok")) throw new IOException("unexpected answer to the certificate");
            Map<String, Integer> known = palette(text(welcome, "palette"));
            place.set(null);
            placeMs = PLACE_MS;
            JsonElement shows = welcome.get("orte");
            if (shows != null && shows.isJsonPrimitive() && shows.getAsBoolean()) placing = ++connections;
            report(State.CONNECTED, who.name() + " on " + line.label() + ", " + known.size() + " known blocks");
            // Before anything is compared or sent: what may be looked at, and what may not, has to be known.
            toSay.clear();
            Welcome more = speaking >= 4 ? welcomed(welcome) : null;
            listener.welcome(more);
            if (more != null) {
                extended = ++connections;
                if (shown != positions) toSay.add("{\"positionen\":" + positions + "}");
            }
            lookForRelease(text(welcome, "mod"));
            toTell.clear();
            JsonElement ages = welcome.get("abgleichAlter");
            aging = ages != null && ages.isJsonPrimitive() && ages.getAsBoolean();
            JsonElement keeps = welcome.get("biome");
            if (keeps != null && keeps.isJsonPrimitive() && keeps.getAsBoolean()) biomes = ++connections;
            JsonElement compares = welcome.get("abgleich");
            if (compares != null && compares.isJsonPrimitive() && compares.getAsBoolean()) syncing = ++connections;
            JsonElement source = welcome.get("spielerquelle");
            playerSource = source != null && source.isJsonObject() ? source.getAsJsonObject() : null;
            JsonElement right = welcome.get("verwalten");
            if (right != null && right.isJsonPrimitive() && right.getAsString().matches("besitzer|team")) rights = right.getAsString();
            listener.rights(rights);
            send(socket, events, known);
        } finally {
            syncing = 0;
            biomes = 0;
            placing = 0;
            extended = 0;
            token = null;
            for (CompletableFuture<JsonObject> waiting : asked.values()) waiting.completeExceptionally(new IOException("connection closed"));
            asked.clear();
            toSay.clear();
            rights = null;
            for (CompletableFuture<JsonObject> waiting : pending.values()) waiting.completeExceptionally(new IOException("connection closed"));
            pending.clear();
            toManage.clear();
            socket.abort();
        }
    }

    private void send(WebSocket socket, LinkedBlockingQueue<Event> events, Map<String, Integer> known)
            throws Final, IOException, ExecutionException, TimeoutException, InterruptedException {
        List<Outbox.Item> flying = null;
        Bulk from = null; // where the flying part came from, if not from the outbox
        long heardAt = System.currentTimeMillis();
        long sentAt = 0, pingAt = System.currentTimeMillis() + PING_MS, notBefore = 0, placeAt = 0;
        String placed = null;
        try {
            while (running) {
                long now = System.currentTimeMillis();
                if (flying == null && now >= notBefore && pace.ready(now)) {
                    List<Outbox.Item> ready = outbox.ready(now, Part.MAX_COLUMNS, pace.background(now));
                    Bulk source = bulk;
                    from = null;
                    if (ready.isEmpty() && source != null && extended != 0 && pace.background(now)) {
                        ready = source.next(known);
                        from = source;
                    }
                    if (!ready.isEmpty()) {
                        flying = List.copyOf(ready.subList(0, Part.fits(ready, known)));
                        busy = true;
                        if (from == null) outbox.take(flying, now);
                        pace.used(now, flying.stream().anyMatch(Outbox.Item::background));
                        byte[] part = Part.encode(flying, known, from != null);
                        socket.sendBinary(ByteBuffer.wrap(part), true).get(20, TimeUnit.SECONDS);
                        NetStats.up(part.length);
                        sentAt = System.currentTimeMillis();
                    }
                }
                if (flying != null && now - sentAt > ACK_TIMEOUT_MS) throw new TimeoutException("no answer to a part");
                if (now - heardAt > SILENCE_MS) throw new TimeoutException("the map server has gone silent");
                for (String message; (message = toTell.poll()) != null;) say(socket, message);
                for (String message; (message = toManage.poll()) != null;) say(socket, message);
                for (String message; (message = toSay.poll()) != null;) say(socket, message);
                if (now >= placeAt) {
                    String where = place.getAndSet(null);
                    if (where != null) {
                        say(socket, where);
                        placed = where;
                        placeAt = now + placeMs;
                    }
                }
                if (now >= pingAt) {
                    say(socket, "ping");
                    pingAt = now + PING_MS;
                }
                Event event = events.poll(50, TimeUnit.MILLISECONDS);
                if (event == null) continue;
                if (event.closeCode() != 0) throw closed(event);
                heardAt = System.currentTimeMillis();
                if (event.text().equals("pong")) continue;
                JsonObject answer = json(event);
                if (answer.has("ortTakt")) {
                    // How often the map server wants to hear where you are; more often: tell it once right away.
                    long takt = Math.max(500, Math.min(10_000, answer.get("ortTakt").getAsLong()));
                    if (takt < placeMs && placed != null) {
                        place.compareAndSet(null, placed);
                        placeAt = 0;
                    }
                    placeMs = takt;
                    continue;
                }
                if (answer.has("objektAntwort")) {
                    JsonObject a = answer.getAsJsonObject("objektAntwort");
                    CompletableFuture<JsonObject> waiting = a.has("id") && !a.get("id").isJsonNull() ? asked.remove(a.get("id").getAsInt()) : null;
                    if (waiting != null) waiting.complete(a);
                    continue;
                }
                if (answer.has("objektNeu")) {
                    listener.object(answer.getAsJsonObject("objektNeu"));
                    continue;
                }
                if (answer.has("mitglieder")) {
                    token = token(answer.getAsJsonObject("mitglieder"));
                    continue;
                }
                if (answer.has("personenAntwort")) {
                    JsonObject a = answer.getAsJsonObject("personenAntwort");
                    CompletableFuture<JsonObject> waiting = a.has("id") && !a.get("id").isJsonNull() ? asked.remove(a.get("id").getAsInt()) : null;
                    if (waiting != null) waiting.complete(a);
                    continue;
                }
                if (answer.has("abgleich")) {
                    if (answer.get("abgleich").isJsonObject()) listener.sync(answer.getAsJsonObject("abgleich"));
                    continue;
                }
                if (answer.has("verwaltet")) {
                    if (answer.get("verwaltet").isJsonObject()) {
                        JsonObject v = answer.getAsJsonObject("verwaltet");
                        CompletableFuture<JsonObject> waiting = pending.remove(v.has("id") ? v.get("id").getAsInt() : 0);
                        if (waiting != null) waiting.complete(v);
                    }
                    continue;
                }
                if (flying == null) continue;
                if (answer.has("nr") && from != null) {
                    from.done(flying);
                    if (last != State.CONNECTED) report(State.CONNECTED, line.label());
                } else if (answer.has("nr")) {
                    // Only what the player did counts for the delay: the surroundings are caught up in the background.
                    long noticed = Long.MAX_VALUE;
                    for (Outbox.Item item : flying) if (!item.background()) noticed = Math.min(noticed, item.noticedAt());
                    listener.sent(flying.size(), noticed == Long.MAX_VALUE ? -1 : System.currentTimeMillis() - noticed);
                    if (last != State.CONNECTED) report(State.CONNECTED, line.label());
                } else {
                    String error = text(answer, "fehler");
                    switch (error == null ? "" : error) {
                        case "zu oft" -> {
                            if (from != null) from.back(flying);
                            else outbox.putBack(flying);
                            pace.refused(System.currentTimeMillis());
                            notBefore = System.currentTimeMillis() + 2000;
                        }
                        case "voll" -> {
                            if (from != null) from.back(flying);
                            else outbox.putBack(flying);
                            report(State.MAP_FULL, "voll");
                            notBefore = System.currentTimeMillis() + FULL_PAUSE_MS;
                        }
                        // Sending the same again would be refused again: these columns are dropped.
                        default -> {
                            if (from != null) from.done(flying);
                            else refused++;
                            report(State.REFUSED_DATA, String.valueOf(error));
                        }
                    }
                }
                flying = null;
                busy = false;
            }
            String last = farewell;
            if (last != null && extended != 0) say(socket, last);
        } finally {
            if (flying != null && from != null) from.back(flying);
            else if (flying != null) outbox.putBack(flying);
            busy = false;
        }
    }

    /** The additions of protocol 4 in the welcome, {@code null} if the map server did not answer with them. */
    private Welcome welcomed(JsonObject welcome) {
        try {
            if (!welcome.has("objektformat") || welcome.get("objektformat").getAsInt() != 1) return null;
            token = token(welcome.getAsJsonObject("mitglieder"));
            JsonElement world = welcome.get("welt"), box = welcome.get("postfach");
            return new Welcome(welcome.has("geschuetzteErkundung") && welcome.get("geschuetzteErkundung").getAsBoolean(),
                    welcome.has("sperrzonen") ? welcome.getAsJsonArray("sperrzonen") : new JsonArray(),
                    world == null || world.isJsonNull() ? null : world.getAsInt(), text(welcome, "rolle"),
                    welcome.has("helfer") && welcome.get("helfer").getAsBoolean(),
                    box != null && box.isJsonObject() ? box.getAsJsonObject().get("ungelesen").getAsInt() : 0,
                    welcome.has("hoehlen"));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Token token(JsonObject object) {
        return new Token(object.get("token").getAsString(), Instant.parse(object.get("bis").getAsString()).toEpochMilli());
    }

    private static void say(WebSocket socket, String text) throws ExecutionException, TimeoutException, InterruptedException {
        socket.sendText(text, true).get(20, TimeUnit.SECONDS);
        NetStats.up(text.length());
    }

    private Event answer(LinkedBlockingQueue<Event> events) throws Final, IOException, InterruptedException, TimeoutException {
        Event event = events.poll(25, TimeUnit.SECONDS);
        if (event == null) throw new TimeoutException("no answer from the map server");
        if (event.closeCode() != 0) throw closed(event);
        return event;
    }

    /** The end of a connection as the map server explains it. Returns what can be tried again, throws what cannot. */
    private static IOException closed(Event event) throws Final {
        String reason = event.text();
        String detail = event.closeCode() + " " + reason;
        switch (event.closeCode()) {
            case 4001 -> throw new Final(State.WRONG_KEY, detail);
            case 4002 -> throw new Final(refusal(reason), detail);
            // Often only connections that broke off and that the server has not noticed yet.
            case 4003 -> {
                return new Later(State.TOO_MANY, detail);
            }
            case 4006 -> throw new Final(State.WRONG_WORLD, detail);
            case 1012 -> throw new Final(State.AREAS_CHANGED, detail);
            case 4000 -> throw new Final(State.PROTOCOL, detail);
            case 4005 -> throw new Final(reason.endsWith("server") ? State.SERVER_TOO_OLD : State.MOD_TOO_OLD, detail);
            default -> {
                return new IOException("connection closed: " + detail);
            }
        }
    }

    static State refusal(String reason) {
        if (reason.endsWith("abgelaufen")) return State.CERTIFICATE_EXPIRED;
        if (reason.endsWith("mojang")) return State.CERTIFICATE_NOT_MOJANG;
        if (reason.endsWith("unterschrift")) return State.CERTIFICATE_SIGNATURE;
        if (reason.endsWith("gesperrt")) return State.BANNED;
        return State.CERTIFICATE_REFUSED;
    }

    private static JsonObject json(Event event) throws IOException {
        try {
            return JsonParser.parseString(event.text()).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("unexpected message from the map server", e);
        }
    }

    private static String text(JsonObject object, String field) {
        JsonElement value = object.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    /** Asks in the background which version of the mod is the newest. Nothing depends on the answer arriving. */
    private void lookForRelease(String address) {
        if (address == null || !address.startsWith("https://")) return;
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(15)).build();
        } catch (IllegalArgumentException e) {
            return;
        }
        http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream()).thenAccept(response -> {
            try (InputStream in = response.body()) {
                if (response.statusCode() != 200) return;
                byte[] body = in.readNBytes(16 << 10);
                NetStats.down(body.length);
                Release newest = Release.parse(new String(body, StandardCharsets.UTF_8));
                if (newest != null && running) listener.release(newest);
            } catch (IOException e) {
                // no hint this time
            }
        });
    }

    /**
     * The blocks the map already has a picture of, as block name to number, from the address the map server names:
     * {@code {"ab": first number, "bloecke": [[name, flags], ...]}}. Without it (or if it cannot be read) every block is
     * introduced by name and colour and shows as a flat area on the map until the map knows it. Pictures never travel.
     * The list is kept while the game runs: a new connection only asks whether it has changed, and does without an answer.
     */
    private Map<String, Integer> palette(String address) throws InterruptedException {
        KnownBlocks kept = knownBlocks;
        if (kept != null && !kept.address().equals(address)) kept = null;
        Map<String, Integer> known = new HashMap<>();
        // HTTPS only; plain HTTP just on this PC, for trying a map server out.
        if (address == null || !(address.startsWith("https://") || address.startsWith("http://127.0.0.1:") || address.startsWith("http://localhost:"))) return known;
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(15));
            if (kept != null && !kept.tag().isEmpty()) request.header("If-None-Match", kept.tag());
            HttpResponse<byte[]> response = Web.get(http, request.build(), 8 << 20, 30);
            if (response.statusCode() != 200) return kept == null ? known : kept.numbers();
            NetStats.down(response.body().length);
            var file = JsonParser.parseString(new String(response.body(), StandardCharsets.UTF_8)).getAsJsonObject();
            int from = file.get("ab").getAsInt();
            var list = file.getAsJsonArray("bloecke");
            if (from < 1 || from + list.size() > Part.OWN_FROM) return known;
            for (int i = 0; i < list.size(); i++) known.putIfAbsent(list.get(i).getAsJsonArray().get(0).getAsString(), from + i);
            knownBlocks = new KnownBlocks(address, response.headers().firstValue("ETag").orElse(""), Map.copyOf(known));
        } catch (IOException | RuntimeException e) {
            if (kept != null) return kept.numbers();
            known.clear();
        }
        return known;
    }

    /** Collects what arrives, whole messages only. */
    private static final class Inbox implements WebSocket.Listener {
        private final LinkedBlockingQueue<Event> events;
        private final StringBuilder text = new StringBuilder();
        private final ByteArrayOutputStream ignored = new ByteArrayOutputStream(0);

        Inbox(LinkedBlockingQueue<Event> events) {
            this.events = events;
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            NetStats.down(data.length());
            if (text.length() < 1 << 20) text.append(data);
            if (last) {
                events.add(new Event(0, text.toString()));
                text.setLength(0);
            }
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
            NetStats.down(data.remaining());
            ignored.reset();
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
            events.add(new Event(statusCode, reason));
            return null;
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            events.add(new Event(1006, String.valueOf(error)));
        }
    }
}
