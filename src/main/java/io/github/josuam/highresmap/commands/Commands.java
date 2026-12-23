package io.github.josuam.highresmap.commands;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.Features;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * The few {@code /map} commands that are not easier in the panel, one class per topic. Managing is only suggested while the
 * connected map server has recognised the player as owner or team, and the lobby command only with the admin key.
 */
public final class Commands {
    private Commands() {}

    public static LiteralArgumentBuilder<FabricClientCommandSource> map() {
        LiteralArgumentBuilder<FabricClientCommandSource> map = Cmd.literal("map")
                .executes(ctx -> { HighResMapClient.requestMap("menu"); return 1; });
        LiteralArgumentBuilder<FabricClientCommandSource> help = Cmd.literal("help").executes(ctx -> help("all"));
        TeamCommands.helpTopics(help);
        help.then(Cmd.rest("all", help));
        map.then(help);
        ShareCommands.register(map);
        GeneralCommands.register(map);
        for (Feature feature : Features.all()) feature.commands(map);
        // Last, so that everything above wins: anything else gets the overview instead of going to the server.
        map.then(Cmd.rest("all", map));
        return map;
    }

    /** The help of a topic in the chat; {@code all} also lists what only some players have. */
    public static int help(String topic) {
        MutableComponent text = Component.translatable("high_resolution_map_picture.help." + topic);
        if (topic.equals("all")) {
            TeamCommands.helpRights(text);
            Features.each(feature -> feature.help(text));
        }
        HighResMapClient.chat(text);
        return 1;
    }
}
