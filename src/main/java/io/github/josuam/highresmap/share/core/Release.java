package io.github.josuam.highresmap.share.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.URISyntaxException;

/**
 * The newest version of the mod, as the owner of a map announces it: {@code {"version": "1.2.3", "link": "https://..."}}. The
 * link is optional. Nothing is ever downloaded from an address announced here, because the announcement comes from whoever
 * runs the map server; updates come only from the mod's own public repository ({@code update.Updater}).
 */
public record Release(String version, URI link) {
    private static final String NUMBERS = "[0-9]{1,6}(\\.[0-9]{1,6}){0,3}";

    /** {@code null} if the text is not such an announcement. A link that is not a plain https address is left out. */
    public static Release parse(String text) {
        try {
            JsonObject object = JsonParser.parseString(text).getAsJsonObject();
            String version = string(object, "version");
            if (version == null || !version.matches(NUMBERS)) return null;
            return new Release(version, https(string(object, "link")));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String string(JsonObject object, String field) {
        JsonElement value = object.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    private static URI https(String text) {
        if (text == null) return null;
        try {
            URI uri = new URI(text);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null ? uri : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /** Whether this is newer than the installed version ({@code 0.2.0}, or {@code 0.2.0+mc26.3}). */
    public boolean newerThan(String installed) {
        String own = installed.split("[+-]", 2)[0];
        if (!own.matches(NUMBERS)) return false;
        String[] a = version.split("\\."), b = own.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? Integer.parseInt(a[i]) : 0, y = i < b.length ? Integer.parseInt(b[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }
}
