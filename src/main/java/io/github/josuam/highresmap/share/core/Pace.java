package io.github.josuam.highresmap.share.core;

/**
 * Keeps the parts below what the map server takes from one player (ten at once, then one a second), so that it does not have to
 * refuse any. What the player does right now goes first: the surroundings are only sent while a few parts are still in reserve,
 * and when the reserve is used up, changes are collected a moment longer instead of going one by one. Sender thread only.
 */
final class Pace {
    /** A little below the server's ten and one a second: its clock and ours are not the same. */
    static final int BURST = 8;
    static final long REFILL_MS = 1100;
    /** Parts kept back for what the player does. */
    static final int RESERVE = 3;
    /** Between two parts: while there is plenty, and while the reserve is being used. */
    static final long GAP_MS = 200, SLOW_GAP_MS = 1300;
    /** Between two parts that carry surroundings. */
    static final long BACKGROUND_GAP_MS = 1500;

    private double tokens = BURST;
    private long at, sentAt, backgroundAt;

    private void refill(long now) {
        if (at != 0) tokens = Math.min(BURST, tokens + (now - at) / (double) REFILL_MS);
        at = now;
    }

    /** Whether a part may go now. */
    boolean ready(long now) {
        refill(now);
        return tokens >= 1 && now - sentAt >= (tokens >= 1 + RESERVE ? GAP_MS : SLOW_GAP_MS);
    }

    /** Whether the part may carry columns of the background lane. */
    boolean background(long now) {
        refill(now);
        return tokens >= 1 + RESERVE && now - backgroundAt >= BACKGROUND_GAP_MS;
    }

    void used(long now, boolean withBackground) {
        refill(now);
        tokens -= 1;
        sentAt = now;
        if (withBackground) backgroundAt = now;
    }

    /** The map server said "too often" after all: start from nothing. */
    void refused(long now) {
        refill(now);
        tokens = 0;
    }
}
