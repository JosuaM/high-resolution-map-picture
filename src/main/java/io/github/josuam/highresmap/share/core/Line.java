package io.github.josuam.highresmap.share.core;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The line a player gets from the owner of a map: {@code https://<host>/<map>/#<key>}. Everything in front of {@code #} is the
 * address of the map, everything behind it is the key. The key is only ever sent inside the WebSocket, never as part of a URL.
 */
public record Line(URI socket, String host, String map, String key) {
    private static final Pattern PATH = Pattern.compile("/([a-z0-9]{1,24})/?");

    /** {@code null} if the text is not such a line. */
    public static Line parse(String text) {
        if (text == null) return null;
        URI uri;
        try {
            uri = new URI(text.trim());
        } catch (URISyntaxException e) {
            return null;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean local = host.equals("localhost") || host.equals("127.0.0.1");
        if (host.isEmpty() || uri.getRawUserInfo() != null || uri.getRawQuery() != null) return null;
        // Without encryption the key would be readable on the way; only a server on this computer is excused.
        if (!scheme.equals("https") && !(scheme.equals("http") && local)) return null;
        Matcher path = PATH.matcher(uri.getRawPath() == null ? "" : uri.getRawPath());
        String key = uri.getFragment();
        if (!path.matches() || key == null || key.isBlank()) return null;
        int port = uri.getPort();
        if (port == (scheme.equals("https") ? 443 : 80)) port = -1;
        String authority = port < 0 ? host : host + ":" + port;
        URI socket = URI.create((scheme.equals("https") ? "wss://" : "ws://") + authority + "/" + path.group(1) + "/senden");
        return new Line(socket, authority, path.group(1), key);
    }

    /** Where the map server says which worlds and areas apply. */
    public URI worlds() {
        return URI.create((socket.getScheme().equals("wss") ? "https://" : "http://") + host + "/" + map + "/welten");
    }

    public URI action(String path) {
        return worlds().resolve(path);
    }

    /** Where the map server lists its maps, publicly: {@code https://<host>/karten}. */
    public URI maps() {
        return URI.create((socket.getScheme().equals("wss") ? "https://" : "http://") + host + "/karten");
    }

    /** The same line for another map of the same server: same host, same key, another map behind the slash. */
    public Line forMap(String map) {
        if (map == null || map.equals(this.map) || !map.matches("[a-z0-9]{1,24}")) return this;
        String scheme = socket.getScheme().equals("wss") ? "wss" : "ws";
        return new Line(URI.create(scheme + "://" + host + "/" + map + "/senden"), host, map, key);
    }

    /** What may be shown on screen or written into a log: the address without the key. */
    public String label() {
        return host + "/" + map;
    }

    @Override
    public String toString() {
        return label();
    }
}
