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

final class FamilyApi {
    private final URI origin;
    private final URI link;
    private final String addon;

    FamilyApi(String value) {
        URI supplied = EndpointPolicy.https(value);
        origin = EndpointPolicy.workerOrigin(EndpointPolicy.origin(supplied).toString());
        link = EndpointPolicy.familyAddon(origin, value);
        addon = link.toString().substring(0, link.toString().length() - "/manifest.json".length());
    }

    static String login(String address, String email, String password) throws Exception {
        URI origin = EndpointPolicy.workerOrigin(address);
        Map<String, String> headers = new HashMap<>();
        headers.put("Origin", origin.toString());
        JSONObject session = HttpJson.request(origin.resolve("/family/session"),
                new JSONObject().put("email", email.trim()).put("password", password), headers);
        String token = session.optString("token");
        if (!token.matches("[A-Za-z0-9._-]{20,4096}")) throw new IOException("Aile oturumu doğrulanamadı.");
        headers.put("Authorization", "Bearer " + token);
        JSONObject result = HttpJson.request(origin.resolve("/family/addon-link"), new JSONObject(), headers);
        FamilyApi api = new FamilyApi(EndpointPolicy.familyAddon(origin, result.getString("url")).toString());
        api.manifest();
        return api.link.toString();
    }

    JSONObject manifest() throws Exception {
        JSONObject data = HttpJson.request(link, null, Collections.emptyMap());
        if (!"org.nuviotrlns.family".equals(data.optString("id"))) throw new IOException("Aile eklentisi doğrulanamadı.");
        return data;
    }

    private JSONObject get(String path) throws Exception {
        return HttpJson.request(URI.create(addon + path + ".json"), null, Collections.emptyMap());
    }

    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20");
    }

    static String catalogPath(String type, String id, String search, int skip, boolean trends) throws Exception {
        verifyType(type);
        if (!id.equals("nuviotrlns-approved") && !id.equals("nuviotrlns-tmdb")) throw new IllegalArgumentException();
        String query = search.trim();
        if (query.length() > 100 || skip < 0 || skip > 9980) throw new IllegalArgumentException("Arama değeri geçersiz.");
        List<String> options = new ArrayList<>();
        if (!query.isEmpty()) options.add("search=" + encode(query));
        else if (trends && id.equals("nuviotrlns-tmdb")) options.add("genre=" + encode("Bu hafta trend"));
        if (skip > 0) options.add("skip=" + skip);
        return "/catalog/" + type + "/" + id + (options.isEmpty() ? "" : "/" + String.join("&", options));
    }

    JSONArray catalog(String type, String id, String search, int skip, boolean trends) throws Exception {
        return get(catalogPath(type, id, search, skip, trends)).getJSONArray("metas");
    }

    JSONObject detail(String type, String id) throws Exception {
        verifyId(type, id, false);
        return get("/meta/" + type + "/" + encode(id)).optJSONObject("meta");
    }

    List<Stream> streams(String type, String id, boolean original, String title) throws Exception {
        verifyId(type, id, type.equals("series"));
        JSONArray rows = get("/stream/" + type + "/" + encode(id)
                + "/audioLanguage=" + (original ? "original" : "tr")).getJSONArray("streams");
        List<Stream> streams = new ArrayList<>();
        for (int i = 0; i < Math.min(rows.length(), 8); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || row.has("infoHash") || row.has("externalUrl")) continue;
            URI video;
            try { video = EndpointPolicy.https(row.getString("url")); }
            catch (Exception e) { continue; }
            if (origin.equals(EndpointPolicy.origin(video)) ||
                    !video.getPath().toLowerCase(Locale.ROOT).matches(".*\\.(?:m3u8|mpd|mp4|mkv)")) continue;
            JSONObject hints = row.optJSONObject("behaviorHints");
            String filename = hints == null ? "" : hints.optString("filename");
            if (filename.length() > 220) filename = "";
            String hash = hints == null ? "" : hints.optString("videoHash");
            long size = hints == null ? 0 : hints.optLong("videoSize", 0);
            streams.add(new Stream(video, row.optString("title", title), filename, hash, size));
        }
        return streams;
    }

    URI subtitles(String type, String id, Stream stream) throws Exception {
        verifyId(type, id, type.equals("series"));
        StringBuilder extra = new StringBuilder("language=tr");
        if (!stream.filename.isEmpty()) extra.append("&filename=").append(encode(stream.filename));
        if (stream.hash.matches("[a-fA-F0-9]{16}")) extra.append("&videoHash=").append(stream.hash);
        if (stream.size > 0) extra.append("&videoSize=").append(stream.size);
        JSONArray rows = get("/subtitles/" + type + "/" + encode(id) + "/" + extra).optJSONArray("subtitles");
        if (rows == null) return null;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || !"tur".equalsIgnoreCase(row.optString("lang"))) continue;
            try {
                URI track = EndpointPolicy.https(row.optString("url"));
                if (origin.equals(EndpointPolicy.origin(track)) && track.getRawQuery() == null &&
                        track.getRawPath().matches(link.getRawPath().replace("manifest.json", "file/")
                                + "[a-f0-9]{64}/(?:auto|[0-9]{1,2})\\.vtt")) return track;
            } catch (IllegalArgumentException ignored) {}
        }
        return null;
    }

    private static void verifyType(String type) {
        if (!type.equals("movie") && !type.equals("series")) throw new IllegalArgumentException("İçerik türü geçersiz.");
    }

    private static void verifyId(String type, String id, boolean episode) {
        verifyType(type);
        if (!EndpointPolicy.isMediaId(id, episode)) throw new IllegalArgumentException("İçerik kimliği geçersiz.");
    }

    record Stream(URI uri, String title, String filename, String hash, long size) {}
}
