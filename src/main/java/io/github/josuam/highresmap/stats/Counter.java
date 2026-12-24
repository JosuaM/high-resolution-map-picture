package io.github.josuam.highresmap.stats;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import net.fabricmc.fabric.api.event.client.player.ClientPlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

/**
 * Zählt, was der Spieler selbst tut, soweit es der Client zeigt: Blöcke setzen und abbauen, Gegenstände benutzen, Kreaturen
 * erlegen, Strecke, Zeit und Erfahrung. Nur zugeschaut: kein Klick, keine Bewegung, kein Paket.
 */
final class Counter {
    /** Ein Block wird nach ½ s noch einmal angesehen (der Server kann es abgelehnt haben). */
    private static final int BLOCK_TICKS = 10, CHECKS = 400;
    /** So lange ohne eigene Eingabe gilt man als AFK. */
    private static final int AFK_TICKS = 6000;
    /** Nach Beitritt, Tod oder Weltwechsel kommt die Erfahrung erst nach: so lange nicht mitzählen. */
    private static final int SETTLE_TICKS = 60;
    /** So lange nach einem Rechtsklick gehört ein Schwund in der Hand noch dazu. */
    private static final int USE_TICKS = 10;

    private record Check(Level level, BlockPos pos, Block block, Item with, boolean placed, int due) {}

    private final Counts counts;
    private final BooleanSupplier wanted;
    private final LongSupplier clock;
    private final List<Check> checks = new ArrayList<>();
    /** Schon gezählte Tote (Nummer der Kreatur → Tick). */
    private final Map<Integer, Integer> dead = new HashMap<>();
    private final Map<String, Double> way = new HashMap<>();
    private int ticks, lastInput = -AFK_TICKS;
    private Vec3 position;
    private float yaw, pitch;
    private int keys, slot, experience = -1;
    private Item eating;
    private int eatingCount;
    private LocalPlayer body;
    private int bodySince;
    private final Hand[] hands = {new Hand(InteractionHand.MAIN_HAND), new Hand(InteractionHand.OFF_HAND)};

    /** Was zuletzt in einer Hand lag und wann damit rechts geklickt wurde. */
    private static final class Hand {
        final InteractionHand hand;
        Item item;
        int slot, count, damage, used = -USE_TICKS;

        Hand(InteractionHand hand) {
            this.hand = hand;
        }
    }

    Counter(Counts counts, BooleanSupplier wanted, LongSupplier clock) {
        this.clock = clock;
        this.counts = counts;
        this.wanted = wanted;
    }

    void init() {
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (level.isClientSide() && player == Minecraft.getInstance().player) used(hand);
            return InteractionResult.PASS;
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide() && player == Minecraft.getInstance().player) used(hand);
            if (level.isClientSide() && player == Minecraft.getInstance().player && wanted.getAsBoolean()
                    && player.getItemInHand(hand).getItem() instanceof BlockItem item) {
                for (BlockPos pos : new BlockPos[] {hit.getBlockPos(), hit.getBlockPos().relative(hit.getDirection())}) {
                    if (level.getBlockState(pos).canBeReplaced() && !level.getBlockState(pos).is(item.getBlock())) check(level, pos, item.getBlock(), item, true);
                }
            }
            return InteractionResult.PASS;
        });
        ClientPlayerBlockBreakEvents.AFTER.register((level, player, pos, state) -> {
            if (!wanted.getAsBoolean()) return;
            ItemStack tool = player.getMainHandItem();
            check(level, pos, state.getBlock(), tool.has(DataComponents.MAX_DAMAGE) ? tool.getItem() : null, false);
        });
    }

    private void check(Level level, BlockPos pos, Block block, Item with, boolean placed) {
        BlockPos at = pos.immutable();
        // Ernten und gleich neu pflanzen (oder umgekehrt): Dass man an derselben Stelle weitermachen kann, belegt das Vorige.
        for (Iterator<Check> it = checks.iterator(); it.hasNext();) {
            Check c = it.next();
            if (c.placed == placed || c.level != level || !c.pos.equals(at) || !placed && c.block != block) continue;
            it.remove();
            count(c);
        }
        // Gedrückt gehaltene Tasten melden dieselbe Stelle mehrfach: einmal reicht.
        if (checks.size() >= CHECKS || checks.stream().anyMatch(c -> c.placed == placed && c.pos.equals(at))) return;
        checks.add(new Check(level, at, block, with, placed, ticks + BLOCK_TICKS));
    }

    private void count(Check c) {
        long now = clock.getAsLong();
        counts.add(now, c.placed ? "gesetzt" : "abgebaut", id(c.block), 1);
        if (c.with != null) counts.add(now, "benutzt", id(c.with), 1);
    }

    private void used(InteractionHand hand) {
        for (Hand h : hands) if (h.hand == hand) h.used = ticks;
    }

    /**
     * Benutzt, ohne Blöcke und Essen (die zählen oben und unten): Kurz nach einem Rechtsklick wird der Stapel in der Hand
     * kleiner (Knochenmehl, Raketen, Perlen) oder das Werkzeug nutzt sich ab (Hacke, Schere, Angel, Bogen).
     */
    private void hands(Minecraft mc, LocalPlayer player, long now) {
        for (Hand h : hands) {
            ItemStack stack = player.getItemInHand(h.hand);
            int in = h.hand == InteractionHand.MAIN_HAND ? player.getInventory().getSelectedSlot() : -1;
            if (player.isUsingItem() && player.getUsedItemHand() == h.hand) h.used = ticks;
            boolean emptied = stack.isEmpty() && h.count == 1;
            if (h.item != null && in == h.slot && (stack.is(h.item) || emptied) && ticks - h.used < USE_TICKS && mc.gui.screen() == null
                    && !(h.item instanceof BlockItem) && !new ItemStack(h.item).has(DataComponents.CONSUMABLE)) {
                int less = h.count - stack.getCount();
                if (less > 0) counts.add(now, "benutzt", id(h.item), less);
                else if (less == 0 && stack.getDamageValue() > h.damage && !mc.options.keyAttack.isDown()) counts.add(now, "benutzt", id(h.item), 1);
            }
            h.item = stack.isEmpty() ? null : stack.getItem();
            h.slot = in;
            h.count = stack.getCount();
            h.damage = stack.getDamageValue();
        }
    }

    private static String id(Block block) {
        return BuiltInRegistries.BLOCK.getKey(block).toString();
    }

    private static String id(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    void reset() {
        checks.clear();
        dead.clear();
        way.clear();
        position = null;
        experience = -1;
        eating = null;
        lastInput = ticks - AFK_TICKS;
        body = null;
        for (Hand h : hands) h.item = null;
    }

    void tick(Minecraft mc) {
        ticks++;
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;
        if (body != player) {
            // Neuer Körper (Beitritt, Tod, anderer Unterserver): Erfahrung und Ort beginnen von vorn, nichts davon ist verdient.
            body = player;
            bodySince = ticks;
            position = null;
            experience = -1;
            eating = null;
            for (Hand h : hands) h.item = null;
        }
        long now = clock.getAsLong();
        for (Iterator<Check> it = checks.iterator(); it.hasNext();) {
            Check c = it.next();
            if (c.due > ticks) continue;
            it.remove();
            if (c.level != mc.level || mc.level.getBlockState(c.pos).is(c.block) != c.placed) continue;
            count(c);
        }
        input(mc, player);
        move(player, now);
        food(player, now);
        hands(mc, player, now);
        if (experience >= 0 && player.totalExperience > experience) counts.xp(now, player.totalExperience - experience);
        experience = ticks - bodySince < SETTLE_TICKS ? -1 : player.totalExperience;
        if (ticks % 20 == 0) counts.time(now, 1, ticks - lastInput < AFK_TICKS);
        if (ticks % 5 == 0) kills(mc, player, now);
    }

    /** Eine Eingabe ist eine Änderung: Blick, gedrückte Tasten, gewählter Platz. Eine festgeklemmte Taste zählt nicht. */
    private void input(Minecraft mc, LocalPlayer player) {
        var o = mc.options;
        int down = (o.keyUp.isDown() ? 1 : 0) | (o.keyDown.isDown() ? 2 : 0) | (o.keyLeft.isDown() ? 4 : 0) | (o.keyRight.isDown() ? 8 : 0)
                | (o.keyJump.isDown() ? 16 : 0) | (o.keyShift.isDown() ? 32 : 0) | (o.keyAttack.isDown() ? 64 : 0) | (o.keyUse.isDown() ? 128 : 0);
        int chosen = player.getInventory().getSelectedSlot();
        if (down != keys || chosen != slot || player.getYRot() != yaw || player.getXRot() != pitch) lastInput = ticks;
        keys = down;
        slot = chosen;
        yaw = player.getYRot();
        pitch = player.getXRot();
    }

    private void move(LocalPlayer player, long now) {
        Vec3 at = player.position(), before = position;
        position = at;
        if (before == null) return;
        Entity vehicle = player.getVehicle();
        boolean flying = player.isFallFlying() || player.getAbilities().flying, water = player.isInWater();
        double x = at.x - before.x, y = flying || water ? at.y - before.y : 0, z = at.z - before.z;
        double blocks = Math.sqrt(x * x + y * y + z * z);
        // Mehr als 20 Blöcke in einem Tick ist ein Teleport.
        if (blocks <= 0 || blocks > 20) return;
        String kind;
        if (vehicle != null) {
            String type = BuiltInRegistries.ENTITY_TYPE.getKey(vehicle.getType()).getPath();
            kind = type.contains("boat") || type.contains("raft") ? "boat" : type.contains("minecart") ? "minecart" : type;
        } else kind = player.isFallFlying() ? "aviate" : player.getAbilities().flying ? "fly" : water ? "swim" : player.isSprinting() ? "sprint"
                : player.isCrouching() ? "crouch" : "walk";
        double total = way.merge(kind, blocks * 100, Double::sum);
        if (total >= 100) {
            counts.add(now, "weg", kind, (int) total);
            way.put(kind, total - (int) total);
        }
    }

    /** Essen und Trinken: Der Vorrat nimmt ab, nachdem man ihn benutzt hat. */
    private void food(LocalPlayer player, long now) {
        if (player.isUsingItem()) {
            ItemStack stack = player.getUseItem();
            if (stack.has(DataComponents.CONSUMABLE)) {
                eating = stack.getItem();
                eatingCount = count(player, eating);
            }
            return;
        }
        if (eating != null) {
            if (count(player, eating) < eatingCount) counts.add(now, "benutzt", id(eating), 1);
            eating = null;
        }
    }

    private static int count(LocalPlayer player, Item item) {
        int n = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.getItem() == item) n += stack.getCount();
        }
        return n;
    }

    /** Erlegt: Die Kreatur stirbt, und der letzte Schaden, den der Server gemeldet hat, kam vom Spieler (auch per Pfeil). */
    private void kills(Minecraft mc, LocalPlayer player, long now) {
        dead.values().removeIf(at -> ticks - at > 200);
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity living) || living == player || living instanceof ArmorStand || !living.isDeadOrDying()
                    || dead.containsKey(living.getId())) continue;
            var damage = living.getLastDamageSource();
            if (damage == null || damage.getEntity() != player) continue;
            dead.put(living.getId(), ticks);
            counts.add(now, "erlegt", BuiltInRegistries.ENTITY_TYPE.getKey(living.getType()).toString(), 1);
        }
    }
}
