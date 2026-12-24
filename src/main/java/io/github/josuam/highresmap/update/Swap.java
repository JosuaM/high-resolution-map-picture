package io.github.josuam.highresmap.update;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Tauscht die JAR der Mod aus, wenn das Spiel beendet ist (unter Windows ist sie bis dahin gesperrt). Läuft als eigenes kleines
 * Programm, darum nur Java selbst und eine einzige Klasse. Nie liegen zwei Fassungen als {@code .jar} im Ordner: Die alte wird
 * zuerst beiseitegelegt; geht danach etwas schief, kommt sie zurück.
 */
public final class Swap {
    private Swap() {}

    /** Argumente: Prozessnummer des Spiels, alte JAR, geladene Datei, neuer Name, SHA-256. */
    public static void main(String[] args) throws Exception {
        var game = ProcessHandle.of(Long.parseLong(args[0]));
        if (game.isPresent()) game.get().onExit().get();
        replace(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]), args[4], 120);
    }

    /** {@code true}: die neue Fassung liegt an ihrem Platz. {@code false}: es bleibt bei der alten. */
    public static boolean replace(Path old, Path download, Path target, String sha256, int tries) throws InterruptedException {
        try {
            if (!Files.isRegularFile(download)) return false;
            if (!Files.isRegularFile(old) || !sha256.equalsIgnoreCase(sha256(download))) {
                Files.deleteIfExists(download);
                return false;
            }
            Path aside = old.resolveSibling(old.getFileName() + ".old");
            // Windows gibt die Datei manchmal erst kurz nach dem Spiel frei.
            for (int i = 1; ; i++) {
                try {
                    Files.move(old, aside);
                    break;
                } catch (IOException e) {
                    if (i >= tries) return false;
                    Thread.sleep(500);
                }
            }
            try {
                Files.move(download, target);
            } catch (IOException e) {
                Files.move(aside, old);
                Files.deleteIfExists(download);
                return false;
            }
            Files.deleteIfExists(aside);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[1 << 16];
            for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) digest.update(buffer, 0, n);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
