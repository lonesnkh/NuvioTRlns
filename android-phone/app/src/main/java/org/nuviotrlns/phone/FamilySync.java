package org.nuviotrlns.phone;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;

/** A credential is scoped to a Worker origin, and the outbox to its individual account. */
final class FamilySync {
    record Resume(long position, int revision) {}
    private final LinkVault vault;
    private final URI origin;
    private final String account;
    private final String outbox;
    private final Map<String, Integer> acknowledged = new HashMap<>();
    private String token;
    private String refresh;
    private volatile boolean closed;

    private FamilySync(LinkVault vault, URI origin, JSONObject identity, String token) {
        this.vault = vault;
        this.origin = origin;
        account = UUID.fromString(identity.optString("account")).toString();
        outbox = "outbox/" + origin.getHost() + "/" + account;
        this.token = token;
        refresh = identity.optString("refresh");
        if (!refresh.matches("[A-Za-z0-9._~-]{8,2048}")) throw new IllegalArgumentException();
    }

    static FamilySync open(LinkVault vault, FamilyApi api) {
        try {
            JSONObject stored = new JSONObject(vault.read("sync"));
            if (api.origin().toString().equals(stored.optString("origin"))) {
                return new FamilySync(vault, api.origin(), stored, "");
            }
        } catch (Exception ignored) { }
        return null;
    }

    static void save(LinkVault vault, FamilyApi.Login login) throws Exception {
        if (login.sync() == null) throw new IllegalArgumentException("Aile oturumu eksik.");
        var session = new FamilySync(vault, login.api().origin(), login.sync(), login.token());
        vault.writeFamily(login.api().link(), session.credential());
    }

    private String credential() throws Exception {
        return new JSONObject().put("origin", origin.toString()).put("account", account).put("refresh", refresh).toString();
    }

    private void saveCredential() throws Exception {
        synchronized (vault) {
            if (!closed) vault.write("sync", credential());
        }
    }

    void close() {
        synchronized (vault) { closed = true; }
    }

    private JSONObject request(String route, JSONObject body, boolean authenticated) throws Exception {
        if (closed) throw new IllegalStateException();
        Map<String, String> headers = new HashMap<>();
        headers.put("Origin", origin.toString());
        if (authenticated) headers.put("Authorization", "Bearer " + token);
        return HttpJson.request(origin.resolve("/family/sync/" + route), body, headers);
    }

    private void renew() throws Exception {
        JSONObject session = request("refresh", new JSONObject().put("refresh", refresh), false);
        FamilySync next = new FamilySync(vault, origin, session.getJSONObject("sync"), session.getString("token"));
        if (!account.equals(next.account) || !next.token.matches("[A-Za-z0-9._-]{20,4096}")) throw new IllegalStateException();
        refresh = next.refresh;
        token = next.token;
        saveCredential();
    }

    private JSONObject authorized(String route, JSONObject body) throws Exception {
        if (token.isEmpty()) renew();
        try { return request(route, body, true); }
        catch (HttpJson.Rejected error) {
            if (error.status != 401 && error.status != 403) throw error;
            renew();
            return request(route, body, true);
        }
    }

    private JSONArray stored() throws Exception {
        String raw = vault.read(outbox);
        return raw.isEmpty() ? new JSONArray() : new JSONArray(raw);
    }

    void flush() throws Exception {
        // Hold no credential lock over network calls. Each durable write has a stable operation UUID.
        for (int sent = 0; sent < 8 && !closed; sent++) {
            JSONObject next = null;
            synchronized (vault) {
                JSONArray items = stored();
                for (int i = 0; i < items.length(); i++) {
                    JSONObject row = items.getJSONObject(i);
                    if (!row.optBoolean("conflict")) { next = row; break; }
                }
            }
            if (next == null) return;
            JSONObject result = authorized("write", next);
            switch (result.optString("status")) {
                case "duplicate", "applied", "conflict" -> settle(next, result);
                default -> throw new IllegalStateException();
            }
        }
    }

    private void settle(JSONObject sent, JSONObject result) throws Exception {
        synchronized (vault) {
            JSONArray items = stored();
            boolean conflict = "conflict".equals(result.getString("status"));
            if (!conflict && "progress".equals(sent.getString("scope"))) {
                String item = sent.getString("item");
                int revision = result.getInt("revision");
                remember(item, position(sent.getJSONObject("value")), revision);
                acknowledged.put(item, revision);
            }
            for (int i = 0; i < items.length(); i++) {
                JSONObject row = items.getJSONObject(i);
                if (!row.getString("operation").equals(sent.getString("operation"))) continue;
                if (conflict) row.put("conflict", true);
                else items.remove(i);
                break;
            }
            for (int i = 0; i < items.length(); i++) {
                JSONObject row = items.getJSONObject(i);
                if (!sent.getString("operation").equals(row.optString("previous"))) continue;
                row.remove("previous");
                if (conflict) row.put("conflict", true);
                else row.put("base", result.getInt("revision"));
            }
            vault.write(outbox, items.toString());
        }
    }

    private JSONArray remote(String scope, String item) throws Exception {
        JSONObject body = new JSONObject().put("scope", scope);
        if (item != null) body.put("item", item);
        return authorized("read", body).getJSONArray("items");
    }

    record RepoSnapshot(int revision, JSONArray rows) {}

    record ProviderChoices(int revision, Map<String, Boolean> values) {}

    ProviderChoices providerChoices(String repo) throws Exception {
        JSONObject row = remote("addons", org.nuviotrlns.repos.RepoList.providerItem(repo)).optJSONObject(0);
        if (row == null) return new ProviderChoices(0, Map.of());
        JSONObject value = row.optJSONObject("value");
        return new ProviderChoices(row.getInt("revision"), value == null ? Map.of() :
                org.nuviotrlns.repos.RepoList.providerChoices(value.getJSONArray("ids")));
    }

    boolean saveProviderChoices(String repo, int revision, Map<String, Boolean> choices) throws Exception {
        JSONObject result = authorized("write", new JSONObject().put("scope", "addons")
                .put("item", org.nuviotrlns.repos.RepoList.providerItem(repo)).put("base", revision)
                .put("operation", UUID.randomUUID().toString()).put("value", new JSONObject()
                        .put("ids", org.nuviotrlns.repos.RepoList.providerChoices(choices))));
        return java.util.Set.of("applied", "duplicate").contains(result.getString("status"));
    }

    RepoSnapshot repositories() throws Exception {
        JSONObject row = remote("addons", org.nuviotrlns.repos.RepoList.ITEM).optJSONObject(0);
        if (row == null) return new RepoSnapshot(0, new JSONArray());
        return new RepoSnapshot(row.getInt("revision"), row.getJSONObject("value").getJSONArray("repositories"));
    }

    int saveRepositories(int revision, JSONArray rows) throws Exception {
        JSONObject result = authorized("write", new JSONObject().put("scope", "addons")
                .put("item", org.nuviotrlns.repos.RepoList.ITEM).put("base", revision)
                .put("operation", UUID.randomUUID().toString())
                .put("value", new JSONObject().put("repositories", rows)));
        String status = result.getString("status");
        return "applied".equals(status) || "duplicate".equals(status) ? result.getInt("revision") : -1;
    }

    record PlaybackPreferences(int revision, String audio, String selection) {}

    PlaybackPreferences playbackPreferences() throws Exception {
        JSONObject row = remote("catalogs", "playback-controls").optJSONObject(0);
        if (row == null) return new PlaybackPreferences(0, "", "");
        JSONArray ids = row.getJSONObject("value").getJSONArray("ids");
        String audio = "", selection = "";
        for (int i = 0; i < ids.length(); i++) {
            String id = ids.optString(i);
            if ("audio-tr".equals(id) || "audio-original".equals(id)) audio = id;
            if ("source-auto".equals(id) || "source-manual".equals(id)) selection = id;
        }
        return new PlaybackPreferences(row.getInt("revision"), audio, selection);
    }

    void updatePlaybackPreferences(String audio, String selection) throws Exception {
        for (int retry = 0; retry < 2; retry++) {
            PlaybackPreferences saved = playbackPreferences();
            String a = audio == null ? saved.audio() : audio;
            String s = selection == null ? saved.selection() : selection;
            if (a.equals(saved.audio()) && s.equals(saved.selection())) return;
            JSONArray ids = new JSONArray();
            if (!a.isEmpty()) ids.put(a);
            if (!s.isEmpty()) ids.put(s);
            JSONObject result = authorized("write", new JSONObject().put("scope", "catalogs")
                    .put("item", "playback-controls").put("base", saved.revision())
                    .put("operation", UUID.randomUUID().toString()).put("value", new JSONObject().put("ids", ids)));
            if (!"conflict".equals(result.optString("status"))) return;
        }
    }

    Resume resume(String item) {
        try {
            flush();
            JSONObject row = remote("progress", item).optJSONObject(0);
            JSONObject value = row == null ? null : row.optJSONObject("value");
            long position = value == null ? 0 : position(value);
            int revision = row == null ? -1 : row.getInt("revision");
            synchronized (vault) {
                acknowledged.remove(item);
                remember(item, position, revision);
            }
            return new Resume(position, revision);
        } catch (Exception offline) {
            synchronized (vault) {
                try {
                    JSONArray items = stored();
                    for (int i = items.length() - 1; i >= 0; i--) {
                        JSONObject row = items.getJSONObject(i);
                        if (item.equals(row.optString("item")) && !row.optBoolean("conflict")) {
                            return new Resume(position(row.getJSONObject("value")), row.getInt("base"));
                        }
                    }
                    JSONObject snapshot = new JSONObject(vault.read(snapshotSlot(item)));
                    return new Resume(snapshot.getLong("position"), snapshot.getInt("revision"));
                } catch (Exception ignored) { }
            }
            return new Resume(0, -1);
        }
    }

    private String snapshotSlot(String item) { return outbox + "/progress/" + item; }

    private void remember(String item, long position, int revision) throws Exception {
        vault.write(snapshotSlot(item), new JSONObject().put("position", position).put("revision", revision).toString());
    }

    private static long position(JSONObject value) {
        long duration = value.optLong("durationMs");
        long position = value.optLong("positionMs");
        return duration > 0 && position >= duration * 0.95 ? 0 : position;
    }

    List<String> watching() throws Exception {
        flush();
        JSONArray rows = remote("continue", null);
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) keys.add(rows.getJSONObject(i).getString("item_key"));
        return keys;
    }

    void checkpoint(String media, int base, long position, long duration, boolean first) throws Exception {
        synchronized (vault) {
            if (closed) return;
            JSONArray items = stored();
            if (items.length() >= 125) throw new IllegalStateException("Eşitleme kuyruğu dolu.");
            String operation = UUID.randomUUID().toString();
            JSONObject value = new JSONObject().put("positionMs", position);
            if (duration > 0) value.put("durationMs", duration);
            JSONObject entry = new JSONObject().put("scope", "progress").put("item", media)
                    .put("operation", operation).put("base", acknowledged.getOrDefault(media, base)).put("value", value);
            for (int i = items.length() - 1; i >= 0; i--) {
                JSONObject row = items.getJSONObject(i);
                if (media.equals(row.optString("item")) && !row.optBoolean("conflict")) {
                    entry.put("previous", row.getString("operation"));
                    break;
                }
            }
            items.put(entry);
            if (first) {
                String event = UUID.randomUUID().toString();
                String[] key = media.split("/", 2);
                items.put(new JSONObject().put("scope", "history").put("item", event).put("operation", event)
                        .put("base", 0).put("value", new JSONObject().put("mediaType", key[0]).put("mediaId", key[1])));
            }
            vault.write(outbox, items.toString());
        }
    }
}
