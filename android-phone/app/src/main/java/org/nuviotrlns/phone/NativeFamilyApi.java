package org.nuviotrlns.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.util.Collections;
import java.util.List;

/** Uses the approved first-party Nuvio provider's public JSON contract. */
final class NativeFamilyApi {
    private final URI origin;
    private JSONObject manifest;
    private long checkAfter;

    NativeFamilyApi(URI origin) { this.origin = origin; }

    List<FamilyApi.Stream> streams(String type, String id, String suffix, String title) {
        if (!id.startsWith("tmdb:")) return Collections.emptyList();
        try {
            if (!serves(manifest(), type)) return Collections.emptyList();
            JSONObject result = HttpJson.request(origin.resolve("/provider/v1" + suffix), null, Collections.emptyMap());
            return FamilyApi.directStreams(origin, result.getJSONArray("streams"), title);
        } catch (Exception unavailable) {
            return Collections.emptyList();
        }
    }

    private JSONObject manifest() throws Exception {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now >= checkAfter) {
            checkAfter = now + 10 * 60_000L;
            manifest = null;
            manifest = HttpJson.request(origin.resolve("/native/v1/manifest.json"), null, Collections.emptyMap());
        }
        return manifest;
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
