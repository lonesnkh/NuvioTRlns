package org.nuviotrlns.phone;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

record RepoManifest(URI address, String name, List<Provider> providers, JSONObject stremio, int listed) {
    record Provider(URI script, String id, String name, boolean movie, boolean series,
                    boolean seriesLiteral, boolean anime, boolean enabled, int order) {
        boolean supports(boolean episodic, boolean identifiedAnime) {
            return (episodic ? series : movie) || (identifiedAnime && anime);
        }
        String scriptType(boolean episodic) { return episodic ? seriesLiteral ? "series" : "tv" : "movie"; }
    }

    static RepoManifest parse(URI address, JSONObject root) {
        String name = root.optString("name", address.getHost());
        JSONArray entries = root.optJSONArray("scrapers");
        List<Provider> providers = new ArrayList<>();
        if (entries != null) {
            if (entries.length() > 96) throw new IllegalArgumentException("Manifest en çok 96 sağlayıcı içerebilir.");
            for (int i = 0; i < entries.length(); i++) {
                JSONObject row = entries.optJSONObject(i);
                if (row == null || !row.optBoolean("supportsExternalPlayer", true) ||
                        contains(row.optJSONArray("disabledPlatforms"), "android")) continue;
                String filename = row.optString("filename");
                if (!filename.matches("(?:[A-Za-z0-9_.~-]+/)*[A-Za-z0-9_.~-]+\\.js")) continue;
                URI code = address.resolve(filename);
                if (!code.getRawPath().startsWith(address.resolve(".").getRawPath()) || filename.contains("../")) continue;
                JSONArray types = row.optJSONArray("supportedTypes");
                if (types == null) types = row.optJSONArray("types");
                // A nested catalog descriptor is not a native video provider unless it advertises stream.
                if (row.has("resources") && !resource(row.optJSONArray("resources"), "stream")) continue;
                boolean movie = types == null || contains(types, "movie");
                boolean seriesLiteral = contains(types, "series");
                boolean series = types == null || contains(types, "tv") || seriesLiteral;
                String id = row.optString("id", filename);
                if (!id.matches("[A-Za-z0-9][A-Za-z0-9_.:/-]{0,159}")) id = filename;
                String key = id;
                if (providers.stream().anyMatch(provider -> provider.id().equals(key))) continue;
                providers.add(new Provider(code, id, displayLabel(row.optString("name"), "Sağlayıcı " + (i + 1)),
                        movie, series, seriesLiteral, contains(types, "anime"), row.optBoolean("enabled", true), i + 1));
            }
        }
        JSONObject stremio = entries == null && root.optString("id").matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}") &&
                resource(root.optJSONArray("resources"), "stream") ? root : null;
        if (providers.isEmpty() && stremio == null) {
            if (root.has("plugins")) throw new IllegalArgumentException("Bu adres bir depo dizini. İçindeki manifest bağlantılarını içe aktarın.");
            if (root.has("resources")) throw new IllegalArgumentException("Bu Stremio eklentisi desteklenen bir video akışı sunmuyor.");
            throw new IllegalArgumentException("Manifestte telefonda çalıştırılabilir native sağlayıcı bulunamadı.");
        }
        return new RepoManifest(address, name, providers, stremio, entries == null ? 0 : entries.length());
    }

    static String displayLabel(String name, String fallback) {
        String value = name.trim();
        return value.length() > 80 || !value.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} ._+()&-]*") ? fallback : value;
    }

    URI stream(String type, String id) throws Exception {
        if (stremio == null || !contains(stremio.optJSONArray("types"), type) ||
                !matchesPrefix(stremio.optJSONArray("idPrefixes"), id)) return null;
        JSONArray resources = stremio.getJSONArray("resources");
        for (int i = 0; i < resources.length(); i++) {
            JSONObject row = resources.optJSONObject(i);
            if ("stream".equals(resources.optString(i)) || (row != null && "stream".equals(row.optString("name")) &&
                    (!row.has("types") || contains(row.optJSONArray("types"), type)) &&
                    matchesPrefix(row.optJSONArray("idPrefixes"), id))) {
                return address.resolve("stream/" + type + "/" + FamilyApi.encode(id) + ".json");
            }
        }
        return null;
    }

    private static boolean matchesPrefix(JSONArray rows, String value) {
        if (rows == null) return true;
        for (int i = 0; i < rows.length(); i++) {
            String prefix = rows.optString(i);
            if (!prefix.isEmpty() && value.startsWith(prefix)) return true;
        }
        return false;
    }

    private static boolean contains(JSONArray values, String value) {
        if (values == null) return false;
        for (int i = 0; i < values.length(); i++) if (value.equalsIgnoreCase(values.optString(i))) return true;
        return false;
    }

    private static boolean resource(JSONArray values, String name) {
        if (contains(values, name)) return true;
        if (values != null) for (int i = 0; i < values.length(); i++) {
            JSONObject row = values.optJSONObject(i);
            if (row != null && name.equals(row.optString("name").toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }
}
