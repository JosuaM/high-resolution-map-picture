package io.github.josuam.highresmap.friends;

import io.github.josuam.highresmap.HighResMapClient;
import java.lang.reflect.InvocationTargetException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.ResourceKey;

/**
 * Liest die Standorte, die Xaeros Server-Gegenstück dem Client schickt (Freunde, Teams), aus Xaero Minimap und World Map.
 * Nur lesen, was schon im Client liegt: nichts anmelden, nichts senden. Über Reflection, die Mod braucht Xaero nicht.
 */
final class XaeroFriends {
    /** Ein Weg zur Liste: Sitzung holen, dann der Reihe nach diese Methoden. */
    private record Source(String mod, String session, List<String> path, String dimension) {}

    private static final List<Source> SOURCES = List.of(
            new Source("xaerominimap", "xaero.common.XaeroMinimapSession",
                    List.of("getMinimapProcessor", "getSyncedTrackedPlayerManager", "getPlayers"), "getDimensionKey"),
            new Source("xaeroworldmap", "xaero.map.WorldMapSession",
                    List.of("getMapProcessor", "getClientSyncedTrackedPlayerManager", "getPlayers"), "getDimension"));

    /** Quellen, die nicht passen (andere Xaero-Fassung), werden nicht weiter versucht. */
    private final Map<String, Boolean> broken = new LinkedHashMap<>();

    static boolean installed() {
        return SOURCES.stream().anyMatch(s -> FabricLoader.getInstance().isModLoaded(s.mod));
    }

    Iterable<FriendsFeature.Friend> read() {
        Map<UUID, FriendsFeature.Friend> found = new LinkedHashMap<>();
        for (Source source : SOURCES) {
            if (broken.containsKey(source.mod) || !FabricLoader.getInstance().isModLoaded(source.mod)) continue;
            try {
                Object at = Class.forName(source.session).getMethod("getCurrentSession").invoke(null);
                for (String step : source.path) {
                    if (at == null) break;
                    at = call(at, step);
                }
                if (!(at instanceof Iterable<?> players)) continue;
                for (Object player : players) {
                    UUID id = (UUID) call(player, "getId");
                    String dimension = ((ResourceKey<?>) call(player, source.dimension)).identifier().toString();
                    found.putIfAbsent(id, new FriendsFeature.Friend(id, (double) call(player, "getX"), (double) call(player, "getZ"), dimension));
                }
            } catch (ReflectiveOperationException | LinkageError | ClassCastException | NullPointerException e) {
                broken.put(source.mod, true);
                HighResMapClient.LOG.warn("Cannot read friends from {}", source.mod, e);
            }
        }
        return found.values();
    }

    private static Object call(Object on, String name) throws NoSuchMethodException, IllegalAccessException, InvocationTargetException {
        return on.getClass().getMethod(name).invoke(on);
    }
}
