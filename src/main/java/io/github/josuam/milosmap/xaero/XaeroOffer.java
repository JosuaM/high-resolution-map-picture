package io.github.josuam.milosmap.xaero;

import static io.github.josuam.milosmap.commands.Cmd.literal;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.milosmap.MilosMapClient;
import io.github.josuam.milosmap.Settings;
import io.github.josuam.milosmap.core.MapStore;
import io.github.josuam.milosmap.core.XaeroImport;
import io.github.josuam.milosmap.feature.Feature;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Beim ersten Mal auf einem Server: Gibt es von ihm schon eine Karte von Xaero, fragt die Mod im Chat, ob sie sie
 * übernehmen soll. Gefragt wird je Server nur einmal; übernommen wird erst auf Klick.
 */
public final class XaeroOffer implements Feature {
    /** So lange nach dem Betreten warten, damit die Frage nicht in der Begrüßung des Servers untergeht. */
    private static final int WAIT = 100;

    private MapStore seen;
    private int ticks;
    private CompletableFuture<Boolean> search;

    private static String key(MapStore store) {
        return "xaero.offered." + store.root().getFileName();
    }

    @Override
    public void tick(Minecraft mc) {
        MapStore store = MilosMapClient.store();
        if (store != seen) {
            seen = store;
            ticks = 0;
            search = null;
        }
        if (store == null || mc.player == null || !Settings.view || Settings.option(key(store), null) != null) return;
        if (++ticks == WAIT) {
            // Die Ordner von Xaero liegen auf der Platte: nicht im Spielthread suchen.
            search = CompletableFuture.supplyAsync(() -> !MilosMapClient.xaeroMaps().isEmpty());
        }
        if (search == null || !search.isDone() || mc.gui.screen() != null) return;
        boolean found = !search.isCompletedExceptionally() && search.join();
        search = null;
        if (!found) return;
        Settings.setOption(key(store), "asked");
        MutableComponent line = Component.translatable("milos_map.xaero.offer").append(" ")
                .append(button("milos_map.xaero.offer.yes", "/map xaeroimport", ChatFormatting.GREEN)).append(" ")
                .append(button("milos_map.xaero.offer.no", "/map xaeroimport no", ChatFormatting.GRAY));
        MilosMapClient.chat(MilosMapClient.prefixed(line));
    }

    private static MutableComponent button(String label, String command, ChatFormatting color) {
        return Component.literal("[").append(Component.translatable(label)).append("]")
                .withStyle(style -> style.withColor(color).withUnderlined(true).withClickEvent(new ClickEvent.RunCommand(command)));
    }

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(literal("xaeroimport").executes(ctx -> {
            MilosMapClient.startXaeroImport();
            return 1;
        }).then(literal("no").executes(ctx -> {
            MilosMapClient.chat(MilosMapClient.prefixed(Component.translatable("milos_map.xaero.offer.later")));
            return 1;
        })));
    }
}
