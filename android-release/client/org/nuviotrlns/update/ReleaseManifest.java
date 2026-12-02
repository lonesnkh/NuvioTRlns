package org.nuviotrlns.update;

import org.json.JSONObject;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.function.Function;

public final class ReleaseManifest {
    public static final long MAX_APK_BYTES = 125L * 1024L * 1024L;
    private static final long MAX_VALIDITY_SECONDS = 31L * 86400L;

    public static final class Release {
        private final long version, bytes, expiresAt;
        private final URI apk;
        private final String sha256;

        private Release(long version, URI apk, String sha256, long bytes, long expiresAt) {
            this.version = version;
            this.apk = apk;
            this.sha256 = sha256;
            this.bytes = bytes;
            this.expiresAt = expiresAt;
        }

        public long version() { return version; }
        public URI apk() { return apk; }
        public String sha256() { return sha256; }
        public long bytes() { return bytes; }

        public void requireCurrent(long nowSeconds) {
            if (expiresAt <= nowSeconds) throw new SecurityException("Güncelleme bildiriminin süresi doldu.");
        }
    }

    private ReleaseManifest() {}

    public static Release verify(JSONObject envelope, URI channel, String pinnedSpki, String packageName,
                          long installedVersion, long nowSeconds, Function<String, byte[]> decode) throws Exception {
        String encoded = envelope.getString("payload");
        String signature = envelope.getString("signature");
        if (encoded.length() > 8192 || signature.length() > 256 || pinnedSpki.length() > 256)
            throw new SecurityException("Güncelleme bildirimi geçersiz.");
        byte[] payload = decode.apply(encoded);
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(decode.apply(pinnedSpki))));
        verifier.update(payload);
        if (!verifier.verify(decode.apply(signature))) throw new SecurityException("Güncelleme bildirimi imzası geçersiz.");
        JSONObject data = new JSONObject(new String(payload, StandardCharsets.UTF_8));
        if (number(data, "schema") != 1 || !packageName.equals(data.getString("package"))) {
            throw new SecurityException("Güncelleme paketi eşleşmiyor.");
        }
        long version = number(data, "versionCode");
        long expiresAt = number(data, "expiresAt");
        long bytes = number(data, "bytes");
        String digest = data.getString("sha256");
        URI apk = ReleaseNetwork.https(data.getString("apk"));
        long maxBytes = packageName.equals("org.nuviotrlns.tv") ? 256L * 1024L * 1024L : MAX_APK_BYTES;
        if (version < 1 || expiresAt <= nowSeconds || expiresAt - nowSeconds > MAX_VALIDITY_SECONDS || bytes < 1 ||
                bytes > maxBytes || !digest.matches("[a-f0-9]{64}") ||
                !ReleaseNetwork.permitsArtifact(ReleaseNetwork.https(channel.toString()), apk, packageName)) {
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
