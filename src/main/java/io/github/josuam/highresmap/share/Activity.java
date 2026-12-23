package io.github.josuam.highresmap.share;

import net.minecraft.client.Minecraft;

/**
 * Whether the player is active, decided only inside this game. Input methods only say that something happened, never which key,
 * button or movement it was. Nothing is simulated or changed: the mod only watches.
 */
public final class Activity {
    private static final long AFK_AFTER_NS = 180_000_000_000L;
    private static volatile long lastInput = System.nanoTime();
    private static boolean rotationKnown;
    private static float yaw, pitch;

    private Activity() {}

    /** A key or button was pressed, or the wheel was used. Called by input mixins; no details are kept. */
    public static void input() {
        lastInput = System.nanoTime();
    }

    /** Once per tick: turning the head counts as activity. The first rotation of a world is only remembered, not counted. */
    public static void tick(Minecraft mc) {
        if (mc.player == null) {
            rotationKnown = false;
            return;
        }
        float y = mc.player.getYRot(), x = mc.player.getXRot();
        if (!rotationKnown) {
            rotationKnown = true;
            yaw = y;
            pitch = x;
            return;
        }
        if (Math.abs(y - yaw) > 0.001f || Math.abs(x - pitch) > 0.001f) input();
        yaw = y;
        pitch = x;
    }

    /** Seconds since the last input or head movement. */
    public static long idleSeconds() {
        return (System.nanoTime() - lastInput) / 1_000_000_000L;
    }

    /** {@link System#nanoTime} of the last input. */
    public static long lastInput() {
        return lastInput;
    }

    /** Three minutes without a new input or head movement. */
    public static boolean afk() {
        return System.nanoTime() - lastInput >= AFK_AFTER_NS;
    }
}
