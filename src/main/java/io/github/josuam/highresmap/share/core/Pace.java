package io.github.josuam.highresmap.share.core;

/**
 * Keeps the parts below what the map server takes from one player, so that it does not have to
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
    /** Between two parts that carry surroundings; less at a higher tempo ({@link #backgroundPace}). */
    static final long BACKGROUND_GAP_MS = 1500;

    private double tokens = BURST;
    private long at, sentAt, backgroundAt;
    /** The tempo of the surroundings: how rarely a part may carry them, how many tokens must be free, how fast they refill. */
    private volatile long backgroundGap = BACKGROUND_GAP_MS;
    private volatile int backgroundNeed = 1 + RESERVE;
    private volatile long refillMs = REFILL_MS;

    /** A higher tempo lets the surroundings go more often, with fewer tokens kept back and a faster refill. */
    void backgroundPace(long gapMs, int need, long refill) {
        backgroundGap = gapMs;
        backgroundNeed = need;
        refillMs = refill;
    }

    private void refill(long now) {
        if (at != 0) tokens = Math.min(BURST, tokens + (now - at) / (double) refillMs);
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
        return tokens >= backgroundNeed && now - backgroundAt >= backgroundGap;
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
