package io.github.josuam.highresmap.waypoints;

import java.util.Locale;
import io.github.josuam.highresmap.HighResMapClient;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/**
 * Xaeros Minimap über Reflection: die Mod braucht sie weder zum Bauen noch zum Laufen. Passt eine Xaero-Fassung nicht,
 * steht das einmal im Log, und „In Xaero“ verschwindet; alles andere geht weiter.
 */
final class XaeroMinimap implements Minimap {
    private static boolean broken;

    private interface Call<T> {
        T run() throws ReflectiveOperationException;
    }

    private <T> T safe(Call<T> call, T otherwise) {
        if (broken || !FabricLoader.getInstance().isModLoaded("xaerominimap") && !FabricLoader.getInstance().isModLoaded("xaerominimapfair")) return otherwise;
        try {
            T result = call.run();
            return result == null ? otherwise : result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            broken = true;
            HighResMapClient.LOG.warn("Waypoints cannot be put into this version of Xaero's Minimap", e);
            return otherwise;
        }
    }

    private static Object call(Object on, String name, Object... args) throws ReflectiveOperationException {
        for (Method method : on.getClass().getMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
            if (fits(method.getParameterTypes(), args)) return method.invoke(on, args);
        }
        throw new NoSuchMethodException(on.getClass().getName() + "." + name);
    }

    private static boolean fits(Class<?>[] wanted, Object[] args) {
        for (int i = 0; i < args.length; i++) {
            Class<?> type = wanted[i] == boolean.class ? Boolean.class : wanted[i] == int.class ? Integer.class : wanted[i];
            if (args[i] != null && !type.isInstance(args[i])) return false;
        }
        return true;
    }

    private static Object session() throws ReflectiveOperationException {
        Object module = Class.forName("xaero.hud.minimap.BuiltInHudModules").getField("MINIMAP").get(null);
        return call(module, "getCurrentSession");
    }

    /**
     * Die Welt, in die ein neuer Wegpunkt hier gehört: die selbst gewählte, wenn sie zu dieser Dimension gehört, sonst
     * die, die Xaero von sich aus nimmt (im Wegpunkte-Fenster kann man auch eine andere Dimension ansehen).
     */
    private static Object here() throws ReflectiveOperationException {
        Object session = session();
        if (session == null) return null;
        Object manager = call(session, "getWorldManager");
        Object auto = call(manager, "getAutoWorld");
        if (auto == null) return null;
        // Kurz nach einem Dimensionswechsel steht Xaero noch in der alten: dann lieber warten.
        Minecraft mc = Minecraft.getInstance();
        Object dimension = call(auto, "getDimId");
        if (mc.level == null || dimension != null && !dimension.equals(mc.level.dimension())) return null;
        Object current = call(manager, "getCurrentWorld");
        if (current == null) return auto;
        Object a = call(call(auto, "getFullPath"), "getParent"), c = call(call(current, "getFullPath"), "getParent");
        return a.equals(c) ? current : auto;
    }

    private static String key(Object world) throws ReflectiveOperationException {
        Object path = call(world, "getFullPath");
        StringBuilder key = new StringBuilder();
        for (int left = (Integer) call(path, "getNodeCount"); left > 0; left--) {
            key.insert(0, (String) call(path, "getLastNode"));
            if (left > 1) {
                key.insert(0, '\n');
                path = call(path, "getParent");
            }
        }
        return key.toString();
    }

    private static Object world(String key) throws ReflectiveOperationException {
        Object session = session();
        if (session == null) return null;
        String[] nodes = key.split("\n");
        Class<?> paths = Class.forName("xaero.hud.path.XaeroPath");
        Object path = paths.getMethod("root", String.class).invoke(null, nodes[0]);
        Method resolve = paths.getMethod("resolve", String.class);
        for (int i = 1; i < nodes.length; i++) path = resolve.invoke(path, nodes[i]);
        return call(call(session, "getWorldManager"), "getWorld", path);
    }

    private static Object color(int color) throws ReflectiveOperationException {
        return Class.forName("xaero.hud.minimap.waypoint.WaypointColor").getMethod("fromIndex", int.class).invoke(null, color);
    }

    private static Object find(Object set, Mark mark) throws ReflectiveOperationException {
        Object wanted = color(mark.color());
        for (Object point : (Iterable<?>) call(set, "getWaypoints")) {
            boolean high = (Boolean) call(point, "isYIncluded");
            if ((Integer) call(point, "getX") == mark.x() && (Integer) call(point, "getZ") == mark.z() && high == (mark.y() != null)
                    && (!high || (Integer) call(point, "getY") == (int) mark.y()) && mark.name().equals(call(point, "getName"))
                    && wanted == call(point, "getWaypointColor")) {
                return point;
            }
        }
        return null;
    }

    @Override
    public String world() {
        return safe(() -> {
            Object world = here();
            return world == null ? null : key(world);
        }, null);
    }

    @Override
    public List<String> sets() {
        return safe(() -> {
            Object world = here();
            if (world == null) return null;
            List<String> names = new ArrayList<>();
            for (Object set : (Iterable<?>) call(world, "getIterableWaypointSets")) names.add((String) call(set, "getName"));
            return names;
        }, List.of());
    }

    @Override
    public boolean contains(String key, String set, Mark mark) {
        return safe(() -> {
            Object world = world(key);
            Object found = world == null ? null : call(world, "getWaypointSet", set);
            return found != null && find(found, mark) != null;
        }, false);
    }

    @Override
    public boolean add(String key, String set, Mark mark) {
        return safe(() -> {
            Object world = world(key);
            if (world == null) return false;
            if (call(world, "getWaypointSet", set) == null) call(world, "addWaypointSet", set);
            Object into = call(world, "getWaypointSet", set);
            String initials = mark.name().isEmpty() ? "?" : mark.name().substring(0, mark.name().offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
            Object point = Class.forName("xaero.common.minimap.waypoints.Waypoint")
                    .getConstructor(int.class, int.class, int.class, String.class, String.class, Class.forName("xaero.hud.minimap.waypoint.WaypointColor"))
                    .newInstance(mark.x(), mark.y() == null ? 0 : mark.y(), mark.z(), mark.name(), initials, color(mark.color()));
            call(point, "setYIncluded", mark.y() != null);
            call(into, "add", point);
            return true;
        }, false);
    }

    @Override
    public boolean remove(String key, String set, Mark mark) {
        return safe(() -> {
            Object world = world(key);
            Object from = world == null ? null : call(world, "getWaypointSet", set);
            Object point = from == null ? null : find(from, mark);
            if (point == null) return false;
            call(from, "remove", point);
            return true;
        }, false);
    }

    @Override
    public void save(String key) {
        safe(() -> {
            Object world = world(key);
            if (world != null) call(call(session(), "getWorldManagerIO"), "saveWorld", world);
            return true;
        }, false);
    }
}
