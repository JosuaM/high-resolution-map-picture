package io.github.josuam.highresmap.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;

/**
 * Die Bausteine der {@code /map}-Befehle. Alles Unvollständige oder Unbekannte beantwortet die Mod selbst mit der passenden
 * Hilfe; ohne das gäbe das Spiel es an den Server weiter.
 */
public final class Cmd {
    private Cmd() {}

    /** Die versteckten Befehlswörter und wann sie gelten. */
    private static final Map<String, BooleanSupplier> HIDDEN = new HashMap<>();

    public static LiteralArgumentBuilder<FabricClientCommandSource> literal(String name) {
        return ClientCommands.literal(name);
    }

    /** A command without further words. */
    public static LiteralArgumentBuilder<FabricClientCommandSource> leaf(String name, Command<FabricClientCommandSource> run) {
        return literal(name).executes(run);
    }

    /** A command that needs a further word: without or with a wrong one, the help of its {@code topic} is shown. */
    public static LiteralArgumentBuilder<FabricClientCommandSource> group(String name, String topic, String... siblings) {
        return literal(name).executes(ctx -> Commands.help(topic)).then(other(topic, siblings));
    }

    /** A command that names a player; the online players are suggested. Without a name: the help of {@code topic}. */
    public static LiteralArgumentBuilder<FabricClientCommandSource> player(String name, String topic, Consumer<String> run) {
        return literal(name).executes(ctx -> Commands.help(topic))
                .then(ClientCommands.argument("player", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            var connection = Minecraft.getInstance().getConnection();
                            if (connection != null) connection.getOnlinePlayers().forEach(p -> builder.suggest(p.getProfile().name()));
                            return builder.buildFuture();
                        })
                        .executes(ctx -> {
                            run.accept(com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "player"));
                            return 1;
                        }));
    }

    /**
     * A hidden command word, there only while {@code right} holds. It intentionally is an argument that accepts only this one
     * word, not a Brigadier literal: Brigadier prefers an existing literal over every fallback argument before it looks at its
     * requirement. Then a player without the right would get a syntax error that the game would pass to the server, instead of
     * our own help.
     */
    public static RequiredArgumentBuilder<FabricClientCommandSource, String> hidden(String name, BooleanSupplier right) {
        HIDDEN.put(name, right);
        return ClientCommands.argument(name, new ExactWord(name)).requires(source -> right.getAsBoolean())
                .suggests((ctx, builder) -> {
                    // Brigadier itself does not filter client-completion suggestions by the requirement.
                    if (right.getAsBoolean() && name.startsWith(builder.getRemainingLowerCase())) builder.suggest(name);
                    return builder.buildFuture();
                });
    }

    /** Catches whatever nothing else understands, so that it gets the help instead of going to the server. */
    public static RequiredArgumentBuilder<FabricClientCommandSource, String> other(String topic, String... siblings) {
        Set<String> words = Set.of(siblings);
        return ClientCommands.argument("other", new Fallback(words::contains)).executes(ctx -> Commands.help(topic));
    }

    /**
     * The catch-all of a level, built after all its command words are there: it leaves each of them to the real command, the
     * hidden ones only while their right holds. So a new word needs no list anywhere.
     */
    static RequiredArgumentBuilder<FabricClientCommandSource, String> rest(String topic, LiteralArgumentBuilder<FabricClientCommandSource> level) {
        Set<String> words = new HashSet<>();
        Map<String, BooleanSupplier> hidden = new HashMap<>();
        for (CommandNode<FabricClientCommandSource> node : level.getArguments()) {
            if (node instanceof LiteralCommandNode<?>) words.add(node.getName());
            else if (HIDDEN.containsKey(node.getName())) hidden.put(node.getName(), HIDDEN.get(node.getName()));
        }
        return ClientCommands.argument("other", new Fallback(first -> {
            if (words.contains(first)) return true;
            BooleanSupplier right = hidden.get(first);
            return right != null && right.getAsBoolean();
        })).executes(ctx -> Commands.help(topic));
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
}
