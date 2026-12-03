package org.nuviotrlns.phone;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.nuviotrlns.repos.RepoList;

final class UserNativeRepositories {
    private static final ExecutorService QUERY = Executors.newFixedThreadPool(4);
    private final Context context;
    private final LinkVault vault;
    private final URI family;
    private final String slot;
    private final Map<String, Installed> installed = new HashMap<>();
    private Map<String, Boolean> repos = new LinkedHashMap<>();
    private int revision;
    private boolean dirty;
    private record Provider(URI script, JSONArray types) {}
    private record Installed(long expires, List<Provider> providers) {}

    UserNativeRepositories(Context context, LinkVault vault, FamilyApi api) {
        this.context = context.getApplicationContext();
        this.vault = vault;
        family = api.origin();
        slot = "native-repos:" + api.localProfileKey();
        try {
            JSONObject previous = new JSONObject(vault.read(slot));
            repos = RepoList.parse(previous.getJSONArray("repositories"));
            revision = previous.getInt("revision");
            dirty = previous.getBoolean("dirty");
        } catch (Exception ignored) { }
    }

    synchronized Map<String, Boolean> snapshot() { return new LinkedHashMap<>(repos); }

    synchronized void save(Map<String, Boolean> replacement) throws Exception {
        validate(replacement);
        persist(replacement, revision, true);
    }

    private void persist(Map<String, Boolean> replacement, int nextRevision, boolean pending) throws Exception {
        vault.write(slot, new JSONObject().put("repositories", RepoList.json(replacement))
                .put("revision", nextRevision).put("dirty", pending).toString());
        repos = new LinkedHashMap<>(replacement);
        revision = nextRevision;
        dirty = pending;
        installed.keySet().retainAll(repos.keySet());
    }

    synchronized String sync(FamilySync familySync, boolean useRemote) throws Exception {
        if (familySync == null) return "Depolar bu cihazda saklandı.";
        if (dirty && !useRemote) {
            int accepted = familySync.saveRepositories(revision, RepoList.json(repos));
            if (accepted < 0) return "Başka cihaz listeyi değiştirdi. Bu cihazdaki liste korundu.";
            persist(repos, accepted, false);
        } else {
            FamilySync.RepoSnapshot remote = familySync.repositories();
            Map<String, Boolean> replacement = RepoList.parse(remote.rows());
            validate(replacement);
            persist(replacement, remote.revision(), false);
        }
        return "Aile hesabıyla eşitlendi.";
    }

    void validate(Map<String, Boolean> replacement) {
        for (String url : replacement.keySet()) {
            if (RepoList.restricted(url, family.toString()))
                throw new IllegalArgumentException("Bu deponun kullanımı bu uygulamada etkinleştirilemez.");
        }
    }

    private static URI publicUrl(String url) throws Exception {
        URI address = EndpointPolicy.https(url);
        if (address.getHost().endsWith(".internal") || address.getHost().endsWith(".localhost"))
            throw new IllegalArgumentException();
        for (InetAddress ip : InetAddress.getAllByName(address.getHost())) {
            byte[] raw = ip.getAddress();
            if (ip.isAnyLocalAddress() || ip.isLoopbackAddress() || ip.isLinkLocalAddress() ||
                    ip.isSiteLocalAddress() || ip.isMulticastAddress() ||
                    (raw.length == 16 && (raw[0] & 0xfe) == 0xfc) ||
                    (raw.length == 4 && (raw[0] & 255) == 100 && (raw[1] & 192) == 64)) throw new IllegalArgumentException();
        }
        return address;
    }

    List<Provider> load(String url, boolean refresh) throws Exception {
        long now = System.nanoTime();
        synchronized (this) {
            Installed known = installed.get(url);
            if (!refresh && known != null && known.expires() > now) return known.providers();
        }
        URI manifest = publicUrl(url);
        JSONObject document = new JSONObject(HttpJson.providerText(manifest, 64 * 1024));
        JSONArray rows = document.optJSONArray("scrapers");
        if (rows == null || rows.length() == 0 || rows.length() > 30)
            throw new IllegalArgumentException("Standart Nuvio sağlayıcı manifesti bulunamadı.");
        List<Provider> found = new ArrayList<>();
        for (int i = 0; i < rows.length() && found.size() < 8; i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || !row.optBoolean("enabled", true)) continue;
            String filename = row.optString("filename");
            if (!filename.matches("(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_.-]+\\.js")) continue;
            URI script = manifest.resolve(filename);
            JSONArray types = row.optJSONArray("supportedTypes");
            if (types != null) found.add(new Provider(script, types));
        }
        if (found.isEmpty()) throw new IllegalArgumentException("Uygun JavaScript sağlayıcısı bulunamadı.");
        synchronized (this) { installed.put(url, new Installed(now + 30 * 60_000_000_000L, found)); }
        return found;
    }

    void check(String url) throws Exception { load(url, true); }

    List<FamilyApi.Stream> streams(String type, String id, String title) {
        if (!id.startsWith("tmdb:")) return Collections.emptyList();
        var enabled = snapshot().entrySet().stream().filter(e -> e.getValue()).limit(6).map(Map.Entry::getKey).toArray(String[]::new);
        if (enabled.length == 0) return Collections.emptyList();
        CompletableFuture<IProviderSandbox> connection = new CompletableFuture<>();
        ServiceConnection listener = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder server) {
                connection.complete(IProviderSandbox.Stub.asInterface(server));
            }
            @Override public void onServiceDisconnected(ComponentName name) { connection.cancel(false); }
        };
        if (!context.bindService(new Intent(context, ProviderSandbox.class), listener, Context.BIND_AUTO_CREATE))
            return Collections.emptyList();
        List<FamilyApi.Stream> result = new ArrayList<>();
        List<CompletableFuture<List<FamilyApi.Stream>>> pending = new ArrayList<>();
        try {
            IProviderSandbox runner = connection.get(3, TimeUnit.SECONDS);
            String[] parts = id.split(":");
            boolean series = "series".equals(type);
            int tmdb = Integer.parseInt(parts[1]);
            int season = series ? Integer.parseInt(parts[2]) : -1;
            int episode = series ? Integer.parseInt(parts[3]) : -1;
            String kind = series ? "tv" : "movie";
            for (String url : enabled) pending.add(CompletableFuture.supplyAsync(
                    () -> query(runner, url, tmdb, kind, season, episode, title), QUERY));
            try { CompletableFuture.allOf(pending.toArray(new CompletableFuture[0])).get(8, TimeUnit.SECONDS); }
            catch (Exception ignored) { }
            for (var job : pending) if (job.isDone() && !job.isCompletedExceptionally()) result.addAll(job.getNow(Collections.emptyList()));
        } catch (Exception ignored) { }
        finally {
            for (var job : pending) job.cancel(true);
            context.unbindService(listener);
        }
        return result;
    }

    private List<FamilyApi.Stream> query(IProviderSandbox runner, String url, int id, String kind, int season, int episode, String title) {
        List<FamilyApi.Stream> result = new ArrayList<>();
        try {
            for (Provider provider : load(url, false)) {
                boolean supported = false;
                for (int t = 0; t < provider.types().length(); t++) supported |= kind.equals(provider.types().optString(t));
                if (!supported) continue;
                String code = HttpJson.providerText(publicUrl(provider.script().toString()), NuvioScript.MAX_SOURCE);
                IProviderFetch broker = new IProviderFetch.Stub() {
                    @Override public String get(String address) {
                        try {
                            return new JSONObject(ProviderHttp.request(family, address, "GET", "{}", "{}", false)).getString("body");
                        } catch (Exception ignored) { return null; }
                    }

                    @Override public String request(String address, String method, String headers, String body, String redirect) {
                        try {
                            return ProviderHttp.request(family, address, method, headers, body, "true".equals(redirect));
                        } catch (Exception ignored) { return null; }
                    }
                };
                JSONArray rows = new JSONArray(runner.streams(code, id, kind, season, episode, broker));
                for (FamilyApi.Stream stream : FamilyApi.directStreams(family, rows, title)) {
                    try { publicUrl(stream.uri().toString()); result.add(stream); }
                    catch (Exception ignored) { }
                }
            }
        } catch (Exception ignored) { }
        return result;
    }
}
