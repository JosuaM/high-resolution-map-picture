package io.github.josuam.milosmap.radar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.animal.golem.AbstractGolem;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.player.Player;

/**
 * Die Kreaturen um dich herum, so wie dieser Client sie ohnehin kennt. Spieler gehören nicht dazu (sie erscheinen nur, wenn sie
 * ihren Standort teilen), Unsichtbare auch nicht. Rein zum Ansehen.
 */
public final class Radar {
    /** Eine Kreatur an der Stelle, an der sie gerade steht. */
    public record Spot(Entity entity, RadarSettings.Kind kind, double x, double z) {}

    private static final int MOST = 150;

    private Radar() {}

    /** Die gewünschten und erlaubten Kreaturen der Welt, in der du bist; die nächsten zuletzt, damit sie obenauf liegen. */
    public static List<Spot> around() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !RadarSettings.on()) return List.of();
        int height = RadarSettings.height();
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        List<Spot> spots = new ArrayList<>();
        for (Entity entity : mc.level.entitiesForRendering()) {
            RadarSettings.Kind kind = kind(entity);
            if (kind == null || RadarSettings.forbidden(kind) || !RadarSettings.shows(kind)) continue;
            if (entity.isRemoved() || !entity.isAlive() || entity.isInvisible() || entity.isInvisibleTo(mc.player)) continue;
            if (height > 0 && Math.abs(entity.getY() - mc.player.getY()) > height) continue;
            var at = entity.getPosition(partial);
            spots.add(new Spot(entity, kind, at.x, at.z));
        }
        spots.sort(Comparator.comparingDouble((Spot s) -> s.entity().distanceToSqr(mc.player)).reversed());
        return spots.size() > MOST ? spots.subList(spots.size() - MOST, spots.size()) : spots;
    }

    private static RadarSettings.Kind kind(Entity entity) {
        if (entity instanceof ItemEntity) return RadarSettings.Kind.ITEMS;
        if (!(entity instanceof LivingEntity) || entity instanceof Player || entity instanceof ArmorStand) return null;
        // Zuerst die Feinde: ein Shulker ist auch ein Golem.
        if (entity instanceof Enemy || entity.getType().getCategory() == MobCategory.MONSTER) return RadarSettings.Kind.MONSTERS;
        if (entity instanceof AbstractVillager || entity instanceof AbstractGolem) return RadarSettings.Kind.VILLAGERS;
        return RadarSettings.Kind.ANIMALS;
    }
}
