package io.github.josuam.milosmap.commands;

import static io.github.josuam.milosmap.commands.Cmd.leaf;
import static io.github.josuam.milosmap.commands.Cmd.literal;
import static io.github.josuam.milosmap.commands.Cmd.other;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.milosmap.AutoJoin;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.core.Changelog;
import io.github.josuam.milosmap.update.Updater;
import io.github.josuam.milosmap.share.ShareClient;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Die Mod selbst: {@code on, off, status, version, changelog, reset, mini, autojoin}. */
final class GeneralCommands {
    private GeneralCommands() {}

    static void register(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(leaf("on", ctx -> { MilosMapClient.setEnabled(true); return 1; }))
                .then(leaf("off", ctx -> { MilosMapClient.setEnabled(false); return 1; }))
                .then(leaf("status", ctx -> { MilosMapClient.chat(MilosMapClient.prefixed(ShareClient.status())); return 1; }))
                .then(leaf("version", ctx -> { ShareClient.versionCommand(); return 1; }))
                .then(leaf("changelog", ctx -> changelog()))
                .then(leaf("update", ctx -> { Updater.install(); return 1; }))
                .then(leaf("reset", ctx -> { MilosMapClient.reset(); return 1; }))
                .then(literal("mini")
                        .executes(ctx -> mini(!Settings.mini))
                        .then(leaf("on", ctx -> mini(true)))
                        .then(leaf("off", ctx -> mini(false)))
                        .then(other("all", "on", "off")))
                .then(literal("autojoin")
                        .executes(ctx -> AutoJoin.commandHere())
                        .then(ClientCommands.argument("server", StringArgumentType.greedyString())
                                .suggests((ctx, builder) -> {
                                    builder.suggest("off");
                                    AutoJoin.servers().forEach(server -> builder.suggest(server.address()));
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> AutoJoin.command(StringArgumentType.getString(ctx, "server")))));
    }

    private static int mini(boolean on) {
        MilosMapClient.setMini(on);
        MilosMapClient.chat(MilosMapClient.prefixed(Component.translatable(on ? "milos_map.msg.mini_on" : "milos_map.msg.mini_off")));
        return 1;
    }

    /** Was die letzte Fassung mit neuen Funktionen gebracht hat ({@code CHANGELOG.md}, mit in die Mod gepackt). */
    private static int changelog() {
        Changelog.Entry entry = null;
        try (var in = GeneralCommands.class.getResourceAsStream("/changelog-milos-map.md")) {
            if (in != null) entry = Changelog.latestMajor(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            MilosMapClient.LOG.warn("Could not read the changelog", e);
        }
        if (entry == null) {
            MilosMapClient.chat(MilosMapClient.prefixed(Component.translatable("milos_map.changelog.none")));
            return 1;
        }
        MutableComponent text = Component.translatable("milos_map.changelog.title", entry.version()).withStyle(ChatFormatting.GREEN);
        for (String line : entry.lines()) text.append(Component.literal("\n• " + line).withStyle(ChatFormatting.WHITE));
        MilosMapClient.chat(text);
        return 1;
    }
}
