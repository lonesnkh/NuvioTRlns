package org.nuviotrlns.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;

/** Installs and runs the first-party CommonJS package published by the family Worker. */
final class NativeFamilyApi {
    private final URI origin;
    private final Transport transport;
    private JSONObject manifest;
    private String source;
    private long checkAfter;

    interface Transport { String get(URI url, int maxBytes) throws Exception; }

    NativeFamilyApi(URI origin) { this(origin, HttpJson::providerText); }
    NativeFamilyApi(URI origin, Transport transport) { this.origin = origin; this.transport = transport; }

    List<FamilyApi.Stream> streams(String type, String id, String suffix, String title) {
        if (!id.startsWith("tmdb:")) return Collections.emptyList();
        try {
            install();
            if (!serves(manifest, type)) return Collections.emptyList();
            String[] identity = id.split(":");
            boolean series = "series".equals(type);
            int season = series ? Integer.parseInt(identity[2]) : -1;
            int episode = series ? Integer.parseInt(identity[3]) : -1;
            String canonical = origin + "/provider/v1/stream/" + type + "/" + FamilyApi.encode(id) + ".json";
            JSONArray rows = NuvioScript.streams(source, Integer.parseInt(identity[1]), series ? "tv" : "movie",
                    season, episode, address -> {
                        if (address.equals(origin + "/native/v1/runtime.json")) {
                            return transport.get(URI.create(address), 2048);
                        }
                        if (address.equals(canonical)) {
                            return transport.get(origin.resolve("/provider/v1" + suffix), 64 * 1024);
                        }
                        return null;
                    });
            return FamilyApi.directStreams(origin, rows, title);
        } catch (LinkageError incompatibleRuntime) {
            try {
                JSONObject result = new JSONObject(transport.get(origin.resolve("/provider/v1" + suffix), 64 * 1024));
                return FamilyApi.directStreams(origin, result.getJSONArray("streams"), title);
            } catch (Exception unavailable) {
                return Collections.emptyList();
            }
        } catch (Exception unavailable) {
            return Collections.emptyList();
        }
    }

    void install() throws Exception {
        long now = System.nanoTime();
        if (checkAfter != 0 && now < checkAfter) return;
        checkAfter = now + 10 * 60_000_000_000L;
        manifest = null;
        source = null;
        JSONObject next = new JSONObject(transport.get(origin.resolve("/native/v1/manifest.json"), 16 * 1024));
        if (!serves(next, "movie") && !serves(next, "series")) return;
        String code = transport.get(origin.resolve("/native/v1/dynamic.js"), NuvioScript.MAX_SOURCE);
        if (!approvedCode(code)) return;
        source = code;
        manifest = next;
    }

    private boolean approvedCode(String code) throws Exception {
        try {
            JSONObject release = new JSONObject(transport.get(origin.resolve("/native/v1/release.json"), 1024));
            return release.optString("version").matches("[0-9]+\\.[0-9]+\\.[0-9]+") &&
                    sameDigest(code, release.optString("sha256"));
        } catch (HttpJson.Rejected oldWorker) {
            if (oldWorker.status != 404) throw oldWorker;
            String normalized = code.replace("\"" + origin + "/native/v1/runtime.json\"",
                    "'https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/plugins/v1/runtime.json'");
            return sameDigest(normalized, BuildConfig.NATIVE_SOURCE_SHA256);
        }
    }

    private static boolean sameDigest(String code, String expected) throws Exception {
        if (!expected.matches("[0-9a-f]{64}")) return false;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(64);
        for (byte value : digest) {
            hex.append(Character.forDigit((value & 0xff) >>> 4, 16));
            hex.append(Character.forDigit(value & 0x0f, 16));
        }
        return expected.contentEquals(hex);
    }

    static boolean serves(JSONObject manifest, String type) {
        if (manifest == null) return false;
        JSONArray scrapers = manifest.optJSONArray("scrapers");
        if (scrapers == null || scrapers.length() != 1) return false;
        JSONObject provider = scrapers.optJSONObject(0);
        if (provider == null || !"nuviotrlns-dynamic".equals(provider.optString("id")) ||
                !"dynamic.js".equals(provider.optString("filename")) || !provider.optBoolean("enabled")) return false;
        JSONArray types = provider.optJSONArray("supportedTypes");
        if (types == null) return false;
        String nativeType = "series".equals(type) ? "tv" : type;
        for (int i = 0; i < types.length(); i++) {
            if (nativeType.equals(types.optString(i))) return true;
        }
        return false;
    }
}
