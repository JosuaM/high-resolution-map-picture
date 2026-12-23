package io.github.josuam.highresmap.commands;

import static io.github.josuam.highresmap.commands.Cmd.group;
import static io.github.josuam.highresmap.commands.Cmd.leaf;
import static io.github.josuam.highresmap.commands.Cmd.literal;
import static io.github.josuam.highresmap.commands.Cmd.other;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.share.Discovery;
import io.github.josuam.highresmap.share.ShareClient;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

/** Verbindung zum Kartenserver: {@code connect, join, maps, position, world}. */
final class ShareCommands {
    private ShareCommands() {}

    static void register(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(literal("connect")
                        .executes(ctx -> { Discovery.recheck(); ShareClient.openScreen(); return 1; })
                        .then(ClientCommands.argument("line", StringArgumentType.greedyString())
                                .executes(ctx -> HighResMapClient.shareCommand(StringArgumentType.getString(ctx, "line")))))
                .then(literal("join")
                        .executes(ctx -> Commands.help("all"))
                        .then(ClientCommands.argument("host", StringArgumentType.word())
                                .then(ClientCommands.argument("map", StringArgumentType.word())
                                        .executes(ctx -> Discovery.join(StringArgumentType.getString(ctx, "host"), StringArgumentType.getString(ctx, "map"))))))
                .then(literal("maps")
                        .executes(ctx -> { ShareClient.mapsCommand(); return 1; })
                        .then(leaf("refresh", ctx -> { ShareClient.refreshCommand(); return 1; }))
                        .then(other("all", "refresh")))
                .then(group("position", "position", "on", "off")
                        .then(leaf("on", ctx -> HighResMapClient.positionCommand(true)))
                        .then(leaf("off", ctx -> HighResMapClient.positionCommand(false))))
                .then(literal("world")
                        .executes(ctx -> { ShareClient.tellWorld(); return 1; })
                        .then(leaf("main", ctx -> HighResMapClient.chooseWorld(false)))
                        .then(leaf("own", ctx -> HighResMapClient.chooseWorld(true)))
                        .then(other("all", "main", "own")));
    }
}
