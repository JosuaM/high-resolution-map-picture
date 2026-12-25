package io.github.josuam.milosmap.stats;

import java.util.List;
import java.util.Locale;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Namen, Zahlen und Symbole zu den Werten des Stats-Servers. */
final class Labels {
    /** Die Gesamtwerte, die der Server führt ({@code sum:<name>}). */
    static final List<String> SUMS = List.of("spielzeit", "playtime", "aktiv30", "spielzeit30", "abgebaut", "erlegt", "weg", "xp", "level",
            "hergestellt", "benutzt", "spruenge", "tode", "aktiv");
    static final List<String> SKILLS = List.of("combat", "fishing", "foraging", "mining", "woodcutting");

    private Labels() {}

    /** Name eines Blocks, Gegenstands oder einer Kreatur in der Sprache des Spiels. */
    static Component thing(String id) {
        Identifier key = Identifier.tryParse(id);
        if (key != null) {
            var block = BuiltInRegistries.BLOCK.getOptional(key);
            if (block.isPresent()) return block.get().getName();
            var item = BuiltInRegistries.ITEM.getOptional(key);
            if (item.isPresent()) return new ItemStack(item.get()).getHoverName();
            var entity = BuiltInRegistries.ENTITY_TYPE.getOptional(key);
            if (entity.isPresent()) return entity.get().getDescription();
        }
        return Component.literal(io.github.josuam.milosmap.feature.Text.plain(id.substring(id.indexOf(':') + 1).replace('_', ' '), 40));
    }

    static ItemStack icon(String id) {
        Identifier key = Identifier.tryParse(id);
        return key == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(key).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    /** Zu einem Schlüssel wie {@code sum:abgebaut}, {@code surf:mining_experience} oder {@code mined:minecraft:stone}. */
    static Component of(String key) {
        if (key.startsWith("sum:")) return Component.translatable("milosmap_stats.sum." + key.substring(4));
        if (key.startsWith("surf:")) {
            String skill = key.substring(5).replaceAll("_(experience|level)$", "");
            return Component.translatable("milosmap_stats.skill_xp", Component.translatable("milosmap_stats.skill." + skill));
        }
        if (key.startsWith("event:")) return Component.translatable("milosmap_stats.an_event");
        int i = key.indexOf(':');
        return Component.translatable("milosmap_stats.kind." + key.substring(0, i), thing(key.substring(i + 1)));
    }

    static String number(long n) {
        return String.format(Locale.GERMANY, "%,d", n);
    }

    static String value(String key, long v) {
        if (key.equals("sum:spielzeit") || key.equals("sum:playtime") || key.equals("sum:aktiv30") || key.equals("sum:spielzeit30") || key.equals("sum:aktiv")) return time(v);
        if (key.equals("sum:weg") || key.endsWith("_one_cm")) return v >= 100_000 ? String.format(Locale.GERMANY, "%,.1f km", v / 100_000.0) : number(v / 100) + " m";
        return number(v);
    }

    static String time(long seconds) {
        long hours = seconds / 3600, minutes = seconds % 3600 / 60;
        return hours > 0 ? number(hours) + " h " + minutes + " min" : minutes + " min";
    }
}
