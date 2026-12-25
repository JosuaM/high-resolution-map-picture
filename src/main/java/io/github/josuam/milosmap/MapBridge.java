package io.github.josuam.milosmap;

import io.github.josuam.milosmap.core.MapStore;
import io.github.josuam.milosmap.core.Tracks;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.phys.Vec3;

/**
 * Die Daten der großen Karte für andere Teile der Mod (Minimap): dieselben Kartenbilder, dieselben Spieler. Es gibt keine
 * zweite Karte. Nur vom Spiel-Thread benutzen.
 */
public final class MapBridge {
    /** Ein Kartenbild samt seiner echten Seitenlänge in Bildpunkten. */
    public record Tile(Identifier id, int size) {}

    /** Ein anderer Spieler, der seinen Standort teilt. */
    public record Other(String name, double x, double z, boolean afk) {}

    private static final Map<String, ResolvableProfile> PROFILES = new HashMap<>();

    private MapBridge() {}

    /** Die Ebene, auf der du stehst, so wie die große Karte sie zeigt (mit der Gemeinschaftskarte darauf). */
    public static String layer() {
        return SharedMap.shown(MilosMapClient.currentLayer());
    }

    /** Beginnt ein Bild: neue Kartenbilder werden angefordert, fertige hochgeladen. */
    public static void frame() {
        MapTextures.miniFrame();
        MapTextures.pump(300_000L);
    }

    /** Nichts davon ist mehr zu sehen. */
    public static void done() {
        MapTextures.closeView();
    }

    /** Blöcke je Bildpunkt einer Kachel bei {@code pixels} Bildschirmpunkten je Block; wie auf der großen Karte. */
    public static int tileLod(double pixels) {
        return MapScreen.tileLod(pixels);
    }

    /** Bildpunkte je Block der scharfen Stücke: die nächste Zweierpotenz über der Bildschirmdichte, höchstens 128. */
    public static int detailPx(double pixels) {
        int px = 2;
        while (px < pixels && px < 128) px <<= 1;
        return px;
    }

    public static int pieceBlocks(int px) {
        return MapTextures.pieceBlocks(px);
    }

    public static Tile tile(MapStore store, String layer, int rx, int rz, int lod) {
        MapTextures.Tex tex = MapTextures.get(store, layer, rx, rz, lod);
        return tex == null ? null : new Tile(tex.id(), tex.size());
    }

    /** Das Übersichtsbild der Gemeinschaftskarte unter einer Kachel, oder {@code null}. */
    public static Identifier overview(String layer, int rx, int rz, boolean needed) {
        return layer.endsWith(MapStore.SHARED) ? MapTextures.overview(layer, rx, rz, needed) : null;
    }

    public static int overviewSize() {
        return MapTextures.OVERVIEW;
    }

    public static Identifier detail(MapStore store, String layer, int bx, int bz, int px) {
        return MapTextures.detail(store, layer, bx, bz, px);
    }

    /** Die anderen Spieler dieser Ebene, an der Stelle, an der sie jetzt sind. */
    public static List<Other> others(String layer) {
        Minecraft mc = Minecraft.getInstance();
        String dimension = SharedMap.positionDimension(layer);
        List<SharedMap.Player> shared = SharedMap.players();
        if (dimension == null || shared.isEmpty() || mc.level == null || ServerRules.blocked(ServerRules.Block.PLAYERS)) return List.of();
        // Wen der Client selbst sieht, der steht genau dort; sonst wird zwischen den Meldungen gerechnet.
        Map<String, Vec3> near = inSight(dimension);
        List<Other> others = new ArrayList<>();
        for (SharedMap.Player player : shared) {
            if (!player.dimension().equals(dimension) || player.name().equalsIgnoreCase(mc.getUser().getName())) continue;
            Vec3 seen = near.get(player.name().toLowerCase(Locale.ROOT));
            Tracks.Point at = seen != null ? new Tracks.Point(seen.x, seen.z) : SharedMap.position(player);
            others.add(new Other(player.name(), at.x(), at.z(), player.afk()));
        }
        return others;
    }

    /**
     * Die Spieler, die dieser Client gerade selbst sieht (nach Name), wenn {@code dimension} seine eigene ist. Genutzt nur für
     * Spieler, die ihren Standort ohnehin teilen: wer das nicht tut, erscheint auch in Sichtweite nicht.
     */
    static Map<String, Vec3> inSight(String dimension) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !dimension.equals(SharedMap.serverDimension(MapStore.folderName(mc.level.dimension().identifier().toString())))) return Map.of();
        Map<String, Vec3> near = new HashMap<>();
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        for (var player : mc.level.players()) near.put(player.getScoreboardName().toLowerCase(Locale.ROOT), player.getPosition(partial));
        return near;
    }

    /** Kopf eines Spielers: online aus der Spielerliste, sonst einmal je Name über das Profil nachgesehen. */
    public static void head(GuiGraphicsExtractor g, String name, int x, int y, int size) {
        var connection = Minecraft.getInstance().getConnection();
        var info = connection == null ? null : connection.getPlayerInfo(name);
        if (info != null) PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x, y, size);
        else PlayerFaceExtractor.extractRenderState(g, PROFILES.computeIfAbsent(name, ResolvableProfile::createUnresolved), x, y, size);
    }
}
