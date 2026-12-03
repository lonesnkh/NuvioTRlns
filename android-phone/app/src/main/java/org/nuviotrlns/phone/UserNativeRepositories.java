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
    private final java.util.Set<String> localStremio = new java.util.HashSet<>();
    private int revision;
    private boolean dirty;
    private record Installed(long expires, RepoManifest manifest) {}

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
            JSONArray local = previous.optJSONArray("localStremio");
            if (local != null) for (int i = 0; i < local.length(); i++) localStremio.add(local.optString(i));
        } catch (Exception ignored) { }
    }

    synchronized Map<String, Boolean> snapshot() { return new LinkedHashMap<>(repos); }

    synchronized void save(Map<String, Boolean> replacement) throws Exception {
        validate(replacement);
        var original = syncedRows(repos);
        for (String url : replacement.keySet()) {
            Installed row = installed.get(url);
            if (row == null) continue;
            if (row.manifest().stremio() != null) localStremio.add(url);
            else localStremio.remove(url);
        }
        persist(replacement, revision, dirty || !original.equals(syncedRows(replacement)));
    }

    private Map<String, Boolean> syncedRows(Map<String, Boolean> all) {
        var result = new LinkedHashMap<>(all);
        localStremio.forEach(result::remove);
        return result;
    }

    private void persist(Map<String, Boolean> replacement, int nextRevision, boolean pending) throws Exception {
        vault.write(slot, new JSONObject().put("repositories", RepoList.json(replacement))
                .put("revision", nextRevision).put("dirty", pending)
                .put("localStremio", new JSONArray(localStremio)).toString());
        repos = new LinkedHashMap<>(replacement);
        localStremio.retainAll(repos.keySet());
        revision = nextRevision;
        dirty = pending;
        installed.keySet().retainAll(repos.keySet());
    }

    synchronized String sync(FamilySync familySync, boolean useRemote) throws Exception {
        if (familySync == null) return "Depolar bu cihazda saklandı.";
        if (dirty && !useRemote) {
            int accepted = familySync.saveRepositories(revision, RepoList.json(syncedRows(repos)));
            if (accepted < 0) return "Başka cihaz listeyi değiştirdi. Bu cihazdaki liste korundu.";
            persist(repos, accepted, false);
        } else {
            FamilySync.RepoSnapshot remote = familySync.repositories();
            Map<String, Boolean> replacement = RepoList.parse(remote.rows());
            validate(replacement);
            for (var row : repos.entrySet()) if (localStremio.contains(row.getKey())) replacement.put(row.getKey(), row.getValue());
            if (replacement.size() > 16) return "Aile listesiyle birlikte 16 depo sınırı aşılıyor. Bu cihazdaki liste korundu.";
            persist(replacement, remote.revision(), false);
        }
        return "Aile hesabıyla eşitlendi.";
    }

    void validate(Map<String, Boolean> replacement) {
        for (String url : replacement.keySet()) {
            if (RepoList.restricted(url, family.toString()))
                throw new IllegalArgumentException("Bu depo için entegrasyon izni doğrulanmadı.");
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

    private RepoManifest load(String url, boolean refresh) throws Exception {
        long now = System.nanoTime();
        synchronized (this) {
            Installed known = installed.get(url);
            if (!refresh && known != null && known.expires() > now) return known.manifest();
        }
        validate(Collections.singletonMap(url, true));
        var asset = ProviderHttp.repositoryAsset(family, URI.create(url), 192 * 1024);
        validate(Collections.singletonMap(asset.url().toString(), true));
        RepoManifest manifest = RepoManifest.parse(asset.url(), new JSONObject(asset.text().replaceFirst("^\\uFEFF", "")));
        synchronized (this) { installed.put(url, new Installed(now + 30 * 60_000_000_000L, manifest)); }
        return manifest;
    }

    String check(String url) throws Exception {
        return load(url, true).stremio() != null ? "Stremio" : "Native Nuvio";
    }

    static String problem(Exception error) {
        if (error instanceof HttpJson.Rejected refused) {
            if (refused.status == 401 || refused.status == 403) return "Depo erişime izin vermedi (HTTP " + refused.status + ").";
            if (refused.status == 404) return "Bu adreste manifest bulunamadı (HTTP 404).";
            if (refused.status == 429) return "Depo istek sınırına ulaştı. Bir süre sonra yenileyin.";
            return "Depo sunucusu HTTP " + refused.status + " döndürdü.";
        }
        if (error instanceof java.net.SocketTimeoutException || error instanceof java.io.InterruptedIOException)
            return "Depo zamanında yanıt vermedi.";
        if (error instanceof javax.net.ssl.SSLException) return "Deponun HTTPS sertifikası doğrulanamadı.";
        if (error instanceof java.net.UnknownHostException) return "Depo adı çözümlenemedi veya özel ağa yöneliyor.";
        if (error instanceof org.json.JSONException) return "Sunucu geçerli bir eklenti manifesti döndürmedi.";
        if (error instanceof IllegalArgumentException && error.getMessage() != null) return error.getMessage();
        if (error instanceof java.io.IOException && error.getMessage() != null &&
                (error.getMessage().startsWith("Depo ") || error.getMessage().startsWith("Çok fazla")))
            return error.getMessage();
        return "Depo sunucusuna bağlanılamadı.";
    }

    List<FamilyApi.Stream> streams(String type, String id, String title) {
        if (!EndpointPolicy.isMediaId(id, "series".equals(type))) return Collections.emptyList();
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
            for (String url : enabled) pending.add(CompletableFuture.supplyAsync(
                    () -> query(connection, url, type, id, title), QUERY));
            try { CompletableFuture.allOf(pending.toArray(new CompletableFuture[0])).get(14, TimeUnit.SECONDS); }
            catch (Exception ignored) { }
            for (var job : pending) if (job.isDone() && !job.isCompletedExceptionally()) result.addAll(job.getNow(Collections.emptyList()));
        } catch (Exception ignored) { }
        finally {
            for (var job : pending) job.cancel(true);
            context.unbindService(listener);
        }
        return result;
    }

    private List<FamilyApi.Stream> query(CompletableFuture<IProviderSandbox> connection, String url, String type, String mediaId, String title) {
        List<FamilyApi.Stream> result = new ArrayList<>();
        try {
            RepoManifest manifest = load(url, false);
            URI stremio = manifest.stream(type, mediaId);
            if (stremio != null) {
                var asset = ProviderHttp.repositoryAsset(family, stremio, 128 * 1024);
                collect(result, new JSONObject(asset.text()).getJSONArray("streams"), title, manifest.name());
                return result;
            }
            if (!mediaId.startsWith("tmdb:")) return result;
            var runner = connection.get(3, TimeUnit.SECONDS);
            boolean series = "series".equals(type);
            String[] parts = mediaId.split(":");
            int id = Integer.parseInt(parts[1]);
            int season = series ? Integer.parseInt(parts[2]) : -1;
            int episode = series ? Integer.parseInt(parts[3]) : -1;
            int tried = 0;
            for (var provider : manifest.providers()) {
                if (series ? !provider.series() : !provider.movie()) continue;
                if (Thread.currentThread().isInterrupted() || tried++ >= 8 || result.size() >= 12) break;
                try {
                String code = ProviderHttp.repositoryAsset(family, provider.script(), NuvioScript.MAX_SOURCE).text();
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
                JSONArray rows = new JSONArray(runner.streams(code, id, series ? "tv" : "movie", season, episode, broker));
                collect(result, rows, title, provider.name());
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        return result;
    }

    private void collect(List<FamilyApi.Stream> result, JSONArray rows, String title, String provider) {
        for (FamilyApi.Stream stream : FamilyApi.directStreams(family, rows, title)) {
            try { publicUrl(stream.uri().toString()); result.add(stream.withProvider(provider)); }
            catch (Exception ignored) { }
        }
    }
}
