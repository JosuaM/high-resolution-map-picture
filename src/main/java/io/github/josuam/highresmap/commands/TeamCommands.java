package io.github.josuam.highresmap.commands;

import static io.github.josuam.highresmap.commands.Cmd.hidden;
import static io.github.josuam.highresmap.commands.Cmd.leaf;
import static io.github.josuam.highresmap.commands.Cmd.literal;
import static io.github.josuam.highresmap.commands.Cmd.other;
import static io.github.josuam.highresmap.commands.Cmd.player;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.MapMenu;
import io.github.josuam.highresmap.feature.MapPoint;
import io.github.josuam.highresmap.feature.MapView;
import io.github.josuam.highresmap.panel.AdminPanel;
import io.github.josuam.highresmap.panel.SearchPanel;
import io.github.josuam.highresmap.share.Diagnostics;
import io.github.josuam.highresmap.share.Manage;
import io.github.josuam.highresmap.share.ShareClient;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Alles für das Team: {@code /map team} und {@code /map lobby}. Paket M4c baut hier auch die Einträge der Verwaltung ein
 * (Rechtsklick-Menü, Ebene der Zonen, {@code /map admin}, {@code /map player}).
 */
public final class TeamCommands implements Feature {
    /** Whether this player may see the team commands: the live right of the connection, or the last one the map server confirmed. */
    private static boolean team() {
        return ShareClient.displayRights() != null;
    }

    static void helpTopics(LiteralArgumentBuilder<FabricClientCommandSource> help) {
        help.then(hidden("team", TeamCommands::team).executes(ctx -> Commands.help("team")))
                .then(hidden("admin", TeamCommands::team).executes(ctx -> Commands.help("team")))
                .then(hidden("lobby", Diagnostics::adminAvailable).executes(ctx -> Commands.help("lobby")));
    }

    /** The lines of {@code /map help} that only some players have. */
    static void helpRights(MutableComponent text) {
        if (team()) text.append("\n").append(Component.translatable("high_resolution_map_picture.help.all_team"));
        if (Diagnostics.adminAvailable()) text.append("\n").append(Component.translatable("high_resolution_map_picture.help.all_admin"));
    }

    @Override
    public void help(MutableComponent text) {
        text.append("\n").append(Component.translatable("hrmp_admin.help.player"));
        if (ShareClient.rights() != null) text.append("\n").append(Component.translatable("hrmp_admin.help.team"));
    }

    /** After dragging a rectangle (or clicking into the selection): what the team can make of it. */
    @Override
    public void menu(MapMenu menu, MapPoint at, MapView view) {
        int[] rect = at.selection();
        if (rect == null || ShareClient.rights() == null) return;
        menu.add("zone_lock", Component.translatable("hrmp_admin.menu.lock"), () -> {
            AdminPanel.lockZone(rect);
            view.open("admin");
        });
        menu.add("area_public", Component.translatable("hrmp_admin.menu.public"), () -> {
            AdminPanel.publicArea(rect);
            view.open("admin");
        });
        menu.danger("zone_delete", Component.translatable("hrmp_admin.menu.delete"), () -> {
            AdminPanel.deleteZone(rect);
            view.open("admin");
        });
    }

    @Override
    public void draw(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        AdminPanel.outlines(g, view);
    }

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(hidden("admin", () -> ShareClient.rights() != null).executes(ctx -> {
            HighResMapClient.requestMap("admin");
            return 1;
        }));
        map.then(player("player", "all", name -> {
            SearchPanel.ask(name);
            HighResMapClient.requestMap("search");
        }));
        map.then(hidden("team", TeamCommands::team)
                        .executes(ctx -> { Manage.stand(); return 1; })
                        .then(literal("member").executes(ctx -> Commands.help("team"))
                                .then(player("add", "team", name -> Manage.member(name, true)))
                                .then(player("remove", "team", name -> Manage.member(name, false))))
                        .then(literal("helper").executes(ctx -> Commands.help("team"))
                                .then(player("add", "team", name -> Manage.helper(name, true)))
                                .then(player("remove", "team", name -> Manage.helper(name, false))))
                        .then(player("add", "team", Manage::add))
                        .then(player("remove", "team", Manage::remove))
                        .then(player("ban", "team", Manage::ban))
                        .then(player("unban", "team", Manage::unban))
                        .then(player("revert", "team", Manage::revert))
                        .then(literal("hide").executes(ctx -> Commands.help("team"))
                                .then(number("x1").then(number("z1").then(number("x2").then(ClientCommands.argument("z2", IntegerArgumentType.integer())
                                        .executes(ctx -> hide(ctx, null))
                                        .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                                                .executes(ctx -> hide(ctx, StringArgumentType.getString(ctx, "name")))))))))
                        .then(literal("unhide").executes(ctx -> Commands.help("team"))
                                .then(ClientCommands.argument("id", IntegerArgumentType.integer(1))
                                        .executes(ctx -> { Manage.unhide(IntegerArgumentType.getInteger(ctx, "id")); return 1; })))
                        .then(leaf("key", ctx -> { Manage.key(); return 1; }))
                        .then(literal("discover").executes(ctx -> Commands.help("team"))
                                .then(leaf("on", ctx -> { Manage.discover(true); return 1; }))
                                .then(leaf("off", ctx -> { Manage.discover(false); return 1; })))
                        .then(leaf("lobby", ctx -> { Manage.lobby(); return 1; }))
                        .then(literal("worlds").executes(ctx -> Commands.help("team"))
                                .then(ClientCommands.argument("json", StringArgumentType.greedyString())
                                        .executes(ctx -> { Manage.worlds(StringArgumentType.getString(ctx, "json")); return 1; })))
                        .then(other("team", "member", "helper", "add", "remove", "ban", "unban", "revert", "hide", "unhide", "key", "discover", "lobby", "worlds")))
                .then(hidden("lobby", Diagnostics::adminAvailable).executes(ctx -> Commands.help("lobby"))
                        .then(literal("set").executes(ctx -> { Diagnostics.setLobby(null); return 1; })
                                .then(ClientCommands.argument("map", StringArgumentType.word()).executes(ctx -> {
                                    Diagnostics.setLobby(StringArgumentType.getString(ctx, "map"));
                                    return 1;
                                }))));
    }

    private static int hide(CommandContext<FabricClientCommandSource> ctx, String name) {
        Manage.hide(IntegerArgumentType.getInteger(ctx, "x1"), IntegerArgumentType.getInteger(ctx, "z1"),
                IntegerArgumentType.getInteger(ctx, "x2"), IntegerArgumentType.getInteger(ctx, "z2"), name);
        return 1;
    }

    /** For {@code /map team hide}: stopping here shows the team help. */
    private static RequiredArgumentBuilder<FabricClientCommandSource, Integer> number(String name) {
        return ClientCommands.argument(name, IntegerArgumentType.integer()).executes(ctx -> Commands.help("team"));
    }
}
