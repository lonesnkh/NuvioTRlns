package org.nuviotrlns.phone;

import static org.junit.Assert.*;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import org.json.JSONObject;
import org.junit.Test;
import org.nuviotrlns.update.ReleaseManifest;

public final class ReleaseManifestTest {
    private static final long NOW = 1_790_000_000;
    private static final URI CHANNEL = URI.create("https://updates.example.org/phone.json");

    private static KeyPair key() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static JSONObject valid() throws Exception {
        return new JSONObject().put("schema", 1).put("package", "org.nuviotrlns.phone")
                .put("versionCode", 10).put("expiresAt", NOW + 600).put("bytes", 500)
                .put("sha256", "a".repeat(64)).put("apk", "https://updates.example.org/build/phone.apk");
    }

    private static String pin(KeyPair key) { return Base64.getEncoder().encodeToString(key.getPublic().getEncoded()); }

    private static JSONObject sign(KeyPair key, JSONObject data) throws Exception {
        byte[] payload = data.toString().getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(key.getPrivate());
        signer.update(payload);
        return new JSONObject().put("payload", Base64.getEncoder().encodeToString(payload))
                .put("signature", Base64.getEncoder().encodeToString(signer.sign()));
    }

    private static ReleaseManifest.Release read(JSONObject data, String pin, long version) throws Exception {
        return ReleaseManifest.verify(data, CHANNEL, pin, "org.nuviotrlns.phone", version, NOW, Base64.getDecoder()::decode);
    }

    @Test public void acceptsTrustedNewVersionAndSkipsDowngrade() throws Exception {
        KeyPair key = key();
        JSONObject data = sign(key, valid());
        ReleaseManifest.Release release = read(data, pin(key), 9);
        assertEquals(10, release.version());
        assertThrows(SecurityException.class, () -> release.requireCurrent(NOW + 600));
        assertNull(read(data, pin(key), 10));
        assertNull(read(data, pin(key), 11));
    }

    @Test public void rejectsWrongKeyAndTamperedPayload() throws Exception {
        KeyPair key = key();
        JSONObject envelope = sign(key, valid());
        assertThrows(SecurityException.class, () -> read(envelope, pin(key()), 9));
        envelope.put("payload", Base64.getEncoder().encodeToString(valid().put("versionCode", 11)
                .toString().getBytes(StandardCharsets.UTF_8)));
        assertThrows(SecurityException.class, () -> read(envelope, pin(key), 9));
    }

    @Test public void rejectsInvalidFieldsEvenWhenSigned() throws Exception {
        KeyPair key = key();
        for (JSONObject bad : new JSONObject[] {
                valid().put("apk", "https://evil.example.org/app.apk"),
                valid().put("package", "com.other.app"),
                valid().put("expiresAt", NOW),
                valid().put("expiresAt", NOW + 40L * 86400L),
                valid().put("bytes", ReleaseManifest.MAX_APK_BYTES + 1),
                valid().put("versionCode", "11"),
                valid().put("sha256", "xyz")
        }) assertThrows(SecurityException.class, () -> read(sign(key, bad), pin(key), 9));
    }

    @Test public void buildsTurkishSearchAndRejectsForeignFamilyLink() throws Exception {
        assertEquals("/catalog/movie/nuviotrlns-tmdb/search=K%C4%B1%C5%9F%20I%C5%9F%C4%B1%C4%9F%C4%B1&skip=20",
                FamilyApi.catalogPath("movie", "nuviotrlns-tmdb", "Kış Işığı", 20, "Popüler"));
        assertEquals("/catalog/series/nuviotrlns-tmdb/genre=Netflix%20%C2%B7%20T%C3%BCrkiye",
                FamilyApi.catalogPath("series", "nuviotrlns-tmdb", "", 0, "Netflix · Türkiye"));
        URI worker = EndpointPolicy.workerOrigin("https://family-example.account.workers.dev");
        assertThrows(IllegalArgumentException.class, () -> EndpointPolicy.familyAddon(worker,
                "https://other.account.workers.dev/p/" + "a".repeat(43) + "/addon/manifest.json"));
        assertTrue(EndpointPolicy.isMediaId("tmdb:129:1:3", true));
        assertFalse(EndpointPolicy.isMediaId("tmdb:129:1:0", true));
        assertThrows(IllegalArgumentException.class, () -> EndpointPolicy.https("http://media.example.org/a.mp4"));
    }
}
