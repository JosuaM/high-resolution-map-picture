package io.github.josuam.highresmap.share.core;

/**
 * What the mod itself sends and receives (the data, without the overhead of the connection), per second over the last few minutes,
 * for {@code /map network}. Fed from the network threads, read by the game.
 */
public final class NetStats {
    /** How many seconds are kept. */
    public static final int SECONDS = 300;

    private static final long[] up = new long[SECONDS], down = new long[SECONDS], second = new long[SECONDS];
    private static long upTotal, downTotal;

    private NetStats() {}

    public static void up(long bytes) {
        add(bytes, 0, System.currentTimeMillis() / 1000);
    }

    public static void down(long bytes) {
        add(0, bytes, System.currentTimeMillis() / 1000);
    }

    static synchronized void add(long sent, long received, long now) {
        int i = (int) (now % SECONDS);
        if (second[i] != now) {
            second[i] = now;
            up[i] = 0;
            down[i] = 0;
        }
        up[i] += sent;
        down[i] += received;
        upTotal += sent;
        downTotal += received;
    }

    /** Bytes {@code {sent, received}} of the second {@code now - ago}. */
    public static synchronized long[] at(long now, int ago) {
        long then = now - ago;
        int i = (int) (then % SECONDS);
        return second[i] == then ? new long[] {up[i], down[i]} : new long[2];
    }

    /** Bytes {@code {sent, received}} since the game was started. */
    public static synchronized long[] total() {
        return new long[] {upTotal, downTotal};
    }

    /** "512 B", "1.2 KB", "3.4 MB". */
    public static String text(double bytes) {
        if (bytes < 1000) return Math.round(bytes) + " B";
        if (bytes < 1_000_000) return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1000);
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1_000_000);
    }
}
