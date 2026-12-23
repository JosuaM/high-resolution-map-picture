package io.github.josuam.highresmap.test;

import io.github.josuam.highresmap.MapScreen;
import io.github.josuam.highresmap.Settings;
import io.github.josuam.highresmap.share.Members;
import io.github.josuam.highresmap.share.ShareClient;
import io.github.josuam.highresmap.share.core.Sender;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;

/**
 * -Pe2e -Pm9 with -PmapShareLine: eine Karte nur für Angemeldete (ZUSEHEN) auf diesem Rechner. Ohne Ausweis gibt der Server
 * keine Kachel her; die Mod muss die gespeicherten Kacheln als Mitglied trotzdem laden.
 */
final class ClosedMapScene {
    private ClosedMapScene() {}

    static void run(ClientGameTestContext ctx, Path lineFile) {
        String line, owner;
        try {
            line = Files.readString(lineFile).trim();
            owner = Files.readString(lineFile.resolveSibling(lineFile.getFileName() + ".owner")).trim();
        } catch (IOException e) {
            throw new AssertionError("Cannot read the line file");
        }
        URI map = URI.create(line.substring(0, line.indexOf('#')).replaceAll("/$", ""));
        ShareClient.keeping(false);
        ShareClient.comparing(false);
        try (TestSingleplayerContext world = ctx.worldBuilder().create()) {
            ctx.runOnClient(mc -> {
                Settings.view = true;
                Settings.mini = false;
                Settings.save();
            });
            ctx.waitTicks(100);
            ctx.runOnClient(mc -> ShareClient.share(true, line));
            ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED && Members.role() != null, 1200);
            String me = ctx.computeOnClient(mc -> mc.getUser().getProfileId().toString().replace("-", ""));
            manage(map, owner, "{\"was\":\"besitzer\",\"uuid\":\"" + me + "\"}");
            ctx.runOnClient(mc -> ShareClient.share(false, null));
            ctx.waitTicks(20);
            ctx.runOnClient(mc -> ShareClient.share(true, line));
            ctx.waitFor(mc -> ShareClient.state() == Sender.State.CONNECTED && Members.role() != null, 1200);
            ctx.waitTicks(40);
            // Änderungen im öffentlichen Gebiet; der Testserver baut sie nach wenigen Sekunden in den Speicher ein.
            world.getServer().runCommand("execute at @p run fill ~3 ~-1 ~3 ~12 ~-1 ~12 minecraft:red_wool");
            ctx.waitTicks(600);
            ctx.setScreen(MapScreen::new);
            Path cache = FabricLoader.getInstance().getGameDir().resolve("high-resolution-map-picture/shared-cache");
            ctx.waitFor(mc -> !built(cache).isEmpty(), 2400);
            ctx.waitTicks(200);
            ctx.takeScreenshot("geschlossen-karte");
            Path file = built(cache).getFirst();
            // "x_z.epoche-stand.bin" → dieselbe Kachel ohne Ausweis
            String[] name = file.getFileName().toString().split("\\.");
            String address = map + "/kachel/" + file.getParent().getFileName() + "/" + name[0] + "/" + name[1];
            try (HttpClient http = HttpClient.newHttpClient()) {
                int status = http.send(HttpRequest.newBuilder(URI.create(address)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
                if (status != 401) throw new AssertionError("The map is not closed: " + status);
            } catch (IOException | InterruptedException e) {
                throw new AssertionError("The test map server does not answer: " + e);
            }
            System.out.println("[MapClosed] Stored tiles of a closed map load for members");
            ctx.setScreen(() -> null);
        } finally {
            ctx.runOnClient(mc -> ShareClient.share(false, null));
        }
    }

    /** Die geladenen öffentlichen Kacheln aus dem Speicher des Kartenservers. */
    private static List<Path> built(Path cache) {
        if (!Files.isDirectory(cache)) return List.of();
        try (Stream<Path> files = Files.walk(cache)) {
            return files.filter(f -> f.toString().endsWith(".bin") && f.getParent().getParent().getFileName().toString().equals("built")).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static void manage(URI map, String owner, String command) {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(map + "/verwalten")).header("Authorization", "Bearer " + owner)
                    .POST(HttpRequest.BodyPublishers.ofString(command)).build(), HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() != 200) throw new AssertionError("manage: " + answer.statusCode() + " " + answer.body());
        } catch (IOException | InterruptedException e) {
            throw new AssertionError("The test map server does not answer: " + e);
        }
    }
}
