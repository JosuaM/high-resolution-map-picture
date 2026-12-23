package io.github.josuam.highresmap.inbox;

import com.google.gson.JsonObject;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.feature.Text;
import io.github.josuam.highresmap.share.Members;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

/**
 * Tickets vom Inselbot: eine Meldung mit {@code daten.ticket}, die der Server nur dem Team gibt. Jede Ticket-Nummer wird
 * einmal in den Chat geschrieben, auch über Neustarts; nur als reiner Text, nichts darin ist anklickbar oder wird ausgeführt.
 */
final class Tickets {
    private static final int REMEMBERED = 300;

    private Set<String> told;

    private static Path file() {
        return FabricLoader.getInstance().getGameDir().resolve("high-resolution-map-picture").resolve("tickets-gemeldet.txt");
    }

    void tell(List<JsonObject> notices) {
        String role = Members.role();
        if (!"besitzer".equals(role) && !"team".equals(role)) return;
        boolean changed = false;
        for (JsonObject notice : notices) {
            try {
                JsonObject data = notice.getAsJsonObject("daten");
                if (data == null || !data.has("ticket")) continue;
                JsonObject ticket = data.getAsJsonObject("ticket");
                String id = ticket.get("id").getAsString();
                if (told().contains(id)) continue;
                show(data, ticket);
                told.add(id);
                changed = true;
            } catch (RuntimeException e) {
                // Eine unlesbare Meldung hält die anderen nicht auf.
                HighResMapClient.LOG.warn("Unreadable ticket notice", e);
            }
        }
        if (changed) save();
    }

    private static void show(JsonObject data, JsonObject ticket) {
        String kind = field(ticket, "art", 40), from = field(ticket, "discordName", 60), minecraft = field(ticket, "minecraftName", 32);
        if (!minecraft.isEmpty() && "angabe".equals(field(ticket, "minecraftQuelle", 16)))
            minecraft = Component.translatable("hrmp_inbox.ticket.unchecked", minecraft).getString();
        Component head = minecraft.isEmpty() ? Component.translatable("hrmp_inbox.ticket", kind, from)
                : Component.translatable("hrmp_inbox.ticket.named", kind, from, minecraft);
        HighResMapClient.chat(HighResMapClient.prefixed(head.copy().withStyle(ChatFormatting.GOLD)));
        String text = field(data, "text", 1000);
        if (!text.isBlank()) HighResMapClient.chat(Component.literal(text));
    }

    private static String field(JsonObject from, String name, int most) {
        return from.has(name) && !from.get(name).isJsonNull() ? Text.plain(from.get(name).getAsString(), most) : "";
    }

    private Set<String> told() {
        if (told != null) return told;
        told = new LinkedHashSet<>();
        try {
            told.addAll(Files.readAllLines(file(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            // Noch keine Datei: nichts gemeldet.
        }
        return told;
    }

    private void save() {
        List<String> ids = new ArrayList<>(told);
        while (ids.size() > REMEMBERED) told.remove(ids.remove(0));
        try {
            Files.createDirectories(file().getParent());
            Files.write(file(), ids, StandardCharsets.UTF_8);
        } catch (IOException e) {
            HighResMapClient.LOG.warn("Cannot remember told tickets", e);
        }
    }
}
