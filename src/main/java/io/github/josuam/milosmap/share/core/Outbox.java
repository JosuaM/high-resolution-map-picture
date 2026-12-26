package io.github.josuam.milosmap.share.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The columns that wait to be sent, in two lanes. The live lane holds what the player changes right now and always goes first.
 * The background lane holds what only has to be brought up to date (the surroundings compared with the map, what was left over
 * from the last game): it is held back to {@link #BACKGROUND_PER_SECOND} columns a second and never delays the live lane.
 * Per column only its newest state is kept, a limited number of columns in all, and the same column goes out at most once every
 * {@link #COLUMN_PAUSE_MS} (a redstone clock must not fill the map server). A column older than {@link Backlog#MAX_AGE_MS} is
 * not sent any more: somebody else may have changed the place since.
 */
public final class Outbox {
    /** @param background true for the background lane */
    public record Item(String dimension, int x, int z, Column column, long noticedAt, boolean background) {
        public Item(String dimension, int x, int z, Column column, long noticedAt) {
            this(dimension, x, z, column, noticedAt, false);
        }
    }

    public static final int LIMIT = 50_000;
    private static final long EXPIRE_EVERY_MS = 10_000;
    static final long COLUMN_PAUSE_MS = 2000;
    /** The background lane: columns per second on average, the most that may go at once, and the least worth a part of its own. */
    public static final int BACKGROUND_PER_SECOND = 600, BACKGROUND_BURST = 4000, BACKGROUND_MIN_PART = 1000, BACKGROUND_PART = 2000;

    private record Key(String dimension, int x, int z) {}

    private final Map<Key, Item> live = new LinkedHashMap<>();
    private final Map<Key, Item> background = new LinkedHashMap<>();
    private final Map<Key, Long> sentAt = new LinkedHashMap<>();
    private double tokens = BACKGROUND_BURST;
    private long tokensAt;
    private int perSecond = BACKGROUND_PER_SECOND;
    private long expiredAt;
    private int lost;

    /** Only the game test lets the background lane run faster, to count the columns of the surroundings quickly. */
    public synchronized void backgroundPerSecond(int columns) {
        perSecond = columns;
    }

    /** How many columns of the surroundings go out per second. */
    public synchronized int backgroundPerSecond() {
        return perSecond;
    }

    public synchronized void offer(Item item) {
        Key key = new Key(item.dimension(), item.x(), item.z());
        if (item.background()) {
            if (live.containsKey(key)) return;
            if (live.size() + background.size() >= LIMIT && !background.containsKey(key)) {
                lost++;
                return;
            }
            background.put(key, item);
            return;
        }
        background.remove(key);
        if (live.size() + background.size() >= LIMIT && !live.containsKey(key)) {
            // What the player does right now is worth more than what is only being caught up.
            Iterator<Key> oldest = background.keySet().iterator();
            lost++;
            if (!oldest.hasNext()) return;
            oldest.next();
            oldest.remove();
        }
        live.put(key, item);
    }

    /** The columns that may go out now: the live lane first, then the background lane as far as its pace allows. They stay in the outbox until {@link #take} removes them. */
    public synchronized List<Item> ready(long now, int most) {
        return ready(now, most, true);
    }

    /** @param withBackground false to leave the background lane where it is for now */
    public synchronized List<Item> ready(long now, int most, boolean withBackground) {
        if (now - expiredAt >= EXPIRE_EVERY_MS) {
            expiredAt = now;
            expire(live, now);
            expire(background, now);
        }
        for (Iterator<Long> it = sentAt.values().iterator(); it.hasNext();) {
            if (now - it.next() >= COLUMN_PAUSE_MS) it.remove();
        }
        if (tokensAt != 0) tokens = Math.min(BACKGROUND_BURST, tokens + (now - tokensAt) * perSecond / 1000.0);
        tokensAt = now;
        List<Item> result = new ArrayList<>();
        for (var entry : live.entrySet()) {
            if (result.size() == most) break;
            if (!sentAt.containsKey(entry.getKey())) result.add(entry.getValue());
        }
        int room = withBackground ? Math.min(most - result.size(), Math.min(BACKGROUND_PART, (int) tokens)) : 0;
        if (room > 0 && tokens >= Math.min(BACKGROUND_MIN_PART, background.size())) {
            int taken = 0;
            for (var entry : background.entrySet()) {
                if (taken == room) break;
                if (!sentAt.containsKey(entry.getKey())) {
                    result.add(entry.getValue());
                    taken++;
                }
            }
        }
        return result;
    }

    private void expire(Map<Key, Item> lane, long now) {
        for (Iterator<Item> it = lane.values().iterator(); it.hasNext();) {
            if (now - it.next().noticedAt() > Backlog.MAX_AGE_MS) {
                it.remove();
                lost++;
            }
        }
    }

    /** Nothing of the cave map may go out any more. */
    public synchronized void removeCaves() {
        live.keySet().removeIf(key -> Caves.isCave(key.dimension()));
        background.keySet().removeIf(key -> Caves.isCave(key.dimension()));
    }

    /** How many columns have been given up (no room left, or too old) without ever being sent. It only grows. */
    public synchronized int lost() {
        return lost;
    }

    public synchronized void take(List<Item> items, long now) {
        for (Item item : items) {
            Key key = new Key(item.dimension(), item.x(), item.z());
            if (item.background()) {
                if (background.remove(key, item)) tokens -= 1;
            } else {
                live.remove(key, item);
            }
            sentAt.put(key, now);
        }
    }

    /** Back into the outbox after a failed send, unless the column has changed again since. */
    public synchronized void putBack(List<Item> items) {
        for (Item item : items) {
            Key key = new Key(item.dimension(), item.x(), item.z());
            sentAt.remove(key);
            if (live.size() + background.size() >= LIMIT) {
                lost++;
                continue;
            }
            if (item.background()) {
                if (!live.containsKey(key)) background.putIfAbsent(key, item);
            } else {
                background.remove(key);
                live.putIfAbsent(key, item);
            }
        }
    }

    public synchronized int size() {
        return live.size() + background.size();
    }

    public synchronized int backgroundSize() {
        return background.size();
    }

    /** The chunks (as {@link Reconciler#key}) that still have a column waiting in the given dimension. */
    public synchronized Set<Long> chunksWaiting(String dimension) {
        Set<Long> chunks = new HashSet<>();
        for (Map<Key, Item> lane : List.of(live, background)) {
            for (Key key : lane.keySet()) {
                if (key.dimension().equals(dimension)) chunks.add(Reconciler.key(key.x() >> 4, key.z() >> 4));
            }
        }
        return chunks;
    }

    /** Everything that waits, to put it aside for the next game start. */
    public synchronized List<Item> snapshot() {
        List<Item> all = new ArrayList<>(live.size() + background.size());
        all.addAll(live.values());
        all.addAll(background.values());
        return all;
    }

    public synchronized void clear() {
        live.clear();
        background.clear();
        sentAt.clear();
        tokens = BACKGROUND_BURST;
        tokensAt = 0;
        expiredAt = 0;
    }
}
