package io.github.josuam.highresmap.trail;

import static io.github.josuam.highresmap.commands.Cmd.hidden;

import io.github.josuam.highresmap.feature.Text;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.josuam.highresmap.waypoints.Points;
import io.github.josuam.highresmap.GuiStyle;
import io.github.josuam.highresmap.HighResMapClient;
import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.core.MapStore;
import io.github.josuam.highresmap.core.Names;
import io.github.josuam.highresmap.drawing.DrawingFeature;
import io.github.josuam.highresmap.feature.Feature;
import io.github.josuam.highresmap.feature.Features;
import io.github.josuam.highresmap.feature.MapView;
import io.github.josuam.highresmap.share.Members;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * Verläufe: was der Spieler selbst tut, geht an den Kartenserver (Teilen) und, abschaltbar, in eine Spur auf diesem PC. Der
 * Reiter „Verlauf“ ({@link TrailPanel}) zeigt beides auf der Karte.
 */
public final class TrailFeature implements Feature {
    static final String RECORD = "trailRecord", SHOW = "trailShow";
    /** Takte: alle 5 s ein Wegpunkt ab 4 Blöcken, alle 30 s wird geschrieben. */
    private static final int MOVE_TICKS = 100, SAVE_TICKS = 600;
    private static final int ROUTE = 0xFF40C8FF, PLACED = 0xFF55FF55, BROKEN = 0xFFFF5555, ACTION = 0xFFFFD040, DEATH = 0xFFFFFFFF;

    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "hrmp-trail");
        thread.setDaemon(true);
        return thread;
    });

    private static LocalTrail local;
    /** Das vom Kartenserver gelesene Stück, das auf der Karte liegt, oder {@code null}. */
    private static List<History.Entry> read;
    private static List<List<History.Entry>> routes;
    /** Wofür die Wege berechnet sind. */
    private static Object routesOf;
    private static int routesAt = -1;

    private final OwnActions actions = new OwnActions(
            () -> Settings.enabled && (recording() || Members.role() != null), TrailFeature::done);
    private int ticks;
    private boolean dead;
    private String movedIn = "";
    private BlockPos movedTo;

    static boolean recording() {
        return "on".equals(Settings.option(RECORD, "on"));
    }

    static boolean showing() {
        return "on".equals(Settings.option(SHOW, "off"));
    }

    static LocalTrail local() {
        return local;
    }

    static void write(Runnable work) {
        if (work == null) return;
        WRITER.execute(() -> {
            try {
                work.run();
            } catch (RuntimeException e) {
                Features.failed(local == null ? WRITER : local, e);
            }
        });
    }

    /** Zeigt ein gelesenes Stück auf der Karte, {@code null} nimmt es wieder weg. */
    static void show(List<History.Entry> entries) {
        read = entries;
        routesAt = -1;
        routesOf = null;
    }

    static List<History.Entry> read() {
        return read;
    }

    @Override
    public void init() {
        actions.init();
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (local != null) write(local.save());
            WRITER.shutdown();
            try {
                WRITER.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    @Override
    public void tick(Minecraft mc) {
        ticks++;
        MapStore store = HighResMapClient.store(mc.level);
        if (local != null && (store == null || !local.file().getParent().equals(store.root()))) {
            write(local.save());
            local = null;
            movedTo = null;
        }
        if (local == null && store != null) load(store.root().resolve("trail.jsonl"));
        actions.tick(mc);
        if (mc.player == null || mc.level == null) {
            dead = false;
            return;
        }
        boolean dying = mc.player.isDeadOrDying();
        if (dying && !dead) keep(History.DEATH, mc.level, mc.player.blockPosition(), "", "", false);
        dead = dying;
        if (ticks % MOVE_TICKS == 0 && !dying && local != null) { // solange die Spur noch gelesen wird, geht nichts verloren
            String dimension = dimension(mc.level);
            BlockPos at = mc.player.blockPosition();
            if (!dimension.equals(movedIn) || movedTo == null || movedTo.distSqr(at) >= 16) {
                movedIn = dimension;
                movedTo = at.immutable();
                keep(History.MOVE, mc.level, at, "", "", false);
            }
        }
        if (ticks % SAVE_TICKS == 0 && local != null) write(local.save());
    }

    private Future<LocalTrail> loading;
    private Path loadingFile;

    /** Liest auf dem Schreib-Faden, also erst nach allem, was zu dieser Welt noch ansteht; das Spiel läuft solange weiter. */
    private void load(Path file) {
        if (loading == null || !file.equals(loadingFile)) {
            loadingFile = file;
            loading = WRITER.submit(() -> new LocalTrail(file));
        }
        if (!loading.isDone()) return;
        try {
            local = loading.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            Features.failed(this, new IllegalStateException(e));
        }
        loading = null;
    }

    private static String dimension(Level level) {
        return MapStore.folderName(level.dimension().identifier().toString());
    }

    private static void keep(String type, Level level, BlockPos pos, String block, String details, boolean unsure) {
        if (local == null || !recording()) return;
        local.add(new History.Entry(type, System.currentTimeMillis(), unsure, null, dimension(level), pos.getX(), pos.getY(), pos.getZ(),
                block, details));
    }

    /** Eine eigene Handlung: an den Kartenserver (wenn geteilt wird) und in die Spur auf diesem PC. */
    private static void done(String type, Level level, BlockPos pos, Block block, String details, boolean unsure) {
        Members.record(type, level, pos, block, details, unsure);
        keep(type, level, pos, BuiltInRegistries.BLOCK.getKey(block).toString(), details, unsure);
    }

    // ----- Die Karte --------------------------------------------------------------------------------------------------------

    /** Was gerade auf der Karte liegt: ein gelesenes Stück, sonst die Spur auf diesem PC, wenn sie gezeigt werden soll. */
    private static List<History.Entry> shown() {
        if (read != null) return read;
        return local != null && showing() ? local.entries() : null;
    }

    /** Ob der Eintrag zur gezeigten Dimension (und Welt) gehört. Einträge vom Server tragen dessen Namen. */
    static boolean here(History.Entry e, MapView view) {
        if (!e.placed()) return false;
        if (read == null) return e.dimension().equals(Names.dimensionOf(view.layer()));
        return e.dimension().equals(Points.dimensionOf(view.layer())) && (e.world() == null || Members.world() == null || e.world().equals(Members.world()));
    }

    @Override
    public void draw(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        List<History.Entry> entries = shown();
        if (entries == null) return;
        int changes = read != null ? 0 : local.changes();
        Object of = read != null ? read : local;
        if (routes == null || of != routesOf || changes != routesAt) {
            routes = History.routes(entries);
            routesOf = of;
            routesAt = changes;
        }
        for (List<History.Entry> route : routes) {
            if (!here(route.get(0), view)) continue;
            double[] last = null;
            for (int i = 0; i < route.size(); i++) {
                History.Entry e = route.get(i);
                double[] at = {view.screenX(e.x() + 0.5), view.screenZ(e.z() + 0.5)};
                // Punkte, die auf demselben Fleck liegen, braucht niemand.
                if (last != null && i < route.size() - 1 && Math.hypot(at[0] - last[0], at[1] - last[1]) < 3) continue;
                if (last != null) DrawingFeature.segment(g, view, last, at, 2, ROUTE);
                else if (route.size() == 1) dot(g, view, at, ROUTE, false);
                last = at;
            }
        }
        for (History.Entry e : entries) {
            if (e.type().equals(History.MOVE) || !here(e, view)) continue;
            dot(g, view, at(view, e), color(e), e.unsure());
        }
    }

    private static double[] at(MapView view, History.Entry e) {
        return new double[] {view.screenX(e.x() + 0.5), view.screenZ(e.z() + 0.5)};
    }

    @Override
    public void drawOver(GuiGraphicsExtractor g, MapView view, int mouseX, int mouseY) {
        List<History.Entry> entries = shown();
        if (entries == null || view instanceof MapScreen screen && screen.covered(mouseX, mouseY)) return;
        History.Entry pointed = null;
        for (History.Entry e : entries) {
            if (e.type().equals(History.MOVE) || !here(e, view)) continue;
            double[] at = at(view, e);
            if (Math.abs(at[0] - mouseX) <= 4 && Math.abs(at[1] - mouseY) <= 4) pointed = e;
        }
        if (pointed != null) GuiStyle.tooltip(g, view.font(), words(pointed), mouseX + 8, mouseY + 8, view.width(), view.height());
    }

    /** Ein Quadrat; Unsicheres nur als Rahmen. */
    private static void dot(GuiGraphicsExtractor g, MapView view, double[] at, int color, boolean unsure) {
        int x = (int) Math.round(at[0]), y = (int) Math.round(at[1]);
        if (x < -4 || y < -4 || x > view.width() + 4 || y > view.height() + 4) return;
        g.outline(x - 4, y - 4, 8, 8, 0xFF000000);
        if (unsure) g.outline(x - 3, y - 3, 6, 6, color);
        else g.fill(x - 3, y - 3, x + 3, y + 3, color);
    }

    static int color(History.Entry e) {
        return switch (e.type()) {
            case History.PLACED -> PLACED;
            case History.BROKEN -> BROKEN;
            case History.DEATH -> DEATH;
            default -> ACTION;
        };
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM. HH:mm");

    static String when(long time) {
        return time == 0 ? "" : TIME.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()));
    }

    /** Ein Eintrag in Worten; Unsicheres steht so da. */
    static String words(History.Entry e) {
        String key = switch (e.type()) {
            case History.PLACED -> "placed";
            case History.BROKEN -> "broken";
            case History.DEATH -> "death";
            case History.ACTION -> "action";
            default -> "other";
        };
        String block = e.block() == null ? "" : e.block().startsWith("minecraft:") ? e.block().substring(10) : e.block();
        StringBuilder words = new StringBuilder(when(e.time())).append(' ')
                .append(Component.translatable("hrmp_trail.entry." + key, block).getString());
        if (e.details() != null && !e.details().isEmpty()) words.append(": ").append(Text.plain(e.details(), 120));
        if (e.unsure()) words.append(' ').append(Component.translatable("hrmp_trail.unsure").getString());
        return words.toString();
    }

    /** Die Blöcke, Kisten und Tode, die neuesten zuerst. */
    static List<History.Entry> events(List<History.Entry> entries) {
        List<History.Entry> events = new ArrayList<>();
        for (int i = entries.size() - 1; i >= 0; i--) {
            History.Entry e = entries.get(i);
            if (!e.type().equals(History.MOVE) && e.placed()) events.add(e);
        }
        return events;
    }

    @Override
    public void disconnected() {
        show(null);
    }

    @Override
    public void commands(LiteralArgumentBuilder<FabricClientCommandSource> map) {
        map.then(hidden("history", () -> true).executes(ctx -> {
            HighResMapClient.requestMap("trail");
            return 1;
        }));
    }

    @Override
    public void help(MutableComponent text) {
        text.append("\n").append(Component.translatable("hrmp_trail.help"));
    }
}
