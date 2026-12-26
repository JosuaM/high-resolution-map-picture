package io.github.josuam.milosmap;

import java.util.EnumSet;
import java.util.Set;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Was der Minecraft-Server an der Mod verbietet. Er sagt es mit unsichtbaren Farbcodes in einer Systemnachricht (das kann jedes
 * Plugin und jede Funktion), so wie Xaeros Karten es auch erwarten; Xaeros eigene Codes und Wirkungen gelten deshalb mit.
 * Spieler selbst können kein Farbzeichen senden, und Spielerchat wird nicht gelesen. Gilt bis zum nächsten Weltbeitritt.
 */
public final class ServerRules {
    public enum Block { MAP, MINIMAP, RADAR, MONSTERS, ANIMALS, VILLAGERS, ITEMS, CAVE, WAYPOINTS, PLAYERS, SLIME }

    /** Der Stand aus den Nachrichten. */
    public static final class State {
        public final Set<Block> blocked = EnumSet.noneOf(Block.class);
        /** Höhlenansicht im Nether trotz Verbot erlaubt. */
        public boolean netherFair;
    }

    private static final State CHAT = new State();
    private static final Set<Block> EFFECTS = EnumSet.noneOf(Block.class);
    private static int revision;

    private ServerRules() {}

    /** Ein Wort als Folge unsichtbarer Farbzeichen. */
    public static String code(String word) {
        StringBuilder code = new StringBuilder();
        for (char c : word.toCharArray()) code.append('\u00a7').append(c);
        return code.toString();
    }

    /** Wendet die Codes einer Nachricht an. {@code true}: es hat sich etwas geändert. */
    public static boolean apply(State state, String message) {
        if (message.indexOf('\u00a7') < 0) return false;
        Set<Block> before = EnumSet.noneOf(Block.class);
        before.addAll(state.blocked);
        boolean fair = state.netherFair;
        // Zurücksetzen zuerst: eine Nachricht darf erst aufheben und dann neu verbieten.
        if (has(message, "miloreset") || has(message, "resetxaero")) {
            state.blocked.clear();
            state.netherFair = false;
        }
        if (has(message, "milonomap")) add(state, Block.MAP, Block.MINIMAP);
        if (has(message, "milonominimap") || has(message, "nominimap")) add(state, Block.MINIMAP);
        if (has(message, "milonoradar")) add(state, Block.RADAR);
        if (has(message, "milonomonsters")) add(state, Block.MONSTERS);
        if (has(message, "milonoanimals")) add(state, Block.ANIMALS);
        if (has(message, "milonovillagers")) add(state, Block.VILLAGERS);
        if (has(message, "milonoitems")) add(state, Block.ITEMS);
        if (has(message, "milonocave")) add(state, Block.CAVE);
        if (has(message, "milonowaypoints")) add(state, Block.WAYPOINTS);
        if (has(message, "milonoplayers")) add(state, Block.PLAYERS);
        if (has(message, "milonoslime")) add(state, Block.SLIME);
        if (has(message, "milofair") || has(message, "fairxaero")) add(state, Block.RADAR, Block.CAVE, Block.SLIME);
        if (has(message, "milonetherfair") || has(message, "xaerommnetherisfair") || has(message, "xaerowmnetherisfair")) state.netherFair = true;
        return !before.equals(state.blocked) || fair != state.netherFair;
    }

    private static boolean has(String message, String word) {
        return message.contains(code(word));
    }

    private static void add(State state, Block... blocks) {
        for (Block block : blocks) state.blocked.add(block);
    }

    /** Wirkungen, mit denen ein Server Xaeros Funktionen sperrt; nach ihrer Kennung. */
    private static Block effect(String id) {
        return switch (id) {
            case "xaerominimap:no_minimap" -> Block.MINIMAP;
            case "xaerominimap:no_entity_radar" -> Block.RADAR;
            case "xaerominimap:no_waypoints" -> Block.WAYPOINTS;
            case "xaerominimap:no_cave_maps", "xaeroworldmap:no_cave_maps" -> Block.CAVE;
            case "xaeroworldmap:no_world_map" -> Block.MAP;
            default -> null;
        };
    }

    static void init() {
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (apply(CHAT, message.getString())) changed();
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> reset());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
    }

    private static void reset() {
        CHAT.blocked.clear();
        CHAT.netherFair = false;
        EFFECTS.clear();
        revision++;
    }

    static void tick(Minecraft mc) {
        Set<Block> now = EnumSet.noneOf(Block.class);
        if (mc.player != null) {
            for (var active : mc.player.getActiveEffects()) {
                Block block = active.getEffect().unwrapKey().map(key -> effect(key.identifier().toString())).orElse(null);
                if (block != null) now.add(block);
            }
        }
        if (now.equals(EFFECTS)) return;
        EFFECTS.clear();
        EFFECTS.addAll(now);
        changed();
    }

    private static void changed() {
        revision++;
        Set<Block> all = EnumSet.noneOf(Block.class);
        all.addAll(CHAT.blocked);
        all.addAll(EFFECTS);
        if (all.isEmpty() || !Settings.enabled) return;
        StringBuilder names = new StringBuilder();
        for (Block block : all) {
            if (names.length() > 0) names.append(", ");
            names.append(Component.translatable("milos_map.rules." + block.name().toLowerCase(java.util.Locale.ROOT)).getString());
        }
        MilosMapClient.chat(MilosMapClient.prefixed(Component.translatable("milos_map.rules.blocked", names.toString())));
    }

    /** Zählt jede Änderung, für Zwischenspeicher. */
    public static int revision() {
        return revision;
    }

    public static boolean blocked(Block block) {
        return CHAT.blocked.contains(block) || EFFECTS.contains(block);
    }

    /** Ob die Ansicht unter einer Decke oder zwischen zwei Höhen gesperrt ist. */
    public static boolean caveBlocked(boolean nether) {
        return blocked(Block.CAVE) && !(nether && CHAT.netherFair);
    }
}
