package org.nuviotrlns.phone;

import java.net.URI;
import java.util.Locale;
import org.json.JSONObject;

final class ProviderResult {
    private ProviderResult() {}

    static FamilyApi.Stream stream(URI worker, JSONObject row, String fallback, String provider) {
        return stream(worker, row, fallback, provider, "");
    }

    static URI directUri(URI worker, JSONObject row) {
        if (row == null || row.has("infoHash") || row.has("ytId") || row.has("externalUrl")) return null;
        JSONObject hints = row.optJSONObject("behaviorHints");
        if (hints != null && hints.has("proxyHeaders")) return null;
        JSONObject nested = row.optJSONObject("url");
        if (nonEmptyHeaders(row) || (nested != null && nonEmptyHeaders(nested))) return null;
        String raw = nested != null ? nested.optString("url") : row.optString("url");
        try { return ProviderHttp.allowed(worker, raw); }
        catch (IllegalArgumentException error) { return null; }
    }

    static FamilyApi.Stream stream(URI worker, JSONObject row, String fallback, String provider, String detectedType) {
        URI uri = directUri(worker, row);
        if (uri == null) return null;
        JSONObject hints = row.optJSONObject("behaviorHints");
        String path = uri.getPath().toLowerCase(Locale.ROOT);
        String type = (detectedType.isEmpty() ? row.optString("mimeType", row.optString("type")) : detectedType)
                .split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        String mime = "";
        if (path.endsWith(".m3u8") || type.equals("hls") || type.equals("application/x-mpegurl") ||
                type.equals("application/vnd.apple.mpegurl")) mime = "application/x-mpegURL";
        else if (path.endsWith(".mpd") || type.equals("dash") || type.equals("application/dash+xml")) mime = "application/dash+xml";
        else if (path.endsWith(".mp4") || type.equals("mp4") || type.equals("video/mp4")) mime = "video/mp4";
        else if (path.endsWith(".mkv") || type.equals("mkv") || type.equals("video/x-matroska")) mime = "video/x-matroska";
        else if (path.endsWith(".webm") || type.equals("webm") || type.equals("video/webm")) mime = "video/webm";
        else return null;
        String name = label(row.optString("title", row.optString("name", fallback)), fallback, 180);
        String quality = label(row.optString("quality"), "", 32);
        String language = label(row.optString("language"), "", 32);
        if (!quality.isEmpty() && !name.contains(quality)) name += " · " + quality;
        if (!language.isEmpty() && !name.contains(language)) name += " · " + language;
        return new FamilyApi.Stream(uri, name, hints == null ? "" : label(hints.optString("filename"), "", 220),
                hints == null ? "" : hints.optString("videoHash"), hints == null ? 0 : hints.optLong("videoSize"), provider, mime);
    }

    private static boolean nonEmptyHeaders(JSONObject row) {
        if (!row.has("headers") || row.isNull("headers")) return false;
        JSONObject headers = row.optJSONObject("headers");
        return headers == null || headers.length() > 0;
    }

    private static String label(String value, String fallback, int maximum) {
        return value.isBlank() || value.length() > maximum || value.startsWith("[object") ? fallback : value;
    }
}
