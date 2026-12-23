package io.github.josuam.highresmap.friends;

import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.SharedMap;
import io.github.josuam.highresmap.SidePanel;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.MapView;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.world.item.component.ResolvableProfile;

/**
 * Die Ebene „Xaero-Freunde“: was Xaero dem Client über geteilte Freunde gibt, auch wenn sie nicht zum Clan gehören. Die
 * Standorte bleiben in dieser Karte; sie gehen nie an den Kartenserver (diese Leute nutzen unser System nicht).
 */
public final class FriendsFeature implements Feature {
    public record Friend(UUID id, double x, double z, String dimension) {}

    private static final String OPTION = "xaeroFriends";
    private static final int FRAME = 0xFF4FC3F7;
    private static final XaeroFriends XAERO = new XaeroFriends();
    private static Supplier<Iterable<Friend>> source = XAERO::read;
    private static boolean replaced;

    /** Für Tests ohne Xaero. */
    public static void useSource(Supplier<Iterable<Friend>> other) {
        replaced = other != null;
        source = other == null ? XAERO::read : other;
    }

    private static boolean available() {
        return replaced || XaeroFriends.installed();
    }

    private static boolean shown() {
        return !"off".equals(Settings.option(OPTION, "on"));
    }

    @Override
    public void settings(SidePanel panel) {
        if (!available()) return;
        panel.toggle("friends", "hrmp_friends.show", FriendsFeature::shown,
                () -> Settings.setOption(OPTION, shown() ? "off" : null));
    }

    @Override
    public void draw(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        if (!available() || !shown()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.player == null) return;
        // Wer schon als Mitglied auf der Karte steht, erscheint nicht zweimal.
        Set<String> members = new HashSet<>();
        String serverDimension = view.serverDimension();
        for (SharedMap.Player player : SharedMap.players())
            if (player.dimension().equals(serverDimension)) members.add(player.name().toLowerCase(Locale.ROOT));
        String dimension = Names.dimensionOf(view.layer());
        for (Friend friend : source.get()) {
            if (friend.id().equals(mc.player.getUUID())) continue;
            if (!Names.dimensionOf(MapStore.folderName(friend.dimension())).equals(dimension)) continue;
            var info = mc.getConnection().getPlayerInfo(friend.id());
            String name = info == null ? null : info.getProfile().name();
            if (name != null && members.contains(name.toLowerCase(Locale.ROOT))) continue;
            int x = (int) Math.round(view.screenX(friend.x())), z = (int) Math.round(view.screenZ(friend.z()));
            if (x < -8 || z < -8 || x > view.width() + 8 || z > view.height() + 8) continue;
            g.fill(x - 5, z - 5, x + 5, z + 5, 0xFF000000);
            g.fill(x - 4, z - 4, x + 4, z + 4, FRAME);
            PlayerFaceExtractor.extractRenderState(g, info != null ? info.getSkin()
                    : mc.playerSkinRenderCache().getOrDefault(ResolvableProfile.createUnresolved(friend.id())).playerSkin(), x - 3, z - 3, 6);
            if (name == null || Math.abs(mouseX - x) > 6 || Math.abs(mouseY - z) > 6) continue;
            int w = view.font().width(name);
            g.fill(x - w / 2 - 2, z + 7, x + w / 2 + 2, z + 17, 0xC0000000);
            g.centeredText(view.font(), name, x, z + 8, 0xFFFFFFFF);
        }
    }
}
