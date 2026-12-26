package io.github.josuam.milosmap.minimap;

import java.util.Arrays;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.josuam.milosmap.mixin.GuiGraphicsAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;
import org.joml.Vector2f;

/**
 * Flächen mit freien Ecken in Oberflächen-Koordinaten: die Kartenbilder auf die runde Form geschnitten, der Rahmen und
 * der Pfeil. Das Spiel selbst kann in der Oberfläche nur Rechtecke.
 */
final class Geometry {
    private static final Matrix3x2f IDENTITY = new Matrix3x2f();

    private Geometry() {}

    /** Drehung der Inhalte um die Mitte der Minimap; die Ecken gelten ungedreht, die Form dagegen auf dem Schirm. */
    private static Matrix3x2f turn = IDENTITY;

    static void turn(float angle, float x, float y) {
        turn = angle == 0 ? IDENTITY : new Matrix3x2f().translate(x, y).rotate(angle).translate(-x, -y);
    }

    static void straight() {
        turn = IDENTITY;
    }

    /** Die Form in den ungedrehten Raum der Inhalte zurückgedreht. */
    private static float[] back(float[] shape) {
        if (turn == IDENTITY) return shape;
        Matrix3x2f inverse = turn.invert(new Matrix3x2f());
        float[] result = new float[shape.length];
        Vector2f point = new Vector2f();
        for (int i = 0; i < shape.length; i += 2) {
            inverse.transformPosition(shape[i], shape[i + 1], point);
            result[i] = point.x;
            result[i + 1] = point.y;
        }
        return result;
    }

    /** Vierecke zu je acht Zahlen mit je vier Farben, ohne Bild. */
    private record Colored(float[] quads, int[] colors, Matrix3x2f pose, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override
        public void buildVertices(VertexConsumer consumer) {
            for (int q = 0; q < quads.length / 8; q++) {
                boolean reverse = area(quads, q * 8) > 0;
                for (int i = 0; i < 4; i++) {
                    int v = reverse ? 3 - i : i;
                    consumer.addVertexWith2DPose(pose, quads[q * 8 + 2 * v], quads[q * 8 + 2 * v + 1]).setColor(colors[q * 4 + v]);
                }
            }
        }

        @Override public GuiPipeline pipeline() { return GuiPipeline.DEFAULT; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        @Override public ScreenRectangle scissorArea() { return null; }
    }

    /** Ein Ausschnitt eines Bildes: konvexe Fläche, Bildkoordinaten aus der Lage im Rechteck {x, y, w, h}. */
    private record Textured(float[] points, float x, float y, float w, float h, TextureSetup textureSetup, Matrix3x2f pose, ScreenRectangle bounds)
            implements GuiElementRenderState {
        @Override
        public void buildVertices(VertexConsumer consumer) {
            int n = points.length / 2;
            // Als Fächer in Vierecken; im Zweifel ist die vierte Ecke die dritte noch einmal (ein Dreieck).
            for (int i = 1; i + 1 < n; i += 2) {
                vertex(consumer, 0);
                vertex(consumer, i);
                vertex(consumer, i + 1);
                vertex(consumer, Math.min(i + 2, n - 1));
            }
        }

        private void vertex(VertexConsumer consumer, int i) {
            float px = points[2 * i], py = points[2 * i + 1];
            consumer.addVertexWith2DPose(pose, px, py).setUv((px - x) / w, (py - y) / h).setColor(-1);
        }

        @Override public GuiPipeline pipeline() { return GuiPipeline.TEXTURED; }
        @Override public ScreenRectangle scissorArea() { return null; }
    }

    private static float area(float[] q, int at) {
        float sum = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            sum += q[at + 2 * i] * q[at + 2 * j + 1] - q[at + 2 * j] * q[at + 2 * i + 1];
        }
        return sum;
    }

    private static void add(GuiGraphicsExtractor g, GuiElementRenderState element) {
        ((GuiGraphicsAccessor) g).milosmap$renderState().addGuiElement(element);
    }

    static ScreenRectangle bounds(float x, float y, float w, float h) {
        int left = (int) Math.floor(x), top = (int) Math.floor(y);
        return new ScreenRectangle(left, top, (int) Math.ceil(x + w) - left, (int) Math.ceil(y + h) - top);
    }

    /** Die Fläche des Bildes {@code id} im Rechteck, soweit sie in der Form {@code shape} liegt. */
    static void image(GuiGraphicsExtractor g, Identifier id, float x, float y, float w, float h, float[] shape, ScreenRectangle bounds) {
        float[] cut = Shape.clip(back(shape), x, y, x + w, y + h);
        if (cut.length < 6) return;
        var texture = Minecraft.getInstance().getTextureManager().getTexture(id);
        add(g, new Textured(cut, x, y, w, h, TextureSetup.singleTexture(texture.textureView(), texture.sampler()), turn, bounds));
    }

    /** Die ganze Form in einer Farbe. */
    static void fill(GuiGraphicsExtractor g, float[] shape, int color, ScreenRectangle bounds) {
        int n = shape.length / 2;
        float[] quads = new float[(n - 1) / 2 * 8 + 8];
        int count = 0;
        for (int i = 1; i + 1 < n; i += 2) {
            for (int v : new int[] {0, i, i + 1, Math.min(i + 2, n - 1)}) {
                quads[count++] = shape[2 * v];
                quads[count++] = shape[2 * v + 1];
            }
        }
        float[] used = Arrays.copyOf(quads, count);
        int[] colors = new int[count / 2];
        Arrays.fill(colors, color);
        add(g, new Colored(used, colors, IDENTITY, bounds));
    }

    /** Ein Ring zwischen zwei Rändern mit gleich vielen Punkten; außen und innen je eine Farbe (Verlauf möglich). */
    static void ring(GuiGraphicsExtractor g, float[] outer, float[] inner, int outerColor, int innerColor, ScreenRectangle bounds) {
        int n = outer.length / 2;
        float[] quads = new float[n * 8];
        int[] colors = new int[n * 4];
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float[] q = {outer[2 * i], outer[2 * i + 1], outer[2 * j], outer[2 * j + 1], inner[2 * j], inner[2 * j + 1], inner[2 * i], inner[2 * i + 1]};
            System.arraycopy(q, 0, quads, i * 8, 8);
            colors[i * 4] = colors[i * 4 + 1] = outerColor;
            colors[i * 4 + 2] = colors[i * 4 + 3] = innerColor;
        }
        add(g, new Colored(quads, colors, IDENTITY, bounds));
    }

    /** Ein Dreieck. */
    static void triangle(GuiGraphicsExtractor g, float ax, float ay, float bx, float by, float cx, float cy, int color, ScreenRectangle bounds) {
        add(g, new Colored(new float[] {ax, ay, bx, by, cx, cy, cx, cy}, new int[] {color, color, color, color}, IDENTITY, bounds));
    }

    /** Ein Rechteck der Inhalte (dreht mit), soweit es in der Form liegt. */
    static void rect(GuiGraphicsExtractor g, float left, float top, float right, float bottom, int color, float[] shape, ScreenRectangle bounds) {
        float[] cut = Shape.clip(back(shape), left, top, right, bottom);
        int n = cut.length / 2;
        if (n < 3) return;
        float[] quads = new float[(n - 1) / 2 * 8 + 8];
        int count = 0;
        for (int i = 1; i + 1 < n; i += 2) {
            for (int v : new int[] {0, i, i + 1, Math.min(i + 2, n - 1)}) {
                quads[count++] = cut[2 * v];
                quads[count++] = cut[2 * v + 1];
            }
        }
        int[] colors = new int[count / 2];
        Arrays.fill(colors, color);
        add(g, new Colored(Arrays.copyOf(quads, count), colors, turn, bounds));
    }
}
