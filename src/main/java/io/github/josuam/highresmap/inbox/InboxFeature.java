package io.github.josuam.highresmap.inbox;

import static io.github.josuam.highresmap.commands.Cmd.hidden;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.share.Members;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Das Postfach: ein knapper Chat-Hinweis bei neuen Nachrichten, {@code /map mail}, und die Tickets fürs Team. */
public final class InboxFeature implements Feature {
    /** Schon gemeldete Nachrichten; beim nächsten Verbinden wird wieder an Ungelesenes erinnert. */
    private final Set<String> announced = new HashSet<>();
    private final Tickets tickets = new Tickets();
    private int ticks;

    static String me() {
        return Mail.key(Minecraft.getInstance().getUser().getProfileId().toString());
    }

    @Override
    public void tick(Minecraft mc) {
        if (++ticks % 20 != 0 || mc.player == null || Members.role() == null || !Members.objects().complete()) return;
        List<Mail.Message> fresh = Mail.received(Members.objects().of("inbox"), me()).stream()
                .filter(m -> !m.read() && !announced.contains(m.id())).toList();
        if (!fresh.isEmpty()) {
            fresh.forEach(m -> announced.add(m.id()));
            MutableComponent text = fresh.size() == 1 ? Component.translatable("hrmp_inbox.new_one", fresh.get(0).from().name())
                    : Component.translatable("hrmp_inbox.new_many", fresh.size());
            HighResMapClient.chat(HighResMapClient.prefixed(text.withStyle(ChatFormatting.AQUA)));
        }
        tickets.tell(Members.objects().of("notice"));
    }

    @Override
    public void disconnected() {
        announced.clear();
    }

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(hidden("mail", () -> Members.role() != null).executes(ctx -> {
            HighResMapClient.requestMap("inbox");
            return 1;
        }));
    }

    @Override
    public void help(MutableComponent text) {
        if (Members.role() != null) text.append("\n").append(Component.translatable("hrmp_inbox.help"));
    }
}
