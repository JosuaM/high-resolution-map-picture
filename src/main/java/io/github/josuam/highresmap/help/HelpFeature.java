package io.github.josuam.highresmap.help;

import com.google.gson.JsonObject;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.Requests;
import io.github.josuam.highresmap.feature.Text;
import io.github.josuam.highresmap.share.Activity;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;

/**
 * Stirbst du, während du länger nichts bewegt hast, ruft die Mod nach einem Countdown im Chat die Mitglieder der Karte um
 * Hilfe; jede Bewegung bricht das ab. Der Ruf geht nur über den Kartenserver, nie als Nachricht an den Minecraft-Server.
 */
public final class HelpFeature implements Feature {
    /** So lange vorher muss alles still gewesen sein, und so lange läuft der Countdown. */
    static final int IDLE_SECONDS = 10, COUNTDOWN_SECONDS = 20;
    private static CompletableFuture<JsonObject> death;
    private static long startedAt;
    private static int ticks;
    private static double mouseX, mouseY;
    private final Set<String> told = new HashSet<>();

    public static boolean enabled() { return !"off".equals(Settings.option("help", "on")); }

    /** Der Todespunkt wurde gerade gemeldet; {@code answer}: was der Kartenserver daraus gemacht hat. */
    public static void died(CompletableFuture<JsonObject> answer) {
        if (!enabled() || answer == null || Activity.idleSeconds() < IDLE_SECONDS) return;
        death = answer;
        startedAt = System.nanoTime();
        ticks = 0;
        say(Component.translatable("high_resolution_map_picture.help_call.start", COUNTDOWN_SECONDS).withStyle(ChatFormatting.YELLOW));
    }

    @Override
    public void tick(Minecraft mc) {
        if (death == null) return;
        ticks++;
        double x = mc.mouseHandler.getScaledXPos(mc.getWindow()), y = mc.mouseHandler.getScaledYPos(mc.getWindow());
        // Beim Todesbildschirm springt der Zeiger erst in die Mitte: erst danach zählt seine Bewegung.
        if (ticks <= 10) {
            mouseX = x;
            mouseY = y;
        }
        boolean moved = System.nanoTime() - Activity.lastInput() < System.nanoTime() - startedAt || Math.abs(x - mouseX) + Math.abs(y - mouseY) > 2;
        if (moved) {
            death = null;
            say(Component.translatable("high_resolution_map_picture.help_call.cancelled").withStyle(ChatFormatting.GREEN));
            return;
        }
        long left = COUNTDOWN_SECONDS - (System.nanoTime() - startedAt) / 1_000_000_000L;
        if (left > 0) {
            if (ticks % 20 == 0 && (left == 10 || left <= 5)) {
                say(Component.translatable("high_resolution_map_picture.help_call.left", left).withStyle(ChatFormatting.YELLOW));
            }
            return;
        }
        CompletableFuture<JsonObject> answer = death;
        death = null;
        answer.whenComplete((result, failure) -> mc.execute(() -> send(result)));
    }

    private static void send(JsonObject result) {
        if (result == null || !result.has("objekt") || !result.get("objekt").isJsonObject()) {
            say(Component.translatable("high_resolution_map_picture.help_call.failed").withStyle(ChatFormatting.RED));
            return;
        }
        Requests.send(Requests.request("hilfe", "death", result.getAsJsonObject("objekt")),
                done -> say(Component.translatable("high_resolution_map_picture.help_call.sent").withStyle(ChatFormatting.YELLOW)),
                problem -> say(Component.translatable("high_resolution_map_picture.help_call.failed").append(" ").append(problem).withStyle(ChatFormatting.RED)));
    }

    /** Ein Hilferuf eines anderen kommt an. */
    @Override
    public void object(JsonObject event) {
        try {
            if (!event.has("objekt") || !event.get("objekt").isJsonObject()) return;
            JsonObject object = event.getAsJsonObject("objekt");
            if (!"death".equals(object.get("typ").getAsString())) return;
            JsonObject data = object.getAsJsonObject("daten");
            if (!data.has("hilfeAm") || System.currentTimeMillis() - Instant.parse(data.get("hilfeAm").getAsString()).toEpochMilli() > 300_000L) return;
            JsonObject who = data.getAsJsonObject("spieler");
            Minecraft mc = Minecraft.getInstance();
            if (who.get("id").getAsString().replace("-", "").equalsIgnoreCase(mc.getUser().getProfileId().toString().replace("-", ""))) return;
            if (!told.add(object.get("id").getAsString())) return;
            String where = data.get("x").getAsInt() + " " + data.get("y").getAsInt() + " " + data.get("z").getAsInt();
            say(Component.translatable("high_resolution_map_picture.help_call.from", Text.plain(who.get("name").getAsString(), 32), where,
                    data.get("dimension").getAsString()).withStyle(ChatFormatting.RED));
            if (mc.player != null) mc.player.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1f, 1f);
        } catch (RuntimeException e) {
            HighResMapClient.LOG.warn("Unreadable help call", e);
        }
    }

    @Override
    public void disconnected() {
        death = null;
    }

    private static void say(MutableComponent text) {
        HighResMapClient.chat(HighResMapClient.prefixed(text));
    }
}
