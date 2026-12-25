package io.github.josuam.milosmap.commands;

import static io.github.josuam.milosmap.commands.Cmd.group;
import static io.github.josuam.milosmap.commands.Cmd.leaf;
import static io.github.josuam.milosmap.commands.Cmd.literal;
import static io.github.josuam.milosmap.commands.Cmd.other;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.share.Discovery;
import io.github.josuam.milosmap.share.ShareClient;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

/** Verbindung zum Kartenserver: {@code connect, join, maps, position, world}. */
final class ShareCommands {
    private ShareCommands() {}

    static void register(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(literal("connect")
                        .executes(ctx -> { Discovery.recheck(); ShareClient.openScreen(); return 1; })
                        .then(ClientCommands.argument("line", StringArgumentType.greedyString())
                                .executes(ctx -> MilosMapClient.shareCommand(StringArgumentType.getString(ctx, "line")))))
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
                        .then(leaf("on", ctx -> MilosMapClient.positionCommand(true)))
                        .then(leaf("off", ctx -> MilosMapClient.positionCommand(false))))
                .then(literal("world")
                        .executes(ctx -> { ShareClient.tellWorld(); return 1; })
                        .then(leaf("main", ctx -> MilosMapClient.chooseWorld(false)))
                        .then(leaf("own", ctx -> MilosMapClient.chooseWorld(true)))
                        .then(other("all", "main", "own")));
    }
}
