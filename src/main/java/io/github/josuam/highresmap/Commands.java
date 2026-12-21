package io.github.josuam.highresmap;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.CommandNode;
import io.github.josuam.highresmap.share.Diagnostics;
import io.github.josuam.highresmap.share.ShareClient;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

/**
 * The {@code /map} commands, sorted: the connection at the top, images under {@code picture}, your areas under {@code area}.
 * Whatever is incomplete or unknown is answered by the mod itself with the matching help. Without that, the game would pass it
 * on to the server, which answers with "unknown command or insufficient permissions".
 */
final class Commands {
    private Commands() {}

    static LiteralArgumentBuilder<FabricClientCommandSource> alias(CommandNode<FabricClientCommandSource> target) {
        return literal("Map").executes(ctx -> open("menu")).redirect(target);
    }

    static LiteralArgumentBuilder<FabricClientCommandSource> map() {
        return ClientCommands.literal("map")
                .executes(ctx -> open("menu"))
                .then(group("help", "all")
                        .then(leaf("picture", ctx -> help("picture")))
                        .then(leaf("area", ctx -> help("area")))
                        .then(leaf("share", ctx -> help("share")))
                        .then(leaf("lobby", ctx -> help("lobby"))))
                .then(leaf("version", ctx -> { ShareClient.versionCommand(); return 1; }))
                .then(leaf("Version", ctx -> { ShareClient.versionCommand(); return 1; }))
                .then(leaf("report", ctx -> { Diagnostics.report(); return 1; }))
                .then(literal("maps")
                        .executes(ctx -> { ShareClient.mapsCommand(); return 1; })
                        .then(leaf("refresh", ctx -> { ShareClient.refreshCommand(); return 1; })))
                .then(literal("lobby").executes(ctx -> help("lobby"))
                        .then(literal("set").executes(ctx -> { Diagnostics.setLobby(null); return 1; })
                                .then(ClientCommands.argument("map", StringArgumentType.word()).executes(ctx -> {
                                    Diagnostics.setLobby(StringArgumentType.getString(ctx, "map"));
                                    return 1;
                                }))))
                .then(leaf("on", ctx -> { HighResMapClient.setEnabled(true); return 1; }))
                .then(leaf("off", ctx -> { HighResMapClient.setEnabled(false); return 1; }))
                .then(literal("connect")
                        .executes(ctx -> { ShareClient.openScreen(); return 1; })
                        .then(ClientCommands.argument("line", StringArgumentType.greedyString())
                                .executes(ctx -> HighResMapClient.shareCommand(true, StringArgumentType.getString(ctx, "line")))))
                .then(group("share", "share")
                        .then(leaf("on", ctx -> HighResMapClient.shareCommand(true, null)))
                        .then(leaf("off", ctx -> HighResMapClient.shareCommand(false, null))))
                .then(group("position", "share")
                        .then(leaf("on", ctx -> HighResMapClient.positionCommand(true)))
                        .then(leaf("off", ctx -> HighResMapClient.positionCommand(false))))
                .then(leaf("status", ctx -> { HighResMapClient.chat(HighResMapClient.prefixed(ShareClient.status())); return 1; }))
                .then(leaf("reset", ctx -> { HighResMapClient.reset(); return 1; }))
                .then(literal("picture")
                        .executes(ctx -> open("picture"))
                        .then(leaf("settings", ctx -> open("picture")))
                        .then(leaf("gallery", ctx -> { if (HighResMapClient.needsView()) HighResMapClient.requestMap("gallery"); return 1; }))
                        .then(leaf("folder", ctx -> { HighResMapClient.openExportFolder(); return 1; }))
                        .then(render())
                        .then(other("picture")))
                .then(literal("area")
                        .executes(ctx -> open("areas"))
                        .then(group("gaps", "area")
                                .then(literal("on").executes(ctx -> HighResMapClient.gapsCommand(null))
                                        .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                                                .suggests((ctx, builder) -> { HighResMapClient.areaNames().forEach(builder::suggest); return builder.buildFuture(); })
                                                .executes(ctx -> HighResMapClient.gapsCommand(StringArgumentType.getString(ctx, "name")))))
                                .then(leaf("off", ctx -> HighResMapClient.gapsOff())))
                        .then(height())
                        .then(group("age", "area")
                                .then(leaf("on", ctx -> HighResMapClient.ageCommand(true)))
                                .then(leaf("off", ctx -> HighResMapClient.ageCommand(false))))
                        .then(other("area")))
                .then(group("view", "all")
                        .then(leaf("on", ctx -> { HighResMapClient.setView(true, false); return 1; }))
                        .then(leaf("off", ctx -> { HighResMapClient.setView(false, false); return 1; })))
                .then(literal("world")
                        .executes(ctx -> { ShareClient.tellWorld(); return 1; })
                        .then(leaf("main", ctx -> HighResMapClient.chooseWorld(false)))
                        .then(leaf("own", ctx -> HighResMapClient.chooseWorld(true)))
                        .then(other("all")))
                .then(literal("karte")
                        .executes(ctx -> { ShareClient.mapsCommand(); return 1; })
                        .then(leaf("neu", ctx -> { ShareClient.refreshCommand(); return 1; })))
                .then(literal("network")
                        .executes(ctx -> HighResMapClient.networkCommand(!Settings.network))
                        .then(leaf("on", ctx -> HighResMapClient.networkCommand(true)))
                        .then(leaf("off", ctx -> HighResMapClient.networkCommand(false)))
                        .then(other("all")))
                .then(leaf("settings", ctx -> open("settings")))
                // Last, so that everything above wins: anything else gets the overview instead of going to the server.
                .then(other("all"));
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> render() {
        return literal("render").executes(ctx -> help("picture"))
                .then(number("x1").then(number("z1").then(number("x2").then(ClientCommands.argument("z2", IntegerArgumentType.integer())
                        .executes(ctx -> draw(ctx, Settings.pixelsPerBlock))
                        .then(ClientCommands.argument("px", IntegerArgumentType.integer(1, 128))
                                .executes(ctx -> draw(ctx, IntegerArgumentType.getInteger(ctx, "px"))))))))
                .then(other("picture"));
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> height() {
        return literal("height").executes(ctx -> help("area"))
                .then(ClientCommands.argument("name", StringArgumentType.string())
                        .suggests((ctx, builder) -> {
                            HighResMapClient.areaNames().forEach(name -> builder.suggest(name.contains(" ") ? "\"" + name + "\"" : name));
                            return builder.buildFuture();
                        })
                        .executes(ctx -> help("area"))
                        .then(leaf("off", ctx -> HighResMapClient.heightCommand(StringArgumentType.getString(ctx, "name"), null, null)))
                        .then(ClientCommands.argument("from", IntegerArgumentType.integer(-2048, 2048))
                                .executes(ctx -> help("area"))
                                .then(ClientCommands.argument("to", IntegerArgumentType.integer(-2048, 2048))
                                        .executes(ctx -> HighResMapClient.heightCommand(StringArgumentType.getString(ctx, "name"),
                                                IntegerArgumentType.getInteger(ctx, "from"), IntegerArgumentType.getInteger(ctx, "to"))))));
    }

    private static int draw(CommandContext<FabricClientCommandSource> ctx, int px) {
        return HighResMapClient.renderCommand(IntegerArgumentType.getInteger(ctx, "x1"), IntegerArgumentType.getInteger(ctx, "z1"),
                IntegerArgumentType.getInteger(ctx, "x2"), IntegerArgumentType.getInteger(ctx, "z2"), px);
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> literal(String name) {
        return ClientCommands.literal(name);
    }

    /** A command without further words. */
    private static LiteralArgumentBuilder<FabricClientCommandSource> leaf(String name, Command<FabricClientCommandSource> run) {
        return literal(name).executes(run);
    }

    /** A command that needs a further word: without or with a wrong one, the help of its {@code topic} is shown. */
    private static LiteralArgumentBuilder<FabricClientCommandSource> group(String name, String topic) {
        return literal(name).executes(ctx -> help(topic)).then(other(topic));
    }

    /** A number that is not the last one: stopping here shows the help. */
    private static RequiredArgumentBuilder<FabricClientCommandSource, Integer> number(String name) {
        return ClientCommands.argument(name, IntegerArgumentType.integer()).executes(ctx -> help("picture"));
    }

    /** Catches whatever nothing else understands. */
    private static RequiredArgumentBuilder<FabricClientCommandSource, String> other(String topic) {
        return ClientCommands.argument("other", StringArgumentType.greedyString()).executes(ctx -> help(topic));
    }

    private static int open(String section) {
        HighResMapClient.requestMap(section);
        return 1;
    }

    private static int help(String topic) {
        HighResMapClient.chat(Component.translatable("high_resolution_map_picture.help." + topic));
        return 1;
    }
}
