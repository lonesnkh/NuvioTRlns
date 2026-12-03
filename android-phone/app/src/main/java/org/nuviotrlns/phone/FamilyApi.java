package org.nuviotrlns.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;

final class FamilyApi {
    static final String APPROVED = "nuviotrlns-approved";
    static final String DISCOVERY = "nuviotrlns-tmdb";
    private final URI origin;
    private final URI link;
    private final String addon;
    private final NativeFamilyApi nativeFamily;
    private JSONObject currentManifest;
    private long manifestLoadedAt;

    FamilyApi(String value) {
        URI supplied = EndpointPolicy.https(value);
        origin = EndpointPolicy.workerOrigin(EndpointPolicy.origin(supplied).toString());
        link = EndpointPolicy.familyAddon(origin, value);
        addon = link.toString().substring(0, link.toString().length() - "/manifest.json".length());
        nativeFamily = new NativeFamilyApi(origin);
    }

    record Login(FamilyApi api, String token, JSONObject sync) {}

    URI origin() { return origin; }
    String link() { return link.toString(); }
    String localProfileKey() {
        return java.util.UUID.nameUUIDFromBytes(link().getBytes(StandardCharsets.UTF_8)).toString();
    }

    void prepareNative() {
        try { nativeFamily.install(); } catch (Exception unavailable) { }
    }

    static String familyKey(String value) {
        String code = value.trim();
        if (!code.matches("[A-Fa-f0-9]{56}")) throw new IllegalArgumentException("Aile erişim anahtarını kontrol edin.");
        return code.toLowerCase(Locale.ROOT);
    }

    static Login connect(String address, String key) throws Exception {
        URI origin = EndpointPolicy.workerOrigin(address);
        Map<String, String> headers = new HashMap<>();
        headers.put("Origin", origin.toString());
        JSONObject session = HttpJson.request(origin.resolve("/family/session"),
                new JSONObject().put("familyKey", familyKey(key)), headers);
        String token = session.optString("token");
        if (!token.matches("[A-Za-z0-9._-]{20,4096}")) throw new IOException("Aile oturumu doğrulanamadı.");
        FamilyApi api = new FamilyApi(EndpointPolicy.familyAddon(origin, session.getString("addonUrl")).toString());
        api.manifest();
        return new Login(api, token, session.optJSONObject("sync"));
    }

    synchronized JSONObject manifest() throws Exception {
        long now = System.currentTimeMillis();
        if (currentManifest != null && now >= manifestLoadedAt && now - manifestLoadedAt < 10 * 60_000L) return currentManifest;
        JSONObject data = HttpJson.request(link, null, Collections.emptyMap());
        if (!"org.nuviotrlns.family".equals(data.optString("id"))) throw new IOException("Aile eklentisi doğrulanamadı.");
        currentManifest = data;
        manifestLoadedAt = now;
        return data;
    }

    static List<String> availableCatalogs(JSONObject manifest, String type) {
        JSONArray rows = manifest.optJSONArray("catalogs");
        List<String> enabled = new ArrayList<>();
        if (rows == null) return enabled;
        // Prefer the catalog backed by available family sources over metadata discovery.
        for (String id : new String[]{APPROVED, DISCOVERY}) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row != null && id.equals(row.optString("id")) && type.equals(row.optString("type"))) {
                    enabled.add(id);
                    break;
                }
            }
        }
        return enabled;
    }

    static boolean hasStreams(JSONObject manifest) {
        JSONArray resources = manifest.optJSONArray("resources");
        if (resources == null) return false;
        for (int i = 0; i < resources.length(); i++) {
            JSONObject resource = resources.optJSONObject(i);
            if ("stream".equals(resource == null ? resources.optString(i) : resource.optString("name"))) return true;
        }
        return false;
    }

    List<String> categories(String type) throws Exception {
        verifyType(type);
        JSONArray catalogs = manifest().optJSONArray("catalogs");
        if (catalogs != null) for (int i = 0; i < catalogs.length(); i++) {
            JSONObject catalog = catalogs.optJSONObject(i);
            if (catalog == null || !type.equals(catalog.optString("type")) ||
                    !DISCOVERY.equals(catalog.optString("id"))) continue;
            JSONArray extras = catalog.optJSONArray("extra");
            if (extras == null) continue;
            for (int j = 0; j < extras.length(); j++) {
                JSONObject item = extras.optJSONObject(j);
                if (item == null || !"genre".equals(item.optString("name"))) continue;
                JSONArray options = item.optJSONArray("options");
                if (options == null) continue;
                List<String> names = new ArrayList<>();
                for (int k = 0; k < Math.min(32, options.length()); k++) {
                    String name = options.optString(k);
                    if (!name.trim().isEmpty() && name.length() <= 80 && !names.contains(name)) names.add(name);
                }
                if (!names.isEmpty()) return names;
            }
        }
        return Collections.singletonList("Popüler");
    }

    private JSONObject get(String path) throws Exception {
        return HttpJson.request(URI.create(addon + path + ".json"), null, Collections.emptyMap());
    }

    static String encode(String value) throws Exception {
        return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20");
    }

    static String catalogPath(String type, String id, String search, int skip, String category) throws Exception {
        verifyType(type);
        if (!id.equals("nuviotrlns-approved") && !id.equals("nuviotrlns-tmdb")) throw new IllegalArgumentException();
        String query = search.trim();
        if (query.length() > 100 || category.length() > 80 || skip < 0 || skip > 9980)
            throw new IllegalArgumentException("Arama değeri geçersiz.");
        List<String> options = new ArrayList<>();
        if (!query.isEmpty()) options.add("search=" + encode(query));
        else if (!category.equals("Popüler") && id.equals("nuviotrlns-tmdb")) options.add("genre=" + encode(category));
        if (skip > 0) options.add("skip=" + skip);
        return "/catalog/" + type + "/" + id + (options.isEmpty() ? "" : "/" + String.join("&", options));
    }

    JSONArray catalog(String type, String id, String search, int skip, String category) throws Exception {
        return get(catalogPath(type, id, search, skip, category)).getJSONArray("metas");
    }

    JSONObject detail(String type, String id) throws Exception {
        verifyId(type, id, false);
        return get("/meta/" + type + "/" + encode(id)).optJSONObject("meta");
    }

    List<String> mediaIds(String type, String id) {
        List<String> result = new ArrayList<>();
        result.add(id);
        try {
            verifyId(type, id, type.equals("series"));
            JSONObject pair = get("/identity/" + type + "/" + encode(id));
            String own = id.startsWith("tmdb:") ? "tmdb" : "imdb";
            String other = own.equals("tmdb") ? "imdb" : "tmdb";
            String alternate = pair.getString(other);
            if (!id.equals(pair.getString(own))) return result;
            verifyId(type, alternate, type.equals("series"));
            if (type.equals("series") && !episodeSuffix(id).equals(episodeSuffix(alternate))) return result;
            if (alternate.startsWith("tmdb:") == other.equals("tmdb")) result.add(alternate);
        } catch (Exception ignored) { }
        return result;
    }

    private static String episodeSuffix(String id) {
        return id.substring(id.lastIndexOf(':', id.lastIndexOf(':') - 1));
    }

    List<Stream> streams(String type, String id, boolean original, String title) throws Exception {
        verifyId(type, id, type.equals("series"));
        String suffix = "/stream/" + type + "/" + encode(id) + "/audioLanguage=" + (original ? "original" : "tr");
        List<Stream> family = hasStreams(manifest()) ?
                directStreams(origin, get(suffix).getJSONArray("streams"), title) : Collections.emptyList();
        return family.isEmpty() ? nativeFamily.streams(type, id, suffix, title) : family;
    }

    static List<Stream> directStreams(URI origin, JSONArray rows, String title) {
        List<Stream> streams = new ArrayList<>();
        Set<URI> seen = new HashSet<>();
        for (int i = 0; i < rows.length() && streams.size() < 8; i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || row.has("infoHash") || row.has("ytId") || row.has("externalUrl")) continue;
            JSONObject hints = row.optJSONObject("behaviorHints");
            if (hints != null && hints.has("proxyHeaders")) continue;
            URI video;
            try { video = EndpointPolicy.https(row.getString("url")); }
            catch (Exception e) { continue; }
            if (origin.equals(EndpointPolicy.origin(video)) ||
                    !video.getPath().toLowerCase(Locale.ROOT).matches(".*\\.(?:m3u8|mpd|mp4|mkv)") || !seen.add(video)) continue;
            String filename = hints == null ? "" : hints.optString("filename");
            if (filename.length() > 220) filename = "";
            String hash = hints == null ? "" : hints.optString("videoHash");
            long size = hints == null ? 0 : hints.optLong("videoSize", 0);
            streams.add(new Stream(video, row.optString("title", title), filename, hash, size,
                    row.optString("name", "Aile kaynakları")));
        }
        return streams;
    }

    record Subtitle(URI uri, String label, boolean automatic) {}

    List<Subtitle> subtitleOptions(String type, String id, Stream stream) throws Exception {
        verifyId(type, id, type.equals("series"));
        StringBuilder extra = new StringBuilder("language=tr");
        if (!stream.filename.isEmpty()) extra.append("&filename=").append(encode(stream.filename));
        if (stream.hash.matches("[a-fA-F0-9]{16}")) extra.append("&videoHash=").append(stream.hash);
        if (stream.size > 0) extra.append("&videoSize=").append(stream.size);
        JSONArray rows = get("/subtitles/" + type + "/" + encode(id) + "/" + extra).optJSONArray("subtitles");
        List<Subtitle> tracks = new ArrayList<>();
        if (rows == null) return tracks;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || !"tur".equalsIgnoreCase(row.optString("lang"))) continue;
            try {
                URI track = EndpointPolicy.https(row.optString("url"));
                if (origin.equals(EndpointPolicy.origin(track)) && track.getRawQuery() == null &&
                        track.getRawPath().matches(link.getRawPath().replace("manifest.json", "file/")
                                + "[a-f0-9]{64}/(?:auto|[0-9]{1,2})\\.vtt")) {
                    if (tracks.size() == 7) break;
                    tracks.add(new Subtitle(track, row.optString("label", "Türkçe"), track.getPath().endsWith("/auto.vtt")));
                }
            } catch (IllegalArgumentException ignored) {}
        }
        return tracks;
    }

    private static void verifyType(String type) {
        if (!type.equals("movie") && !type.equals("series")) throw new IllegalArgumentException("İçerik türü geçersiz.");
    }

    private static void verifyId(String type, String id, boolean episode) {
        verifyType(type);
        if (!EndpointPolicy.isMediaId(id, episode)) throw new IllegalArgumentException("İçerik kimliği geçersiz.");
    }

    record Stream(URI uri, String title, String filename, String hash, long size, String provider, String mime) {
        Stream(URI uri, String title, String filename, String hash, long size, String provider) {
            this(uri, title, filename, hash, size, provider, "");
        }
        Stream(URI uri, String title, String filename, String hash, long size) {
            this(uri, title, filename, hash, size, "Aile kaynakları");
        }
        Stream withProvider(String name) { return new Stream(uri, title, filename, hash, size, name, mime); }
    }
}
