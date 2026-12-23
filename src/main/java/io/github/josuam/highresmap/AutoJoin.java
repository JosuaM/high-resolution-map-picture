package io.github.josuam.highresmap;

import io.github.josuam.highresmap.core.AutoJoinRule;
import io.github.josuam.highresmap.share.ShareClient;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

/**
 * „Beim Start verbinden“, wie der Schnellstart eines Launchers: nur wenn du es selbst eingestellt hast (Standard aus), einmal
 * nach dem Spielstart, mit ein paar Sekunden zum Abbrechen, und nie nach Kick oder Abbruch ({@link AutoJoinRule}).
 */
public final class AutoJoin {
    public record Server(String name, String address) {}

    private static final int MOST = 8;
    private static AutoJoinRule rule = new AutoJoinRule();

    private AutoJoin() {}

    static void tick(Minecraft mc) {
        var screen = mc.gui.screen();
        AutoJoinRule.Seen seen = mc.level != null || screen instanceof ConnectScreen || screen instanceof DisconnectedScreen ? AutoJoinRule.Seen.GAME
                : screen instanceof TitleScreen && mc.gui.overlay() == null ? AutoJoinRule.Seen.TITLE : AutoJoinRule.Seen.OTHER;
        if (!rule.due(seen) || !Settings.enabled || Settings.autojoin.isEmpty()) return;
        if (!ServerAddress.isValidAddress(Settings.autojoin)) return;
        mc.setScreenAndShow(new AutoJoinScreen(screen, Settings.autojoin));
    }

    /** Only the game test: as right after the start of the game. */
    public static void restartForTest() {
        rule = new AutoJoinRule();
    }

    /** Connects now, the same way the list of servers does. */
    static void join(net.minecraft.client.gui.screens.Screen parent, String address) {
        Minecraft mc = Minecraft.getInstance();
        ServerList list = new ServerList(mc);
        list.load();
        ServerData data = null;
        for (int i = 0; i < list.size(); i++) if (list.get(i).ip.equalsIgnoreCase(address)) data = list.get(i);
        if (data == null) data = new ServerData(address, address, ServerData.Type.OTHER);
        ConnectScreen.startConnecting(parent, mc, ServerAddress.parseString(address), data, false, null);
    }

    /** The servers to choose from: the one you are on first, then your list of servers. */
    public static List<Server> servers() {
        List<Server> servers = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        ServerData now = mc.getCurrentServer();
        if (now != null && mc.level != null && now.ip != null) servers.add(new Server(now.name, now.ip.trim()));
        ServerList list = new ServerList(mc);
        list.load();
        for (int i = 0; i < list.size() && servers.size() < MOST; i++) {
            ServerData data = list.get(i);
            if (servers.stream().noneMatch(s -> s.address().equalsIgnoreCase(data.ip))) servers.add(new Server(data.name, data.ip));
        }
        return servers;
    }

    /** {@code ""}: off. */
    public static void set(String address) {
        Settings.autojoin = address.trim();
        Settings.save();
    }

    /** {@code /map autojoin}: the server you are on; without one, what is set. */
    public static int commandHere() {
        String here = Minecraft.getInstance().level == null ? null : ShareClient.currentServer();
        if (here != null && !"test".equals(here)) return command(here);
        return tell(Settings.autojoin.isEmpty() ? Component.translatable("high_resolution_map_picture.msg.autojoin_off")
                : Component.translatable("high_resolution_map_picture.msg.autojoin_on", Settings.autojoin));
    }

    /** {@code /map autojoin <server>|off}. */
    public static int command(String server) {
        String address = server.trim();
        if (address.equalsIgnoreCase("off")) {
            set("");
            return tell(Component.translatable("high_resolution_map_picture.msg.autojoin_off"));
        }
        if (!ServerAddress.isValidAddress(address)) return tell(Component.translatable("high_resolution_map_picture.msg.autojoin_bad", address));
        set(address);
        return tell(Component.translatable("high_resolution_map_picture.msg.autojoin_on", address));
    }

    private static int tell(Component text) {
        HighResMapClient.chat(HighResMapClient.prefixed(text));
        return 1;
    }
}
