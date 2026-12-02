package org.nuviotrlns.phone;

import org.json.JSONObject;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

final class ReleaseManifest {
    static final long MAX_APK_BYTES = 125L * 1024L * 1024L;
    private static final long MAX_VALIDITY_SECONDS = 31L * 86400L;

    record Release(long version, URI apk, String sha256, long bytes, long expiresAt) {
        void requireCurrent(long nowSeconds) {
            if (expiresAt <= nowSeconds) throw new SecurityException("Güncelleme bildiriminin süresi doldu.");
        }
    }

    private ReleaseManifest() {}

    static Release verify(JSONObject envelope, URI channel, String pinnedSpki, String packageName,
                          long installedVersion, long nowSeconds) throws Exception {
        Base64.Decoder decoder = Base64.getDecoder();
        String encoded = envelope.getString("payload");
        String signature = envelope.getString("signature");
        if (encoded.length() > 8192 || signature.length() > 256 || pinnedSpki.length() > 256)
            throw new SecurityException("Güncelleme bildirimi geçersiz.");
        byte[] payload = decoder.decode(encoded);
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(decoder.decode(pinnedSpki))));
        verifier.update(payload);
        if (!verifier.verify(decoder.decode(signature))) throw new SecurityException("Güncelleme bildirimi imzası geçersiz.");
        JSONObject data = new JSONObject(new String(payload, StandardCharsets.UTF_8));
        if (number(data, "schema") != 1 || !packageName.equals(data.getString("package"))) {
            throw new SecurityException("Güncelleme paketi eşleşmiyor.");
        }
        long version = number(data, "versionCode");
        long expiresAt = number(data, "expiresAt");
        long bytes = number(data, "bytes");
        String digest = data.getString("sha256");
        URI apk = EndpointPolicy.https(data.getString("apk"));
        if (version < 1 || expiresAt <= nowSeconds || expiresAt - nowSeconds > MAX_VALIDITY_SECONDS || bytes < 1 ||
                bytes > MAX_APK_BYTES || !digest.matches("[a-f0-9]{64}") || !apk.getPath().endsWith(".apk") ||
                !EndpointPolicy.origin(EndpointPolicy.https(channel.toString())).equals(EndpointPolicy.origin(apk))) {
            throw new SecurityException("Güncelleme sınırları doğrulanamadı.");
        }
        return version <= installedVersion ? null : new Release(version, apk, digest, bytes, expiresAt);
    }

    private static long number(JSONObject obj, String name) throws Exception {
        Object value = obj.get(name);
        if (value instanceof Integer || value instanceof Long) return ((Number) value).longValue();
        throw new SecurityException("Güncelleme alanı geçersiz.");
    }
}
