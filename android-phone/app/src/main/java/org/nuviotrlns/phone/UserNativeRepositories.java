package org.nuviotrlns.phone;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.nuviotrlns.repos.RepoList;

final class UserNativeRepositories {
    private static final ExecutorService QUERY = Executors.newFixedThreadPool(6);
    private static final int MAX_PROVIDERS_PER_SEARCH = 72;
    static final int SEARCH_SECONDS = 30;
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

    enum State {
        SKIPPED("Sorgulanmadı"), TIMEOUT("Zaman aşımı"), JAVASCRIPT("JavaScript hatası"),
        DENIED("Erişim reddedildi"), INCOMPATIBLE("Uyumsuz sonuç"), EMPTY("Kaynak bulunamadı"),
        HTTP("HTTP isteği başarısız"), NETWORK("Ağ bağlantısı başarısız"), IDENTITY("İçerik kimliği eşleşmedi"),
        RUNTIME("Sağlayıcı motoru kullanılamadı"), READY("Oynatılabilir kaynak var");
        final String label;
        State(String label) { this.label = label; }
    }

    record Diagnostic(int repo, int provider, State state, int http, int count) {
        String display() {
            return (repo == 0 ? "Kişisel depolar" : "Depo " + repo) +
                    (provider > 0 ? " / Sağlayıcı " + provider : "") + " · " + state.label +
                    (http > 0 ? " (" + http + ")" : "") + (count > 0 ? " · " + count : "");
        }
    }
    record Search(List<FamilyApi.Stream> streams, List<Diagnostic> diagnostics) {}
    private record Repo(int index, String url, boolean enabled) {}
    private record Candidate(int repo, int order, RepoManifest.Provider provider, RepoManifest manifest) {}
    private record Answer(List<FamilyApi.Stream> streams, State state, int http) {
        Answer(State state) { this(List.of(), state, 0); }
    }
    private record Pending(Candidate candidate, AtomicBoolean started, CompletableFuture<Answer> result) {}

    boolean hasEnabled() { return snapshot().containsValue(true); }

    Search streams(String type, List<String> ids, String title) {
        List<FamilyApi.Stream> streams = new ArrayList<>();
        List<Diagnostic> reports = new ArrayList<>();
        var repos = new ArrayList<Repo>();
        for (var row : snapshot().entrySet()) repos.add(new Repo(repos.size() + 1, row.getKey(), row.getValue()));
        if (repos.isEmpty() || ids.isEmpty()) return new Search(streams, reports);
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(SEARCH_SECONDS);
        CompletableFuture<IProviderSandbox> connection = new CompletableFuture<>();
        ServiceConnection listener = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder server) {
                connection.complete(IProviderSandbox.Stub.asInterface(server));
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                connection.obtrudeException(new android.os.DeadObjectException());
            }
        };
        boolean bound = context.bindService(new Intent(context, ProviderSandbox.class), listener, Context.BIND_AUTO_CREATE);
        if (!bound) connection.completeExceptionally(new IllegalStateException());
        var manifests = new LinkedHashMap<Repo, CompletableFuture<RepoManifest>>();
        var pending = new ArrayList<Pending>();
        try {
            for (Repo repo : repos) {
                if (!repo.enabled()) { reports.add(new Diagnostic(repo.index(), 0, State.SKIPPED, 0, 0)); continue; }
                manifests.put(repo, CompletableFuture.supplyAsync(() -> {
                    try { return load(repo.url(), false); }
                    catch (Exception e) { throw new java.util.concurrent.CompletionException(e); }
                }, QUERY));
            }
            waitFor(manifests.values(), Math.min(end, System.nanoTime() + TimeUnit.SECONDS.toNanos(9)));
            var candidates = new ArrayList<Candidate>();
            boolean series = "series".equals(type);
            for (var entry : manifests.entrySet()) {
                int repo = entry.getKey().index();
                var task = entry.getValue();
                if (!task.isDone()) { reports.add(new Diagnostic(repo, 0, State.TIMEOUT, 0, 0)); continue; }
                try {
                    var manifest = task.join();
                    if (manifest.stremio() != null) candidates.add(new Candidate(repo, 0, null, manifest));
                    var scheduled = new java.util.BitSet();
                    for (var provider : manifest.providers()) {
                        int order = provider.order();
                        if (series ? provider.series() : provider.movie()) {
                            scheduled.set(order);
                            candidates.add(new Candidate(repo, order, provider, manifest));
                        }
                    }
                    for (int order = 1; order <= manifest.listed(); order++)
                        if (!scheduled.get(order)) reports.add(new Diagnostic(repo, order, State.SKIPPED, 0, 0));
                } catch (Exception error) {
                    var failure = failure(error);
                    reports.add(new Diagnostic(repo, 0, failure.state(), failure.http(), 0));
                }
            }
            candidates.sort(java.util.Comparator.comparingInt(Candidate::order));
            for (Candidate candidate : candidates) {
                if (pending.size() >= MAX_PROVIDERS_PER_SEARCH) {
                    reports.add(new Diagnostic(candidate.repo(), candidate.order(), State.SKIPPED, 0, 0));
                    continue;
                }
                var started = new AtomicBoolean();
                var future = CompletableFuture.supplyAsync(() -> {
                    if (System.nanoTime() >= end) return new Answer(State.SKIPPED);
                    started.set(true);
                    return query(connection, candidate, type, ids, title, end);
                }, QUERY);
                pending.add(new Pending(candidate, started, future));
            }
            waitFor(pending.stream().map(Pending::result).collect(java.util.stream.Collectors.toList()), end);
            for (Pending job : pending) {
                Answer result = new Answer(job.started().get() ? State.TIMEOUT : State.SKIPPED);
                if (job.result().isDone()) {
                    try { result = job.result().join(); }
                    catch (Exception error) { result = failure(error); }
                }
                streams.addAll(result.streams());
                reports.add(new Diagnostic(job.candidate().repo(), job.candidate().order(), result.state(), result.http(), result.streams().size()));
            }
        } finally {
            manifests.values().forEach(task -> task.cancel(false));
            pending.forEach(job -> job.result().cancel(false));
            if (bound) context.unbindService(listener);
        }
        reports.sort(java.util.Comparator.comparingInt(Diagnostic::repo).thenComparingInt(Diagnostic::provider));
        return new Search(streams, reports);
    }

    private static void waitFor(java.util.Collection<? extends CompletableFuture<?>> jobs, long end) {
        try {
            CompletableFuture.allOf(jobs.toArray(new CompletableFuture<?>[0]))
                    .get(Math.max(0L, end - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ignored) { }
    }

    private Answer query(CompletableFuture<IProviderSandbox> connection, Candidate candidate, String type,
                         List<String> ids, String title, long end) {
        try {
            if (candidate.provider() == null) {
                Answer result = new Answer(State.IDENTITY);
                for (String id : ids) {
                    URI stremio = candidate.manifest().stream(type, id);
                    if (stremio == null) continue;
                    try {
                        var asset = ProviderHttp.repositoryAsset(family, stremio, 128 * 1024);
                        result = collect(new JSONObject(asset.text()).getJSONArray("streams"), title, candidate.manifest().name());
                        if (result.state() != State.EMPTY) return result;
                    } catch (HttpJson.Rejected notFound) {
                        if (notFound.status != 404 && notFound.status != 410) throw notFound;
                        result = new Answer(List.of(), State.EMPTY, notFound.status);
                    }
                }
                return result;
            }
            String mediaId = ids.stream().filter(id -> id.startsWith("tmdb:")).findFirst().orElse(null);
            if (mediaId == null) return new Answer(State.IDENTITY);
            if (System.nanoTime() >= end) return new Answer(State.TIMEOUT);
            var runner = connection.get(4, TimeUnit.SECONDS);
            boolean series = "series".equals(type);
            String[] parts = mediaId.split(":");
            int id = Integer.parseInt(parts[1]);
            int season = series ? Integer.parseInt(parts[2]) : -1;
            int episode = series ? Integer.parseInt(parts[3]) : -1;
            var provider = candidate.provider();
            String code = ProviderHttp.repositoryAsset(family, provider.script(), NuvioScript.MAX_SOURCE).text();
            if (System.nanoTime() >= end) return new Answer(State.TIMEOUT);
            var network = new AtomicReference<Answer>();
            IProviderFetch broker = new IProviderFetch.Stub() {
                @Override public String get(String address) { return null; }
                @Override public String request(String address, String method, String headers, String body, String redirect) {
                    try {
                        if (System.nanoTime() >= end) throw new java.net.SocketTimeoutException();
                        String answer = ProviderHttp.request(family, address, method, headers, body, "true".equals(redirect));
                        int status = new JSONObject(answer).optInt("status");
                        if (status >= 400 && status != 404 && status != 410)
                            remember(network, failure(new HttpJson.Rejected(status)));
                        return answer;
                    } catch (IllegalArgumentException blocked) {
                        remember(network, new Answer(State.DENIED));
                        return null;
                    } catch (Exception error) { remember(network, failure(error)); return null; }
                }
            };
            String raw = runner.streams(code, id, series ? "tv" : "movie", season, episode, broker);
            if (raw.startsWith("{")) {
                String error = new JSONObject(raw).optString("error");
                if ("javascript".equals(error) && network.get() != null) return network.get();
                return new Answer(switch (error) {
                    case "timeout" -> State.TIMEOUT;
                    case "runtime" -> State.RUNTIME;
                    case "javascript" -> State.JAVASCRIPT;
                    default -> State.INCOMPATIBLE;
                });
            }
            var parsed = collect(new JSONArray(raw), title, provider.name());
            return parsed.state() == State.EMPTY && network.get() != null ? network.get() : parsed;
        } catch (Exception error) { return failure(error); }
    }

    private static void remember(AtomicReference<Answer> previous, Answer next) {
        previous.updateAndGet(before -> before == null || next.state() == State.DENIED ? next : before);
    }

    private static Answer failure(Throwable error) {
        while ((error instanceof java.util.concurrent.CompletionException ||
                error instanceof java.util.concurrent.ExecutionException) && error.getCause() != null) error = error.getCause();
        if (error instanceof HttpJson.Rejected response)
            return new Answer(List.of(), response.status == 401 || response.status == 403 || response.status == 451
                    ? State.DENIED : State.HTTP, response.status);
        if (error instanceof java.util.concurrent.TimeoutException || error instanceof java.io.InterruptedIOException)
            return new Answer(State.TIMEOUT);
        if (error instanceof android.os.RemoteException || error instanceof IllegalStateException) return new Answer(State.RUNTIME);
        if (error instanceof IllegalArgumentException || error instanceof org.json.JSONException) return new Answer(State.INCOMPATIBLE);
        return new Answer(State.NETWORK);
    }

    private Answer collect(JSONArray rows, String title, String provider) {
        List<FamilyApi.Stream> streams = new ArrayList<>();
        var seen = new java.util.HashSet<URI>();
        for (int i = 0; i < Math.min(rows.length(), 24) && streams.size() < 8; i++) {
            var stream = ProviderResult.stream(family, rows.optJSONObject(i), title, provider);
            if (stream == null || !seen.add(stream.uri())) continue;
            try { ProviderHttp.publicDns(stream.uri().getHost()); streams.add(stream); }
            catch (java.net.UnknownHostException ignored) { }
        }
        State state = !streams.isEmpty() ? State.READY : rows.length() > 0 ? State.INCOMPATIBLE : State.EMPTY;
        return new Answer(streams, state, 0);
    }
}
