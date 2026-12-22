package io.github.josuam.highresmap.share.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** Pure checks of automatic connection discovery, without Minecraft and without contacting anything. */
public final class DiscoveryCore {
    private DiscoveryCore() {}

    /** A server address without default decoration: lower case, no port and no trailing dots. IPv6 addresses keep their colons. */
    public static String bare(String address) {
        String bare = address == null ? "" : address.trim().toLowerCase(Locale.ROOT);
        if (bare.startsWith("[")) {
            int end = bare.indexOf(']');
            if (end > 0) return bare.substring(1, end);
        }
        int colon = bare.lastIndexOf(':');
        if (colon > 0 && bare.indexOf(':') == colon && bare.substring(colon + 1).matches("\\d{1,5}")) bare = bare.substring(0, colon);
        while (bare.endsWith(".")) bare = bare.substring(0, bare.length() - 1);
        return bare;
    }

    public static boolean isIp(String text) {
        return text.matches("\\d{1,3}(?:\\.\\d{1,3}){3}") || text.matches("[0-9a-f:]{2,64}") && text.contains(":");
    }

    /** A domain also covers its subdomains; an IP only matches exactly. */
    public static boolean hostMatches(String host, String candidate) {
        host = bare(host);
        candidate = bare(candidate);
        return isIp(candidate) ? host.equals(candidate) : host.equals(candidate) || host.endsWith("." + candidate);
    }

    /** SHA-256 as hex, the same fingerprint the map server publishes for member UUIDs and names. */
    public static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte b : digest) out.append(String.format("%02x", b));
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Whether the player's own UUID or name is among the public member fingerprints. Nothing about the player leaves the game here. */
    public static boolean member(JsonElement list, String uuid, String name) {
        if (list == null || !list.isJsonArray()) return false;
        String ownUuid = "u:" + sha256(uuid.replace("-", "").toLowerCase(Locale.ROOT));
        String ownName = "n:" + sha256(name.toLowerCase(Locale.ROOT));
        for (JsonElement element : list.getAsJsonArray()) {
            if (!element.isJsonPrimitive()) continue;
            String fingerprint = element.getAsString();
            if (fingerprint.equals(ownUuid) || fingerprint.equals(ownName)) return true;
        }
        return false;
    }

    /** Whether a directory answer speaks the sharing protocol of this mod. */
    public static boolean protocol(JsonObject answer, int oldest, int newest) {
        if (answer == null || !answer.has("ab") || !answer.has("bis")) return false;
        try {
            return newest >= answer.get("ab").getAsInt() && oldest <= answer.get("bis").getAsInt();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
