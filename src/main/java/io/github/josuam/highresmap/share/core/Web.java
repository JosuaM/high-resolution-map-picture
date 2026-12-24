package io.github.josuam.highresmap.share.core;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Eine Datei aus dem Netz mit Höchstgröße und Höchstdauer. Die Frist einer {@link HttpRequest} endet mit den Kopfzeilen: Bleibt die
 * Leitung danach stehen, wartete der Faden sonst für immer. Nicht auf dem Spielthread.
 */
public final class Web {
    private Web() {}

    /** @throws IOException auch, wenn es zu lange dauert oder mehr als {@code most} Bytes kommen */
    public static HttpResponse<byte[]> get(HttpClient http, HttpRequest request, int most, long seconds) throws IOException, InterruptedException {
        var going = http.sendAsync(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), most));
        try {
            return going.get(seconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new HttpTimeoutException("no complete answer within " + seconds + " s");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
        } finally {
            going.cancel(true); // ohne Wirkung, wenn die Antwort da ist
        }
    }
}
