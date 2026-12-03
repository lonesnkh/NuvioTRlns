package org.nuviotrlns.repos;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

public final class RepoList {
    public static final String ITEM = "native-repositories";
    private RepoList() {}

    public static String providerItem(String repository) {
        return "provider-pref:" + digest(manifest(repository)).substring(0, 40);
    }

    public static String providerKey(String id) {
        return digest(id).substring(0, 24);
    }

    private static String digest(String value) {
        try {
            byte[] data = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : data) {
                hex.append(Character.forDigit((b & 255) >> 4, 16));
                hex.append(Character.forDigit(b & 15, 16));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    public static JSONArray providerChoices(Map<String, Boolean> values) {
        if (values.size() > 180) throw new IllegalArgumentException("Sağlayıcı tercih sınırı aşıldı.");
        JSONArray groups = new JSONArray();
        var buffer = new StringBuilder();
        for (var row : new java.util.TreeMap<>(values).entrySet()) {
            if (!row.getKey().matches("[a-f0-9]{24}")) throw new IllegalArgumentException("Sağlayıcı kimliği geçersiz.");
            if (buffer.length() == 77) { groups.put(buffer.toString()); buffer.setLength(0); }
            if (buffer.length() > 0) buffer.append(':');
            buffer.append(row.getValue() ? '1' : '0').append(row.getKey());
        }
        if (buffer.length() > 0) groups.put(buffer.toString());
        return groups;
    }

    public static Map<String, Boolean> providerChoices(JSONArray groups) throws Exception {
        if (groups.length() > 60) throw new IllegalArgumentException("Sağlayıcı tercih sınırı aşıldı.");
        var values = new LinkedHashMap<String, Boolean>();
        for (int i = 0; i < groups.length(); i++) {
            String group = groups.getString(i);
            if (!group.matches("[01][a-f0-9]{24}(?::[01][a-f0-9]{24}){0,2}"))
                throw new IllegalArgumentException("Sağlayıcı tercih biçimi geçersiz.");
            for (String row : group.split(":"))
                if (values.put(row.substring(1), row.charAt(0) == '1') != null)
                    throw new IllegalArgumentException("Sağlayıcı kimliği tekrarlanıyor.");
        }
        return values;
    }

    public static String manifest(String input) {
        String raw = input.trim();
        if (raw.length() > 240 || !raw.matches("https://[a-z0-9][a-z0-9.-]*\\.[a-z]{2,63}/(?:[A-Za-z0-9_.@~-]+/)*manifest\\.json"))
            throw new IllegalArgumentException("Herkese açık HTTPS manifest adresi gerekli.");
        URI uri = URI.create(raw);
        if (!uri.normalize().equals(uri) || uri.getHost().endsWith(".local") || uri.getHost().endsWith(".internal") ||
                raw.contains("/p/") || raw.contains("/family/") || raw.contains("/addon/"))
            throw new IllegalArgumentException("Kişisel bağlantılar eşitlenemez.");
        return raw;
    }

    public static boolean restricted(String url, String familyOrigin) {
        URI uri = URI.create(manifest(url));
        String host = uri.getHost();
        String path = uri.getPath().toLowerCase(java.util.Locale.ROOT);
        return ("https://" + host).equals(familyOrigin) || host.equals("izlelan.com") ||
                host.endsWith(".izlelan.com") || path.matches("/(?:nuviotr|fmustafayaman/turkish-nuvio|manitux-app)/.*");
    }

    public static Map<String, Boolean> parse(JSONArray rows) throws Exception {
        Map<String, Boolean> result = new LinkedHashMap<>();
        if (rows == null || rows.length() > 16) throw new IllegalArgumentException("En çok 16 depo eklenebilir.");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            result.put(manifest(row.getString("url")), row.getBoolean("enabled"));
        }
        return result;
    }

    public static JSONArray json(Map<String, Boolean> repos) throws Exception {
        JSONArray rows = new JSONArray();
        for (var repo : repos.entrySet()) {
            rows.put(new JSONObject().put("url", manifest(repo.getKey())).put("enabled", repo.getValue()));
        }
        parse(rows);
        return rows;
    }

    public static Map<String, Boolean> importText(String text) throws Exception {
        Map<String, Boolean> result = new LinkedHashMap<>();
        if (text.length() > 4800) throw new IllegalArgumentException("Depo listesi çok uzun.");
        String input = text.trim();
        if (input.startsWith("[") || input.startsWith("{")) {
            JSONArray array = input.startsWith("[") ? new JSONArray(input) : new JSONObject(input).getJSONArray("plugins");
            for (int i = 0; i < array.length(); i++) {
                JSONObject entry = array.optJSONObject(i);
                if (entry == null) result.put(manifest(array.getString(i)), true);
                else result.put(manifest(entry.has("url") ? entry.getString("url") : entry.getString("manifestUrl")),
                        entry.optBoolean("enabled", true));
            }
        } else {
            for (String line : text.split("\\R")) if (!line.trim().isEmpty()) result.put(manifest(line), true);
        }
        json(result);
        return result;
    }
}
