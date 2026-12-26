package io.github.josuam.milosmap.minimap;

import io.github.josuam.milosmap.ServerRules;

/** Prüft die Form der Minimap ohne Spiel. */
public final class MinimapSelfTest {
    private MinimapSelfTest() {}

    public static void run() {
        check(Shape.inside(1, 1, 0, 0, 100, 0, 0), "a square has its corners");
        check(!Shape.inside(1, 1, 0, 0, 100, 50, 0), "a circle has no corners");
        check(Shape.inside(50, 1, 0, 0, 100, 50, 0), "the top of the circle");
        check(!Shape.inside(50, 1, 0, 0, 100, 50, 3), "but not behind the border");
        double[] edge = Shape.edge(1000, 50, 0, 0, 100, 50, 0);
        check(Math.abs(edge[0] - 100) < 0.01 && Math.abs(edge[1] - 50) < 0.01, "the edge to the right");
        float[] circle = Shape.outline(0, 0, 100, 50, 0, 8);
        check(circle.length == 72 && Shape.outline(0, 0, 100, 50, 3, 8).length == 72, "as many points at every inset");
        check(Shape.clip(circle, 200, 0, 300, 100).length == 0, "nothing outside");
        float[] quarter = Shape.clip(circle, 50, 50, 500, 500);
        check(Math.abs(Math.abs(area(quarter)) - Math.PI * 2500 / 4) < 25, "a quarter of the circle: " + area(quarter));
        float[] square = Shape.clip(Shape.outline(0, 0, 100, 0, 0, 1), 10, 20, 30, 40);
        check(Math.abs(Math.abs(area(square)) - 400) < 0.01, "a rectangle inside stays itself");
        System.out.println("  ok     minimap shape");
        rules();
    }

    /** Die Codes, mit denen ein Server Teile der Mod sperrt. */
    private static void rules() {
        ServerRules.State state = new ServerRules.State();
        check(!ServerRules.apply(state, "Willkommen \u00a7aauf dem Server"), "ordinary colors change nothing");
        check(ServerRules.apply(state, ServerRules.code("fairxaero")) && state.blocked.equals(java.util.Set.of(ServerRules.Block.RADAR,
                ServerRules.Block.CAVE, ServerRules.Block.SLIME)), "Xaero's fair play");
        check(ServerRules.code("nominimap").equals("\u00a7n\u00a7o\u00a7m\u00a7i\u00a7n\u00a7i\u00a7m\u00a7a\u00a7p"), "the code of a word");
        check(ServerRules.apply(state, "x" + ServerRules.code("miloreset") + ServerRules.code("milonowaypoints"))
                && state.blocked.equals(java.util.Set.of(ServerRules.Block.WAYPOINTS)), "reset, then block");
        check(ServerRules.apply(state, ServerRules.code("milonetherfair")) && state.netherFair, "nether is fair");
        System.out.println("  ok     server rules");
    }

    private static double area(float[] p) {
        double sum = 0;
        for (int i = 0; i < p.length / 2; i++) {
            int j = (i + 1) % (p.length / 2);
            sum += p[2 * i] * p[2 * j + 1] - p[2 * j] * p[2 * i + 1];
        }
        return sum / 2;
    }

    private static void check(boolean right, String what) {
        if (!right) throw new IllegalStateException("Minimap: " + what);
    }
}
