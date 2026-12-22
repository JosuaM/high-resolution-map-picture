package io.github.josuam.highresmap;

import net.minecraft.ChatFormatting;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import io.github.josuam.highresmap.core.Changelog;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import java.util.function.Consumer;
import io.github.josuam.highresmap.share.Diagnostics;
import io.github.josuam.highresmap.share.Discovery;
import io.github.josuam.highresmap.share.Manage;
import io.github.josuam.highresmap.share.ShareClient;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * The few {@code /map} commands that are not easier in the panel. Everything incomplete or unknown is answered by the mod
 * itself with the matching help; without that, the game would pass it on to the server. Managing is only suggested while the
 * connected map server has recognised the player as owner or team, and the lobby command only with the admin key.
 */
final class Commands {
    private Commands() {}

    static LiteralArgumentBuilder<FabricClientCommandSource> map() {
        return ClientCommands.literal("map")
                .executes(ctx -> open("menu"))
                .then(literal("help").executes(ctx -> help("all"))
                        .then(hidden("team", Commands::team).executes(ctx -> help("team")))
                        .then(hidden("lobby", Commands::admin).executes(ctx -> help("lobby")))
                        .then(otherHidden("all")))
                .then(leaf("on", ctx -> { HighResMapClient.setEnabled(true); return 1; }))
                .then(leaf("off", ctx -> { HighResMapClient.setEnabled(false); return 1; }))
                .then(literal("connect")
                        .executes(ctx -> { Discovery.recheck(); ShareClient.openScreen(); return 1; })
                        .then(ClientCommands.argument("line", StringArgumentType.greedyString())
                                .executes(ctx -> HighResMapClient.shareCommand(StringArgumentType.getString(ctx, "line")))))
                .then(literal("join")
                        .executes(ctx -> help("all"))
                        .then(ClientCommands.argument("host", StringArgumentType.word())
                                .then(ClientCommands.argument("map", StringArgumentType.word())
                                        .executes(ctx -> Discovery.join(StringArgumentType.getString(ctx, "host"), StringArgumentType.getString(ctx, "map"))))))
                .then(leaf("status", ctx -> { HighResMapClient.chat(HighResMapClient.prefixed(ShareClient.status())); return 1; }))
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
                        .then(other("all", "main", "own")))
                .then(leaf("version", ctx -> { ShareClient.versionCommand(); return 1; }))
                .then(leaf("changelog", ctx -> changelog()))
                .then(leaf("report", ctx -> { Diagnostics.report(); return 1; }))
                .then(leaf("reset", ctx -> { HighResMapClient.reset(); return 1; }))
                .then(hidden("team", Commands::team)
                        .executes(ctx -> { Manage.stand(); return 1; })
                        .then(player("add", Manage::add))
                        .then(player("remove", Manage::remove))
                        .then(player("ban", Manage::ban))
                        .then(player("unban", Manage::unban))
                        .then(player("revert", Manage::revert))
                        .then(literal("hide").executes(ctx -> help("team"))
                                .then(teamNumber("x1").then(teamNumber("z1").then(teamNumber("x2").then(ClientCommands.argument("z2", IntegerArgumentType.integer())
                                        .executes(ctx -> hide(ctx, null))
                                        .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                                                .executes(ctx -> hide(ctx, StringArgumentType.getString(ctx, "name")))))))))
                        .then(literal("unhide").executes(ctx -> help("team"))
                                .then(ClientCommands.argument("id", IntegerArgumentType.integer(1))
                                        .executes(ctx -> { Manage.unhide(IntegerArgumentType.getInteger(ctx, "id")); return 1; })))
                        .then(leaf("key", ctx -> { Manage.key(); return 1; }))
                        .then(literal("discover").executes(ctx -> help("team"))
                                .then(leaf("on", ctx -> { Manage.discover(true); return 1; }))
                                .then(leaf("off", ctx -> { Manage.discover(false); return 1; })))
                        .then(leaf("lobby", ctx -> { Manage.lobby(); return 1; }))
                        .then(literal("worlds").executes(ctx -> help("team"))
                                .then(ClientCommands.argument("json", StringArgumentType.greedyString())
                                        .executes(ctx -> { Manage.worlds(StringArgumentType.getString(ctx, "json")); return 1; })))
                        .then(other("team", "add", "remove", "ban", "unban", "revert", "hide", "unhide", "key", "discover", "lobby", "worlds")))
                .then(hidden("lobby", Commands::admin).executes(ctx -> help("lobby"))
                        .then(literal("set").executes(ctx -> { Diagnostics.setLobby(null); return 1; })
                                .then(ClientCommands.argument("map", StringArgumentType.word()).executes(ctx -> {
                                    Diagnostics.setLobby(StringArgumentType.getString(ctx, "map"));
                                    return 1;
                                }))))
                // Last, so that everything above wins: anything else gets the overview instead of going to the server.
                // Every first word of this level is named here: the catch-all leaves it to the real command, or completion
                // would never reach anything behind it. A new command word of this level belongs in this list.
                .then(otherHidden("all", "help", "on", "off", "connect", "join", "status", "maps", "position", "world", "version", "changelog", "report", "reset"));
    }

    /** Whether this player may see the team commands: the live right of the connection, or the last one the map server confirmed. */
    private static boolean team(FabricClientCommandSource source) {
        return ShareClient.displayRights() != null;
    }

    private static boolean admin(FabricClientCommandSource source) {
        return Diagnostics.adminAvailable();
    }

    private static int hide(CommandContext<FabricClientCommandSource> ctx, String name) {
        Manage.hide(IntegerArgumentType.getInteger(ctx, "x1"), IntegerArgumentType.getInteger(ctx, "z1"),
                IntegerArgumentType.getInteger(ctx, "x2"), IntegerArgumentType.getInteger(ctx, "z2"), name);
        return 1;
    }

    /** A {@code /map team} command that names a player; the online players are suggested. */
    private static LiteralArgumentBuilder<FabricClientCommandSource> player(String name, Consumer<String> run) {
        return literal(name).executes(ctx -> help("team"))
                .then(ClientCommands.argument("player", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            var connection = net.minecraft.client.Minecraft.getInstance().getConnection();
                            if (connection != null) connection.getOnlinePlayers().forEach(p -> builder.suggest(p.getProfile().name()));
                            return builder.buildFuture();
                        })
                        .executes(ctx -> {
                            run.accept(StringArgumentType.getString(ctx, "player"));
                            return 1;
                        }));
    }

    /**
     * A hidden command word. It intentionally is an argument that accepts only this one word, not a Brigadier literal:
     * Brigadier prefers an existing literal over every fallback argument before it looks at its requirement. Then a player
     * without the right would get a syntax error that the game would pass to the server, instead of our own help.
     */
    private static RequiredArgumentBuilder<FabricClientCommandSource, String> hidden(String name, java.util.function.Predicate<FabricClientCommandSource> requirement) {
        return ClientCommands.argument(name, new ExactWord(name)).requires(requirement)
                .suggests((ctx, builder) -> {
                    // Brigadier itself does not filter client-completion suggestions by the requirement.
                    if (requirement.test(ctx.getSource()) && name.startsWith(builder.getRemainingLowerCase())) builder.suggest(name);
                    return builder.buildFuture();
                });
    }

    /** Accepts exactly one command word, case-sensitively like a Brigadier literal. */
    private record ExactWord(String word) implements ArgumentType<String> {
        @Override
        public String parse(StringReader reader) throws CommandSyntaxException {
            int start = reader.getCursor();
            String read = reader.readUnquotedString();
            if (read.equals(word)) return read;
            reader.setCursor(start);
            throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.literalIncorrect().createWithContext(reader, word);
        }

        @Override
        public java.util.Collection<String> getExamples() {
            return List.of(word);
        }
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> literal(String name) {
        return ClientCommands.literal(name);
    }

    /** A command without further words. */
    private static LiteralArgumentBuilder<FabricClientCommandSource> leaf(String name, Command<FabricClientCommandSource> run) {
        return literal(name).executes(run);
    }

    /** A command that needs a further word: without or with a wrong one, the help of its {@code topic} is shown. */
    private static LiteralArgumentBuilder<FabricClientCommandSource> group(String name, String topic, String... siblings) {
        return literal(name).executes(ctx -> help(topic)).then(other(topic, siblings));
    }

    /** For {@code /map team hide}: stopping here shows the team help. */
    private static RequiredArgumentBuilder<FabricClientCommandSource, Integer> teamNumber(String name) {
        return ClientCommands.argument(name, IntegerArgumentType.integer()).executes(ctx -> help("team"));
    }

    /** Catches whatever nothing else understands, so that it gets the help instead of going to the server. */
    private static RequiredArgumentBuilder<FabricClientCommandSource, String> other(String topic, String... siblings) {
        java.util.Set<String> words = java.util.Set.of(siblings);
        return ClientCommands.argument("other", new Fallback(words::contains)).executes(ctx -> help(topic));
    }

    /** The catch-all of a level that also has the hidden team/lobby words: those count only while their right is there. */
    private static RequiredArgumentBuilder<FabricClientCommandSource, String> otherHidden(String topic, String... siblings) {
        java.util.Set<String> words = java.util.Set.of(siblings);
        return ClientCommands.argument("other", new Fallback(first -> words.contains(first)
                || first.equals("team") && team(null)
                || first.equals("lobby") && admin(null))).executes(ctx -> help(topic));
    }

    /**
     * A greedy catch-all. Greedy as it is, it wins every completion after the first word, so that nothing behind a real
     * command would ever be suggested: it refuses first words a real command of its level answers ({@code veto}); then only
     * the real command parses and completion can descend into it. The veto must never name a word that no real command of
     * the level answers, or such input would reach nothing at all and the game would pass it to the server.
     */
    private record Fallback(java.util.function.Predicate<String> veto) implements ArgumentType<String> {
        @Override
        public String parse(StringReader reader) throws CommandSyntaxException {
            String remaining = reader.getRemaining();
            int space = remaining.indexOf(' ');
            String first = space < 0 ? remaining : remaining.substring(0, space);
            if (!first.isEmpty() && veto.test(first)) {
                throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownArgument().createWithContext(reader);
            }
            reader.setCursor(reader.getTotalLength());
            return remaining;
        }

        @Override
        public java.util.Collection<String> getExamples() {
            return List.of();
        }
    }

    private static int open(String section) {
        HighResMapClient.requestMap(section);
        return 1;
    }

    /** Was die letzte Fassung mit neuen Funktionen gebracht hat ({@code CHANGELOG.md}, mit in die Mod gepackt). */
    private static int changelog() {
        Changelog.Entry entry = null;
        try (var in = Commands.class.getResourceAsStream("/changelog-high-resolution-map-picture.md")) {
            if (in != null) entry = Changelog.latestMajor(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Could not read the changelog", e);
        }
        if (entry == null) {
            HighResMapClient.chat(HighResMapClient.prefixed(Component.translatable("high_resolution_map_picture.changelog.none")));
            return 1;
        }
        MutableComponent text = Component.translatable("high_resolution_map_picture.changelog.title", entry.version()).withStyle(ChatFormatting.GREEN);
        for (String line : entry.lines()) text.append(Component.literal("\n• " + line).withStyle(ChatFormatting.WHITE));
        HighResMapClient.chat(text);
        return 1;
    }

    private static int help(String topic) {
        MutableComponent text = Component.translatable("high_resolution_map_picture.help." + topic);
        if (topic.equals("all")) {
            if (ShareClient.displayRights() != null) text.append("\n").append(Component.translatable("high_resolution_map_picture.help.all_team"));
            if (Diagnostics.adminAvailable()) text.append("\n").append(Component.translatable("high_resolution_map_picture.help.all_admin"));
        }
        HighResMapClient.chat(text);
        return 1;
    }
}
