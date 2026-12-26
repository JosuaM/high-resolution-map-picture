package io.github.josuam.milosmap.waypoints;

import static io.github.josuam.milosmap.commands.Cmd.literal;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.milosmap.Icons;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.ServerRules;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.core.MapStore;
import io.github.josuam.milosmap.feature.Feature;
import io.github.josuam.milosmap.feature.MapMenu;
import io.github.josuam.milosmap.feature.MapPoint;
import io.github.josuam.milosmap.feature.MapView;
import io.github.josuam.milosmap.feature.Text;
import java.io.IOException;
import java.util.List;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Eigene Wegpunkte (Taste, Rechtsklick auf die Karte oder {@code /map point}) und Todespunkte, ganz ohne Kartenserver.
 */
public final class OwnPointsFeature implements Feature {
    static final int COLOR = 0xFF3FD0E8, DEATH = 0xFFB03030;

    private static OwnPoints points;
    private static MapStore of;

    private KeyMapping add;
    private boolean dead;

    /** Die Punkte dieses Servers; {@code null} ohne offene Karte. */
    static OwnPoints points() {
        MapStore store = MilosMapClient.store();
        if (store == null) return null;
        if (store != of) {
            of = store;
            points = new OwnPoints(store.root().resolve(OwnPoints.FILE));
        }
        return points;
    }

    /** Die eigenen Punkte dieser Dimension als Marken. */
    static List<Marks.Mark> marks(String dimension, boolean waypoints, boolean deaths) {
        OwnPoints own = points();
        if (own == null || dimension == null) return List.of();
        return own.in(dimension).stream().filter(p -> p.death() ? deaths : waypoints)
                .map(p -> new Marks.Mark(p.x(), p.y(), p.z(), p.name(), p.death() ? DEATH : COLOR, p.death(), "")).toList();
    }

    static int revision() {
        OwnPoints own = points();
        return own == null ? 0 : own.revision();
    }

    private static boolean deathsKept() {
        return !"off".equals(Settings.option("ownDeaths", "on"));
    }

    @Override
    public void init() {
        add = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.milosmap_waypoints.add", InputConstants.KEY_J, MilosMapClient.keyCategory));
    }

    @Override
    public void tick(Minecraft mc) {
        while (add.consumeClick()) addHere("");
        boolean now = mc.player != null && mc.player.isDeadOrDying();
        if (now && !dead) died(mc);
        dead = now;
    }

    private static void died(Minecraft mc) {
        OwnPoints own = points();
        String dimension = Waypoints.dimension();
        if (own == null || dimension == null || !deathsKept()) return;
        var at = mc.player.blockPosition();
        try {
            own.died(Component.translatable("milosmap_waypoints.own.death").getString(), dimension, at.getX(), at.getY(), at.getZ());
            if (!ServerRules.blocked(ServerRules.Block.WAYPOINTS)) {
                say(Component.translatable("milosmap_waypoints.own.died", at.getX() + " " + at.getY() + " " + at.getZ()));
            }
        } catch (IOException e) {
            MilosMapClient.LOG.warn("Cannot keep the death point: {}", e.toString());
        }
    }

    private static void addHere(String name) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        var at = mc.player.blockPosition();
        add(name, Waypoints.dimension(), at.getX(), at.getY(), at.getZ());
    }

    private static void add(String name, String dimension, int x, int y, int z) {
        OwnPoints own = points();
        if (ServerRules.blocked(ServerRules.Block.WAYPOINTS)) {
            say(Component.translatable("milosmap_waypoints.own.forbidden"));
            return;
        }
        if (own == null || dimension == null) {
            say(Component.translatable("milos_map.msg.no_world"));
            return;
        }
        try {
            OwnPoints.Own point = own.add(Text.plain(name, 32), Component.translatable("milosmap_waypoints.own.point").getString(), dimension, x, y, z);
            say(Component.translatable("milosmap_waypoints.own.added", point.name(), x + " " + y + " " + z));
        } catch (IOException e) {
            say(Component.translatable("milosmap_waypoints.own.failed"));
        }
    }

    private static void remove(OwnPoints.Own point) {
        try {
            OwnPoints own = points();
            if (own != null && own.remove(point)) say(Component.translatable("milosmap_waypoints.own.removed", point.name()));
        } catch (IOException e) {
            say(Component.translatable("milosmap_waypoints.own.failed"));
        }
    }

    private static int list() {
        OwnPoints own = points();
        List<OwnPoints.Own> all = own == null || ServerRules.blocked(ServerRules.Block.WAYPOINTS) ? List.of() : own.all();
        if (all.isEmpty()) {
            say(Component.translatable("milosmap_waypoints.own.none"));
            return 1;
        }
        for (int i = 0; i < all.size(); i++) {
            OwnPoints.Own p = all.get(i);
            String words = p.x() + " " + p.y() + " " + p.z();
            int number = i + 1;
            MutableComponent line = Component.literal(number + ". " + p.name() + "  ")
                    .append(Component.literal(words).withStyle(ChatFormatting.GRAY))
                    .append(" (").append(Component.translatable("milosmap_waypoints.dim." + p.dimension())).append(") ")
                    .append(Component.literal("[" + Component.translatable("milosmap_waypoints.copy").getString() + "]")
                            .withStyle(s -> s.withColor(ChatFormatting.AQUA).withClickEvent(new ClickEvent.CopyToClipboard(words))))
                    .append(" ")
                    .append(Component.literal("[" + Component.translatable("milosmap_waypoints.own.delete").getString() + "]")
                            .withStyle(s -> s.withColor(ChatFormatting.RED).withClickEvent(new ClickEvent.RunCommand("/map point remove " + number))));
            MilosMapClient.chat(line);
        }
        return 1;
    }

    private static void say(Component message) {
        MilosMapClient.chat(MilosMapClient.prefixed(message));
    }

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(literal("point").executes(ctx -> list())
                .then(literal("add").executes(ctx -> {
                    addHere("");
                    return 1;
                }).then(ClientCommands.argument("name", StringArgumentType.greedyString()).executes(ctx -> {
                    addHere(StringArgumentType.getString(ctx, "name"));
                    return 1;
                })))
                .then(literal("remove").then(ClientCommands.argument("number", IntegerArgumentType.integer(1)).executes(ctx -> {
                    OwnPoints own = points();
                    int number = IntegerArgumentType.getInteger(ctx, "number");
                    if (own != null && number <= own.all().size()) remove(own.all().get(number - 1));
                    return 1;
                })))
                .then(literal("deaths").executes(ctx -> {
                    boolean on = !deathsKept();
                    Settings.setOption("ownDeaths", on ? null : "off");
                    say(Component.translatable(on ? "milosmap_waypoints.own.deaths_on" : "milosmap_waypoints.own.deaths_off"));
                    return 1;
                })));
    }

    /** Von der Karte nach „Koordinaten kopieren“ aufgerufen, damit das oben bleibt. */
    public static void addMenu(MapMenu menu, MapPoint at, MapView view) {
        String dimension = Points.dimensionOf(view.layer());
        OwnPoints own = points();
        if (own == null || dimension == null || ServerRules.blocked(ServerRules.Block.WAYPOINTS)) return;
        for (OwnPoints.Own p : own.in(dimension)) {
            if (Math.abs(view.screenX(p.x() + 0.5) - at.screenX()) <= 6 && Math.abs(view.screenZ(p.z() + 0.5) - at.screenY()) <= 6) {
                menu.danger("own_delete", Component.translatable("milosmap_waypoints.own.menu_delete", p.name()), () -> remove(p));
                break;
            }
        }
        menu.add("own_add", Component.translatable("milosmap_waypoints.own.menu_add"), () -> {
            Minecraft mc = Minecraft.getInstance();
            int y = mc.player == null ? 64 : mc.player.blockPosition().getY();
            add("", dimension, at.blockX(), y, at.blockZ());
        });
    }

    @Override
    public void draw(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        String dimension = Points.dimensionOf(view.layer());
        if (ServerRules.blocked(ServerRules.Block.WAYPOINTS)) return;
        for (Marks.Mark mark : marks(dimension, Waypoints.shown(), deathsKept())) {
            int x = (int) Math.round(view.screenX(mark.x() + 0.5)), y = (int) Math.round(view.screenZ(mark.z() + 0.5));
            if (x < -20 || y < -20 || x > view.width() + 20 || y > view.height() + 20) continue;
            if (mark.death()) {
                g.fill(x - 7, y - 7, x + 7, y + 7, mark.color());
                g.fill(x - 6, y - 6, x + 6, y + 6, 0xFF202020);
                Icons.draw(g, "grave", x - 6, y - 6);
            } else {
                g.fill(x - 4, y - 4, x + 4, y + 4, 0xFF101010);
                g.fill(x - 3, y - 3, x + 3, y + 3, mark.color());
            }
            if (Math.abs(mouseX - x) <= 6 && Math.abs(mouseY - y) <= 6) {
                String words = mark.name() + "  " + mark.x() + " " + mark.y() + " " + mark.z();
                g.fill(x + 8, y - 6, x + 14 + view.font().width(words), y + 6, 0xD0101418);
                g.text(view.font(), words, x + 11, y - 4, 0xFFFFFFFF);
            }
        }
    }

    @Override
    public void help(MutableComponent text) {
        text.append("\n").append(Component.translatable("milosmap_waypoints.own.help"));
    }
}
