package io.github.josuam.highresmap;

import io.github.josuam.highresmap.biome.Biomes;
import io.github.josuam.highresmap.core.Region;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import io.github.josuam.highresmap.share.core.Line;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Biome auf der Karte: Grenzen zwischen ihnen und ihre Namen, getrennt schaltbar. */
public final class BiomeLayer {
    private static final int PX = Biomes.SIDE * 2;
    private static final int MOST_REGIONS = 400;
    private static final int LINE = 0xD0101418, INNER = 0x80FFFFFF;

    private static final class Picture {
        GpuImage image;
        Identifier id;
        long revision = -1;
    }

    /** Eine Stelle für einen Namen: Mitte einer zusammenhängenden Fläche einer Gegend, {@code size} in Zellen. */
    private record Label(String biome, int x, int z, int size) {}

    private record Labels(long revision, List<Label> labels) {}

    private static final Map<String, Picture> PICTURES = new HashMap<>();
    private static final Map<String, Labels> LABELS = new HashMap<>();
    private static int made;

    private BiomeLayer() {}

    public static boolean borders() { return "on".equals(Settings.option("biome_borders", "")); }

    public static boolean names() { return "on".equals(Settings.option("biome_names", "")); }

    public static String name(String biome) {
        int colon = biome.indexOf(':');
        String key = "biome." + biome.substring(0, colon) + "." + biome.substring(colon + 1).replace('/', '.');
        Component text = Component.translatable(key);
        String words = text.getString();
        return words.equals(key) ? biome.substring(colon + 1).replace('_', ' ') : words;
    }

    /** Die Dimension einer Ebene, wie die Biome sie nennen; {@code null}: hier gibt es keine. */
    public static String dimensionOf(String layer) {
        if (layer.startsWith("minecraft_overworld")) return "overworld";
        if (layer.startsWith("minecraft_the_nether")) return "nether";
        if (layer.startsWith("minecraft_the_end")) return "end";
        return null;
    }

    private static List<int[]> regions(double left, double right, double top, double bottom) {
        int fromX = Math.floorDiv((int) Math.floor(left), Region.SIZE), toX = Math.floorDiv((int) Math.floor(right), Region.SIZE);
        int fromZ = Math.floorDiv((int) Math.floor(top), Region.SIZE), toZ = Math.floorDiv((int) Math.floor(bottom), Region.SIZE);
        List<int[]> result = new ArrayList<>();
        if ((long) (toX - fromX + 1) * (toZ - fromZ + 1) > MOST_REGIONS) return result;
        for (int rz = fromZ; rz <= toZ; rz++) for (int rx = fromX; rx <= toX; rx++) result.add(new int[] {rx, rz});
        return result;
    }

    /** Holt nebenbei vom Kartenserver, was andere gesehen haben. */
    static void fetch(String layer, double left, double right, double top, double bottom) {
        String dim = dimensionOf(layer);
        Line line = ShareClient.mapHere();
        if (dim == null || line == null || !borders() && !names()) return;
        String[] web = SharedMap.webSources();
        String serverDim = web == null || web[2].isEmpty() ? dim : web[2] + "_" + dim;
        Members.Access access = Members.access();
        Biomes.fetch(line.worlds().resolve("biome"), access != null && access.map().equals(line.map()) ? access.token() : null,
                serverDim, dim, regions(left, right, top, bottom));
    }

    /** Ab dieser Vergrößerung werden die Grenzen als feine Linien gezeichnet statt als Bild. */
    private static final double FINE = 1.5;

    /** Die Grenzen nah herangezoomt, in Bildschirmkoordinaten: immer gleich fein, nur für das Sichtbare. */
    static void drawFineBorders(GuiGraphicsExtractor g, String layer, double left, double right, double top, double bottom, double zoom) {
        String dim = dimensionOf(layer);
        if (dim == null || !borders() || zoom < FINE) return;
        for (int[] r : regions(left, right, top, bottom)) {
            Biomes.Grid grid = Biomes.grid(dim, r[0], r[1]);
            if (grid == null) continue;
            int baseX = r[0] * Region.SIZE, baseZ = r[1] * Region.SIZE;
            int fromX = Math.max(0, (int) Math.floor((left - baseX) / 4)), toX = Math.min(Biomes.SIDE - 1, (int) Math.floor((right - baseX) / 4));
            int fromZ = Math.max(0, (int) Math.floor((top - baseZ) / 4)), toZ = Math.min(Biomes.SIDE - 1, (int) Math.floor((bottom - baseZ) / 4));
            for (int z = fromZ; z <= toZ; z++) {
                for (int x = fromX; x <= toX; x++) {
                    String here = grid.at(x, z);
                    if (here == null) continue;
                    String west = x > 0 ? grid.at(x - 1, z) : null, north = z > 0 ? grid.at(x, z - 1) : null;
                    int x0 = (int) ((baseX + x * 4 - left) * zoom), z0 = (int) ((baseZ + z * 4 - top) * zoom);
                    int x1 = (int) ((baseX + x * 4 + 4 - left) * zoom), z1 = (int) ((baseZ + z * 4 + 4 - top) * zoom);
                    if (west != null && !west.equals(here)) {
                        g.fill(x0 - 1, z0, x0, z1, LINE);
                        g.fill(x0, z0, x0 + 1, z1, INNER);
                    }
                    if (north != null && !north.equals(here)) {
                        g.fill(x0, z0 - 1, x1, z0, LINE);
                        g.fill(x0, z0, x1, z0 + 1, INNER);
                    }
                }
            }
        }
    }

    /** Die Grenzen weiter draußen, in Weltkoordinaten (zwischen {@code beginWorld} und dem Zurücksetzen). */
    static void drawBorders(GuiGraphicsExtractor g, String layer, double left, double right, double top, double bottom, int anchorX, int anchorZ, double zoom) {
        String dim = dimensionOf(layer);
        if (dim == null || !borders() || zoom >= FINE) return;
        // Vor dem Zeichnen: Was in diesem Bild schon gezeichnet ist, darf nicht mehr verschwinden.
        if (PICTURES.size() > MOST_REGIONS * 2) close();
        int built = 0;
        for (int[] r : regions(left, right, top, bottom)) {
            Biomes.Grid grid = Biomes.grid(dim, r[0], r[1]);
            if (grid == null) continue;
            String key = dim + "/" + r[0] + "_" + r[1];
            Picture picture = PICTURES.computeIfAbsent(key, k -> new Picture());
            if (picture.revision != grid.revision() && built < 4) {
                built++;
                int[] argb = outline(grid);
                if (picture.image == null) {
                    picture.id = Identifier.fromNamespaceAndPath(HighResMapClient.MOD_ID, "biome/" + made++);
                    picture.image = GpuImage.smooth(picture.id, HighResMapClient.MOD_ID + " biomes", PX, PX, argb);
                } else {
                    picture.image.update(argb);
                }
                picture.revision = grid.revision();
            }
            if (picture.image != null) Compat.blit(g, picture.id, r[0] * Region.SIZE - anchorX, r[1] * Region.SIZE - anchorZ, Region.SIZE, Region.SIZE, PX, PX);
        }
    }

    /** Eine dunkle Linie mit hellem Rand dort, wo die Zelle links oder darüber ein anderes Biom hat. */
    private static int[] outline(Biomes.Grid grid) {
        int[] argb = new int[PX * PX];
        for (int z = 0; z < Biomes.SIDE; z++) {
            for (int x = 0; x < Biomes.SIDE; x++) {
                String here = grid.at(x, z);
                if (here == null) continue;
                String left = x > 0 ? grid.at(x - 1, z) : null, up = z > 0 ? grid.at(x, z - 1) : null;
                boolean vertical = left != null && !left.equals(here), horizontal = up != null && !up.equals(here);
                if (vertical) for (int i = 0; i < 2; i++) { argb[(z * 2 + i) * PX + x * 2] = LINE; argb[(z * 2 + i) * PX + x * 2 + 1] = INNER; }
                if (horizontal) for (int i = 0; i < 2; i++) { argb[z * 2 * PX + x * 2 + i] = LINE; argb[(z * 2 + 1) * PX + x * 2 + i] = INNER; }
            }
        }
        return argb;
    }

    /** Die Namen, in Bildschirmkoordinaten; die großen Flächen zuerst, nichts überdeckt sich. */
    static void drawNames(GuiGraphicsExtractor g, Font font, String layer, double left, double right, double top, double bottom, double zoom) {
        String dim = dimensionOf(layer);
        if (dim == null || !names()) return;
        List<Label> labels = new ArrayList<>();
        for (int[] r : regions(left, right, top, bottom)) {
            Biomes.Grid grid = Biomes.grid(dim, r[0], r[1]);
            if (grid == null) continue;
            String key = dim + "/" + r[0] + "_" + r[1];
            Labels known = LABELS.get(key);
            if (known == null || known.revision() != grid.revision()) {
                known = new Labels(grid.revision(), labels(grid, r[0], r[1]));
                if (LABELS.size() > MOST_REGIONS * 2) LABELS.clear();
                LABELS.put(key, known);
            }
            labels.addAll(known.labels());
        }
        labels.sort((a, b) -> b.size() - a.size());
        List<int[]> taken = new ArrayList<>();
        Map<String, List<int[]>> placed = new HashMap<>();
        int drawn = 0;
        for (Label label : labels) {
            // Zu kleine Flächen: ihr Name sagt mehr, als man sieht.
            if (Math.sqrt(label.size()) * 4 * zoom < 24) continue;
            int x = (int) ((label.x() - left) * zoom), y = (int) ((label.z() - top) * zoom);
            String words = name(label.biome());
            int w = font.width(words) / 2 + 3;
            int[] box = {x - w, y - 6, x + w, y + 6};
            if (taken.stream().anyMatch(t -> box[0] < t[2] && box[2] > t[0] && box[1] < t[3] && box[3] > t[1])) continue;
            // Dasselbe Biom nicht alle paar Zentimeter.
            List<int[]> same = placed.computeIfAbsent(label.biome(), k -> new ArrayList<>());
            if (same.stream().anyMatch(p -> Math.abs(p[0] - x) < 160 && Math.abs(p[1] - y) < 120)) continue;
            same.add(new int[] {x, y});
            taken.add(box);
            g.centeredText(font, words, x, y - 4, 0xFFFFFFFF);
            if (++drawn >= 40) break;
        }
    }

    private static List<Label> labels(Biomes.Grid grid, int rx, int rz) {
        List<Label> result = new ArrayList<>();
        int side = Biomes.SIDE;
        boolean[] seen = new boolean[side * side];
        int[] stack = new int[side * side];
        for (int start = 0; start < side * side; start++) {
            int n = grid.cells()[start] & 0xFF;
            if (seen[start] || n == 0) continue;
            int size = 0, top = 0;
            long sumX = 0, sumZ = 0;
            List<Integer> cells = new ArrayList<>();
            stack[top++] = start;
            seen[start] = true;
            while (top > 0) {
                int at = stack[--top], x = at % side, z = at / side;
                size++;
                sumX += x;
                sumZ += z;
                cells.add(at);
                for (int next : new int[] {x > 0 ? at - 1 : -1, x < side - 1 ? at + 1 : -1, z > 0 ? at - side : -1, z < side - 1 ? at + side : -1}) {
                    if (next >= 0 && !seen[next] && (grid.cells()[next] & 0xFF) == n) {
                        seen[next] = true;
                        stack[top++] = next;
                    }
                }
            }
            if (size < 24) continue;
            // Der Name steht in der Fläche, nicht in ihrem Schwerpunkt daneben (bei gebogenen Flächen).
            double cx = sumX / (double) size, cz = sumZ / (double) size, best = Double.MAX_VALUE;
            int inside = start;
            for (int at : cells) {
                double d = Math.hypot(at % side - cx, at / side - cz);
                if (d < best) { best = d; inside = at; }
            }
            result.add(new Label(grid.names().get(n - 1), rx * Region.SIZE + inside % side * 4 + 2, rz * Region.SIZE + inside / side * 4 + 2, size));
        }
        return result;
    }

    static void close() {
        PICTURES.values().forEach(p -> { if (p.image != null) p.image.close(); });
        PICTURES.clear();
    }
}
