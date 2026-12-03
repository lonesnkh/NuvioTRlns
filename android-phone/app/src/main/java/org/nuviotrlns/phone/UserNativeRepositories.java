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
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.nuviotrlns.repos.RepoList;

final class UserNativeRepositories {
    private static final ExecutorService QUERY = Executors.newFixedThreadPool(6);
    private static final int MAX_PROVIDERS_PER_SEARCH = 72;
    private static final AtomicLong NEXT_INSTANCE = new AtomicLong();
    private final Context context;
    private final LinkVault vault;
    private final URI family;
    private final String slot;
    private final Map<String, Installed> installed = new HashMap<>();
    private final Map<String, Map<String, Boolean>> choices = new HashMap<>();
    private final Map<String, Map<String, Boolean>> pendingChoices = new HashMap<>();
    private final Map<String, Map<String, ProviderHealth>> lastResults = new HashMap<>();
    private final Map<String, java.util.Set<String>> newProviders = new HashMap<>();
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
        try {
            JSONObject saved = new JSONObject(vault.read(slot + ":providers"));
            restoreChoices(saved.getJSONObject("choices"), choices);
            restoreChoices(saved.getJSONObject("pending"), pendingChoices);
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

    private synchronized boolean enabled(String repo, RepoManifest.Provider provider) {
        return choices.getOrDefault(repo, Map.of()).getOrDefault(RepoList.providerKey(provider.id()), provider.enabled());
    }

    private static void restoreChoices(JSONObject saved, Map<String, Map<String, Boolean>> target) throws Exception {
        for (var keys = saved.keys(); keys.hasNext();) {
            String repo = keys.next();
            target.put(repo, RepoList.providerChoices(saved.getJSONArray(repo)));
        }
    }

    private static JSONObject choicesJson(Map<String, Map<String, Boolean>> document) throws Exception {
        JSONObject json = new JSONObject();
        for (var entry : document.entrySet()) json.put(entry.getKey(), RepoList.providerChoices(entry.getValue()));
        return json;
    }

    private void persistChoices(String repo, Map<String, Boolean> values, Map<String, Boolean> pending) throws Exception {
        var updated = new HashMap<>(choices);
        updated.put(repo, values);
        var pendingDocument = new HashMap<>(pendingChoices);
        if (pending.isEmpty()) pendingDocument.remove(repo);
        else pendingDocument.put(repo, pending);
        vault.write(slot + ":providers", new JSONObject().put("choices", choicesJson(updated))
                .put("pending", choicesJson(pendingDocument)).toString());
        choices.put(repo, values);
        if (pending.isEmpty()) pendingChoices.remove(repo);
        else pendingChoices.put(repo, pending);
    }

    void syncProviderChoices(String repo, FamilySync session) throws Exception {
        if (session == null || load(repo, false).stremio() != null) return;
        for (int attempt = 0; attempt < 2; attempt++) {
            var remote = session.providerChoices(repo);
            Map<String, Boolean> pending;
            synchronized (this) { pending = new HashMap<>(pendingChoices.getOrDefault(repo, Map.of())); }
            var merged = new HashMap<>(remote.values());
            merged.putAll(pending);
            if (!pending.isEmpty() && !session.saveProviderChoices(repo, remote.revision(), merged)) continue;
            synchronized (this) {
                var remaining = new HashMap<>(pendingChoices.getOrDefault(repo, Map.of()));
                pending.forEach((key, value) -> remaining.remove(key, value));
                merged.putAll(remaining);
                persistChoices(repo, merged, remaining);
            }
            return;
        }
        throw new IllegalStateException("Aile sağlayıcı tercihleri değişti. Cihaz tercihleri saklandı.");
    }

    record ProviderHealth(Diagnostic last, long elapsedMs, int successful, int searched) {}
    record ProviderSetting(String id, String label, boolean enabled, boolean added, ProviderHealth health) {}
    record RepoSettings(String name, List<ProviderSetting> providers) {}

    RepoSettings settings(String repo) throws Exception {
        RepoManifest manifest = load(repo, false);
        synchronized (this) {
            var rows = new ArrayList<ProviderSetting>();
            for (var row : manifest.providers())
                rows.add(new ProviderSetting(row.id(), row.name(), enabled(repo, row),
                        newProviders.getOrDefault(repo, java.util.Set.of()).contains(row.id()),
                        lastResults.getOrDefault(repo, Map.of()).get(row.id())));
            return new RepoSettings(RepoManifest.displayLabel(manifest.name(), "Eklenti deposu"), rows);
        }
    }

    void setProviders(String repo, String single, boolean state) throws Exception {
        var providers = load(repo, false).providers();
        synchronized (this) {
            if (!repos.containsKey(repo)) return;
            var updated = new HashMap<>(choices.getOrDefault(repo, Map.of()));
            var pending = new HashMap<>(pendingChoices.getOrDefault(repo, Map.of()));
            for (var row : providers) if (single == null || single.equals(row.id())) {
                String key = RepoList.providerKey(row.id());
                updated.put(key, state);
                pending.put(key, state);
            }
            persistChoices(repo, updated, pending);
        }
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
        return load(url, refresh, null);
    }

    private RepoManifest load(String url, boolean refresh, ProviderSearchControl control) throws Exception {
        long now = System.nanoTime();
        synchronized (this) {
            Installed known = installed.get(url);
            if (!refresh && known != null && known.expires() > now) return known.manifest();
        }
        validate(Collections.singletonMap(url, true));
        var asset = ProviderHttp.repositoryAsset(family, URI.create(url), 192 * 1024, control);
        validate(Collections.singletonMap(asset.url().toString(), true));
        RepoManifest manifest = RepoManifest.parse(asset.url(), new JSONObject(asset.text().replaceFirst("^\\uFEFF", "")));
        synchronized (this) {
            Installed before = installed.put(url, new Installed(now + 30 * 60_000_000_000L, manifest));
            if (before != null) {
                var old = before.manifest().providers().stream().map(RepoManifest.Provider::id)
                        .collect(java.util.stream.Collectors.toSet());
                var added = newProviders.computeIfAbsent(url, key -> new java.util.HashSet<>());
                for (var provider : manifest.providers()) if (!old.contains(provider.id())) added.add(provider.id());
            }
        }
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
        DNS("Sunucu adı çözümlenemedi"), TLS("HTTPS sertifikası doğrulanamadı"),
        SIZE("Yanıt boyutu sınırı aşıldı"), UNSUPPORTED("İçerik türü desteklenmiyor"), IPC("Android aktarımı kesildi"),
        BUDGET("Sağlayıcı istek sınırına ulaştı"),
        RUNTIME("Sağlayıcı motoru kullanılamadı"), READY("Oynatılabilir kaynak var");
        final String label;
        State(String label) { this.label = label; }
    }

    record Diagnostic(int repo, int provider, String name, State state, int http, int count,
                      String stage, int observed, int limit) {
        Diagnostic(int repo, int provider, State state, int http, int count) {
            this(repo, provider, "", state, http, count, "Depo manifesti", 0, 0);
        }
        String display() {
            return (repo == 0 ? "Kişisel depolar" : "Depo " + repo) +
                    (!name.isEmpty() ? " / " + name : provider > 0 ? " / Sağlayıcı " + provider : "") + " · " + state.label +
                    (http > 0 ? " (HTTP " + http + ")" : "") + (count > 0 ? " · " + count : "") +
                    (stage.isEmpty() ? "" : " · " + stage) +
                    (limit > 0 ? " (" + observed + " / " + limit + ")" : "");
        }
    }
    record Search(List<FamilyApi.Stream> streams, List<Diagnostic> diagnostics) {}
    private record Repo(int index, String url, boolean enabled) {}
    private record Candidate(int repo, String url, int order, RepoManifest.Provider provider, RepoManifest manifest) {}
    private record Answer(List<FamilyApi.Stream> streams, State state, int http, String stage, int observed, int limit) {
        Answer(State state) { this(List.of(), state, 0, "", 0, 0); }
        Answer(List<FamilyApi.Stream> streams, State state, int http) { this(streams, state, http, "", 0, 0); }
        Answer at(String phase) { return new Answer(streams, state, http, phase, observed, limit); }
    }
    private record Pending(Candidate candidate, AtomicLong startedAt, Future<Answer> result) {}

    boolean hasEnabled() { return snapshot().containsValue(true); }

    Search streams(String type, List<String> ids, String title, boolean anime, ProviderSearchControl control) {
        List<FamilyApi.Stream> streams = new ArrayList<>();
        List<Diagnostic> reports = new ArrayList<>();
        var repos = new ArrayList<Repo>();
        for (var row : snapshot().entrySet()) repos.add(new Repo(repos.size() + 1, row.getKey(), row.getValue()));
        if (repos.isEmpty() || ids.isEmpty()) return new Search(streams, reports);
        long end = control.deadlineNanos;
        var manifests = new LinkedHashMap<Repo, CompletableFuture<RepoManifest>>();
        var completed = new ExecutorCompletionService<Answer>(QUERY);
        var running = new LinkedHashMap<Future<Answer>, Pending>();
        try {
            for (Repo repo : repos) {
                if (!repo.enabled()) { reports.add(new Diagnostic(repo.index(), 0, State.SKIPPED, 0, 0)); continue; }
                manifests.put(repo, CompletableFuture.supplyAsync(() -> {
                    try { return load(repo.url(), false, control); }
                    catch (Exception e) { throw new java.util.concurrent.CompletionException(e); }
                }, QUERY));
            }
            waitFor(manifests.values(), Math.min(end, System.nanoTime() + TimeUnit.SECONDS.toNanos(12)), control);
            var candidates = new ArrayList<Candidate>();
            boolean series = "series".equals(type);
            for (var entry : manifests.entrySet()) {
                int repo = entry.getKey().index();
                var task = entry.getValue();
                if (!task.isDone()) { reports.add(new Diagnostic(repo, 0, State.TIMEOUT, 0, 0)); continue; }
                try {
                    var manifest = task.join();
                    if (manifest.stremio() != null) candidates.add(new Candidate(repo, entry.getKey().url(), 0, null, manifest));
                    var scheduled = new java.util.BitSet();
                    for (var provider : manifest.providers()) {
                        int order = provider.order();
                        scheduled.set(order);
                        var candidate = new Candidate(repo, entry.getKey().url(), order, provider, manifest);
                        if (!enabled(entry.getKey().url(), provider)) {
                            reports.add(report(candidate, new Answer(State.SKIPPED)));
                        } else if (provider.supports(series, anime)) {
                            candidates.add(candidate);
                        } else reports.add(report(candidate, new Answer(State.UNSUPPORTED)));
                    }
                    for (int order = 1; order <= manifest.listed(); order++)
                        if (!scheduled.get(order)) reports.add(new Diagnostic(repo, order, State.SKIPPED, 0, 0));
                } catch (Exception error) {
                    var failure = failure(error);
                    reports.add(new Diagnostic(repo, 0, "", failure.state(), failure.http(), 0, "Depo manifesti · bayt",
                            failure.observed(), failure.limit()));
                }
            }
            candidates.sort(java.util.Comparator.comparingInt(Candidate::order));
            int total = Math.min(candidates.size(), MAX_PROVIDERS_PER_SEARCH);
            int next = 0, done = 0;
            long enough = end;
            int parallel = android.os.Build.VERSION.SDK_INT >= 29 ? 6 : 1;
            control.update(done, total);
            while (!control.cancelled() && System.nanoTime() < Math.min(end, enough)) {
                if (control.auto && control.familyReady())
                    enough = Math.min(enough, System.nanoTime() + TimeUnit.SECONDS.toNanos(3));
                while (running.size() < parallel && next < total &&
                        (next == 0 || end - System.nanoTime() >= TimeUnit.SECONDS.toNanos(12))) {
                    Candidate candidate = candidates.get(next++);
                    var started = new AtomicLong();
                    var future = completed.submit(() -> {
                        if (control.cancelled()) return new Answer(State.SKIPPED);
                        started.set(System.nanoTime());
                        if (candidate.provider() != null && !enabled(candidate.url(), candidate.provider()))
                            return new Answer(State.SKIPPED);
                        return query(candidate, type, ids, title,
                                Math.min(end, System.nanoTime() + TimeUnit.SECONDS.toNanos(45)), control);
                    });
                    running.put(future, new Pending(candidate, started, future));
                }
                if (running.isEmpty()) break;
                var result = completed.poll(200, TimeUnit.MILLISECONDS);
                if (result == null) continue;
                Pending job = running.remove(result);
                receive(job, streams, reports);
                control.update(++done, total);
                if (control.auto && !streams.isEmpty()) {
                    long distinct = streams.stream().map(FamilyApi.Stream::uri).distinct().limit(2).count();
                    long grace = TimeUnit.SECONDS.toNanos(distinct > 1 ? 2 : 5);
                    enough = Math.min(enough, System.nanoTime() + grace);
                }
            }
            for (Pending job : running.values())
                if (!job.result().isDone())
                    reports.add(report(job.candidate(), new Answer(enough < end || job.startedAt().get() == 0 || control.cancelled()
                            ? State.SKIPPED : State.TIMEOUT)));
                else receive(job, streams, reports);
            for (int i = next; i < candidates.size(); i++)
                reports.add(report(candidates.get(i), new Answer(State.SKIPPED)));
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } finally {
            manifests.values().forEach(task -> task.cancel(false));
            running.values().forEach(job -> job.result().cancel(true));
            control.cancel();
        }
        reports.sort(java.util.Comparator.comparingInt(Diagnostic::repo).thenComparingInt(Diagnostic::provider));
        return new Search(streams, reports);
    }

    private static Diagnostic report(Candidate candidate, Answer result) {
        String label = candidate.provider() == null ? RepoManifest.displayLabel(candidate.manifest().name(), "Stremio")
                : candidate.provider().name();
        return new Diagnostic(candidate.repo(), candidate.order(), label, result.state(), result.http(), result.streams().size(),
                result.stage(), result.observed(), result.limit());
    }

    private void receive(Pending job, List<FamilyApi.Stream> streams, List<Diagnostic> diagnostics) {
        Answer answer;
        try { answer = job.result().get(); }
        catch (Exception error) { answer = failure(error); }
        streams.addAll(answer.streams());
        Diagnostic diagnostic = report(job.candidate(), answer);
        diagnostics.add(diagnostic);
        if (job.candidate().provider() != null && answer.state() != State.SKIPPED) synchronized (this) {
            var rows = lastResults.computeIfAbsent(job.candidate().url(), key -> new HashMap<>());
            String id = job.candidate().provider().id();
            var previous = rows.get(id);
            long elapsed = Math.max(0, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - job.startedAt().get()));
            rows.put(id, new ProviderHealth(diagnostic, elapsed,
                    (previous == null ? 0 : previous.successful()) + (answer.state() == State.READY ? 1 : 0),
                    (previous == null ? 0 : previous.searched()) + 1));
        }
    }

    private static void waitFor(java.util.Collection<? extends CompletableFuture<?>> jobs, long end, ProviderSearchControl control) {
        var all = CompletableFuture.allOf(jobs.toArray(new CompletableFuture<?>[0]));
        try {
            while (!all.isDone() && !control.cancelled() && System.nanoTime() < end) {
                try { all.get(200, TimeUnit.MILLISECONDS); }
                catch (java.util.concurrent.TimeoutException ignored) { }
            }
        } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        catch (java.util.concurrent.ExecutionException ignored) { }
    }

    private Answer query(Candidate candidate, String type, List<String> ids, String title, long end, ProviderSearchControl control) {
        String stage = "Stremio HTTP · bayt";
        try {
            if (candidate.provider() == null) {
                Answer result = new Answer(State.IDENTITY);
                for (String id : ids) {
                    URI stremio = candidate.manifest().stream(type, id);
                    if (stremio == null) continue;
                    try {
                        var asset = ProviderHttp.repositoryAsset(family, stremio, ProviderParcel.HTTP, control);
                        stage = "Stremio sonuç ayrıştırma";
                        result = collect(new JSONObject(asset.text()).getJSONArray("streams"), title, candidate.manifest().name(), control);
                        if (result.state() != State.EMPTY) return result;
                    } catch (HttpJson.Rejected notFound) {
                        if (notFound.status != 404 && notFound.status != 410) throw notFound;
                        result = new Answer(List.of(), State.HTTP, notFound.status).at("Stremio HTTP");
                    }
                }
                return result;
            }
            String mediaId = ids.stream().filter(id -> id.startsWith("tmdb:")).findFirst().orElse(null);
            if (mediaId == null) return new Answer(State.IDENTITY);
            if (System.nanoTime() >= end) return new Answer(State.TIMEOUT);
            boolean series = "series".equals(type);
            String[] parts = mediaId.split(":");
            int id = Integer.parseInt(parts[1]);
            int season = series ? Integer.parseInt(parts[2]) : -1;
            int episode = series ? Integer.parseInt(parts[3]) : -1;
            var provider = candidate.provider();
            stage = "Betik indirme · bayt";
            String code = ProviderHttp.repositoryAsset(family, provider.script(), ProviderParcel.SCRIPT, control).text();
            if (System.nanoTime() >= end || control.cancelled()) return new Answer(State.TIMEOUT);
            var network = new AtomicReference<Answer>();
            IProviderFetch broker = new IProviderFetch.Stub() {
                @Override public android.os.ParcelFileDescriptor request(String address, String method, String headers, String body, String redirect) {
                    try {
                        if (System.nanoTime() >= end || control.cancelled()) throw new java.net.SocketTimeoutException();
                        String answer = ProviderHttp.request(family, address, method, headers, body, "true".equals(redirect), control);
                        int status = new JSONObject(answer).optInt("status");
                        if (status >= 400)
                            remember(network, failure(new HttpJson.Rejected(status)).at("Sağlayıcı HTTP"));
                        return ProviderParcel.write(answer);
                    } catch (IllegalArgumentException blocked) {
                        remember(network, new Answer(State.DENIED).at("Ağ erişim kuralı"));
                    } catch (Exception error) {
                        remember(network, failure(error).at("Sağlayıcı HTTP · bayt"));
                    }
                    return ProviderParcel.write("{\"ok\":false,\"status\":0,\"headers\":{},\"bodyBase64\":\"\"}");
                }
            };
            stage = "Android aktarımı · bayt";
            String raw = execute(code, id, provider.scriptType(series), season, episode, provider.id(), broker);
            if (raw.startsWith("{")) {
                var envelope = new JSONObject(raw);
                String error = envelope.optString("error");
                if ("javascript".equals(error) && network.get() != null) return network.get();
                return switch (error) {
                    case "timeout" -> new Answer(State.TIMEOUT).at("JavaScript");
                    case "runtime" -> new Answer(State.RUNTIME).at("JavaScript motoru");
                    case "ipc" -> new Answer(State.IPC).at("Android aktarımı");
                    case "javascript" -> new Answer(State.JAVASCRIPT).at("JavaScript");
                    case "request-budget" -> new Answer(State.BUDGET).at("JavaScript ağ köprüsü");
                    case "result-size", "dom-size" -> new Answer(List.of(), State.SIZE, 0,
                            error.equals("dom-size") ? "JavaScript HTML · karakter" : "JavaScript sonuç · bayt",
                            envelope.optInt("observed"), envelope.optInt("limit"));
                    default -> new Answer(State.INCOMPATIBLE).at("JavaScript sonuç sözleşmesi");
                };
            }
            stage = "Sonuç ayrıştırma";
            var parsed = collect(new JSONArray(raw), title, provider.name(), control);
            return parsed.state() == State.EMPTY && network.get() != null ? network.get() : parsed;
        } catch (Exception error) { return failure(error).at(stage); }
    }

    private String execute(String code, int id, String kind, int season, int episode, String provider, IProviderFetch broker)
            throws Exception {
        var connection = new CompletableFuture<IProviderSandbox>();
        ServiceConnection listener = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                connection.complete(IProviderSandbox.Stub.asInterface(binder));
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                connection.completeExceptionally(new android.os.DeadObjectException());
            }
        };
        Intent intent = new Intent(context, ProviderSandbox.class);
        boolean bound = android.os.Build.VERSION.SDK_INT >= 29 ?
                context.bindIsolatedService(intent, Context.BIND_AUTO_CREATE, "provider" + NEXT_INSTANCE.incrementAndGet(),
                        context.getMainExecutor(), listener) : context.bindService(intent, listener, Context.BIND_AUTO_CREATE);
        if (!bound) throw new IllegalStateException();
        try (var script = ProviderParcel.write(code)) {
            return ProviderParcel.read(connection.get(5, TimeUnit.SECONDS).streams(script, id, kind, season, episode, provider, broker),
                    ProviderParcel.RESULT);
        } finally { context.unbindService(listener); }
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
        if (error instanceof ProviderHttp.ResponseLimit size)
            return new Answer(List.of(), State.SIZE, 0, "", size.observed, size.limit);
        if (error instanceof ProviderHttp.PrivateAddress) return new Answer(State.DENIED);
        if (error instanceof java.net.UnknownHostException) return new Answer(State.DNS);
        if (error instanceof javax.net.ssl.SSLException) return new Answer(State.TLS);
        if (error instanceof android.os.RemoteException || error instanceof ProviderParcel.Transfer) return new Answer(State.IPC);
        if (error instanceof IllegalStateException) return new Answer(State.RUNTIME);
        if (error instanceof IllegalArgumentException || error instanceof org.json.JSONException) return new Answer(State.INCOMPATIBLE);
        return new Answer(State.NETWORK);
    }

    private Answer collect(JSONArray rows, String title, String provider, ProviderSearchControl control) {
        List<FamilyApi.Stream> streams = new ArrayList<>();
        var seen = new java.util.HashSet<URI>();
        Answer invalid = new Answer(State.INCOMPATIBLE).at("Oynatma sonucu · URL, ortam türü veya başlıklar");
        int probes = 0;
        for (int i = 0; i < Math.min(rows.length(), 64) && probes < 4 && streams.size() < 2 && !control.cancelled(); i++) {
            JSONObject row = rows.optJSONObject(i);
            URI uri = ProviderResult.directUri(family, row);
            if (uri == null || !seen.add(uri)) continue;
            probes++;
            try {
                var head = new JSONObject(ProviderHttp.request(family, uri.toString(), "HEAD", "{}", "{}", true, control));
                int http = head.getInt("status");
                var headers = head.getJSONObject("headers");
                String mime = http == 405 || http == 501 ? "" : headers.optString("content-type");
                if (http != 405 && http != 501 && (http < 200 || http >= 300)) {
                    invalid = failure(new HttpJson.Rejected(http)).at("Video HTTPS denetimi");
                    continue;
                }
                if (mime.toLowerCase(java.util.Locale.ROOT).startsWith("text/html") && http < 300) continue;
                var stream = ProviderResult.stream(family, row, title, provider, mime);
                if (stream != null) streams.add(stream);
            } catch (Exception error) { invalid = failure(error).at("Video HTTPS denetimi"); }
        }
        if (!streams.isEmpty()) return new Answer(streams, State.READY, 0);
        return rows.length() > 0 ? invalid : new Answer(State.EMPTY).at("Sağlayıcı boş liste döndürdü");
    }
}
