package io.github.josuam.highresmap.share.core;

import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Who is sending. The proof is the player certificate the game already has for signed chat: Mojang has signed the player's
 * public key together with the UUID, and the player signs a random value of the map server with the matching private key.
 * No password or access token is involved. {@code certificate} is {@code null} if the game has none.
 */
public record Identity(UUID uuid, String name, Certificate certificate) {
    public record Certificate(PrivateKey privateKey, PublicKey publicKey, Instant expiresAt, byte[] mojangSignature) {}

    /** What is signed. Address and map are part of it, so that no other map server can pass the answer on. */
    static String text(Line line, String random, String name) {
        return "gemeinschaftskarte:v1:" + line.host() + ":" + line.map() + ":" + random + ":" + name;
    }

    /** The answer to the map server's random value (64 hex digits, checked by the caller). */
    public String answer(Line line, String random) throws GeneralSecurityException {
        JsonObject answer = new JsonObject();
        answer.addProperty("uuid", uuid.toString().replace("-", ""));
        answer.addProperty("name", name);
        if (certificate != null) {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(certificate.privateKey());
            signature.update(text(line, random, name).getBytes(StandardCharsets.UTF_8));
            Base64.Encoder base64 = Base64.getEncoder();
            answer.addProperty("ablauf", certificate.expiresAt().toEpochMilli());
            answer.addProperty("key", base64.encodeToString(certificate.publicKey().getEncoded()));
            answer.addProperty("mojang", base64.encodeToString(certificate.mojangSignature()));
            answer.addProperty("unterschrift", base64.encodeToString(signature.sign()));
        }
        return answer.toString();
    }

    /** For the game's log, when something is wrong with the certificate. Contains nothing secret. */
    public String describe() {
        if (certificate == null) return "no certificate";
        Certificate c = certificate;
        return "certificate: key " + c.publicKey().getAlgorithm() + " " + c.publicKey().getFormat() + " " + c.publicKey().getEncoded().length
                + " bytes, Mojang signature " + c.mojangSignature().length + " bytes, expires " + c.expiresAt() + ", clock here " + Instant.now();
    }
}
