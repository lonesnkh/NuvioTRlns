package org.nuviotrlns.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import org.json.JSONArray;
import org.json.JSONObject;
import org.nuviotrlns.update.AppUpdater;
import org.nuviotrlns.update.ReleaseManifest;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@UnstableApi
public final class MainActivity extends Activity {
    private AppUpdater updater() { return new AppUpdater(this, BuildConfig.UPDATE_CHANNEL, BuildConfig.UPDATE_PUBLIC_KEY); }
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService updates = Executors.newSingleThreadExecutor();
    private LinkVault vault;
    private FamilyApi api;
    private FamilySync sync;
    private UserNativeRepositories nativeRepos;
    private JSONObject familyManifest;
    private LinearLayout content;
    private TextView status;
    private ExoPlayer player;
    private int screen;
    private int loadingScreen = -1;
    private boolean updating;
    private boolean catalogOpen;
    private String type = "movie";
    private String collection = FamilyApi.APPROVED;
    private String query = "";
    private int offset;
    private String category = "Popüler";
    private boolean originalAudio;
    private String playingKey;
    private int playingRevision;
    private long checkpointPosition = -1;
    private final android.os.Handler playbackClock = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable saveProgress = new Runnable() {
        @Override public void run() {
            if (player == null || playingKey == null) return;
            if (player.isPlaying()) checkpointPlayback();
            playbackClock.postDelayed(this, 120_000);
        }
    };

    private record Playable(List<FamilyApi.Stream> streams, FamilySync.Resume resume) {}

    private interface Success<T> { void accept(T value); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        vault = new LinkVault(this);
        String stored = vault.read();
        try { if (!stored.isEmpty()) api = new FamilyApi(stored); }
        catch (IllegalArgumentException e) { vault.clear(); }
        if (api != null) {
            sync = FamilySync.open(vault, api);
            nativeRepos = new UserNativeRepositories(this, vault, api);
        }
        originalAudio = getPreferences(MODE_PRIVATE).getBoolean("originalAudio", false);
        if (api == null) showLogin(); else showFamilyHome();
        if (updater().configured()) {
            long now = System.currentTimeMillis();
            long last = getPreferences(MODE_PRIVATE).getLong("lastReleaseCheck", 0);
            if (now - last >= 6 * 3_600_000L) {
                getPreferences(MODE_PRIVATE).edit().putLong("lastReleaseCheck", now).apply();
                checkRelease(false);
            }
        }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void page(String title, boolean scroll) {
        screen++;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(247, 249, 253));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(dp(18) + insets.getSystemWindowInsetLeft(), dp(12) + insets.getSystemWindowInsetTop(),
                    dp(18) + insets.getSystemWindowInsetRight(), dp(12) + insets.getSystemWindowInsetBottom());
            return insets;
        });
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        if (scroll) {
            ScrollView viewport = new ScrollView(this);
            viewport.addView(content);
            root.addView(viewport, new LinearLayout.LayoutParams(-1, -1));
        } else root.addView(content, new LinearLayout.LayoutParams(-1, -1));
        setContentView(root);
        root.requestApplyInsets();
        TextView heading = text(title, 25);
        heading.setPadding(0, 0, 0, dp(8));
        status = text("", 14);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(Color.rgb(27, 42, 62));
        content.addView(view);
        return view;
    }

    private Button button(String label, Runnable action) {
        Button view = new Button(this);
        view.setText(label);
        view.setAllCaps(false);
        view.setOnClickListener(v -> action.run());
        content.addView(view);
        return view;
    }

    private EditText input(String hint, int mode, String initial) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setSingleLine(true);
        edit.setInputType(mode);
        edit.setText(initial);
        if ((mode & InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_PASSWORD) {
            edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        content.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        return edit;
    }

    private <T> void load(String note, Callable<T> action, Success<T> result) {
        int current = screen;
        if (loadingScreen == current) return;
        loadingScreen = current;
        status.setText(note);
        io.execute(() -> {
            try {
                T value = action.call();
                runOnUiThread(() -> {
                    if (loadingScreen == current) loadingScreen = -1;
                    if (!isFinishing() && !isDestroyed() && current == screen) {
                        status.setText("");
                        result.accept(value);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (loadingScreen == current) loadingScreen = -1;
                    if (!isFinishing() && !isDestroyed() && current == screen)
                        status.setText("İstek tamamlanamadı. Bağlantıyı veya aile oturumunu kontrol edin.");
                });
            }
        });
    }

    private void showLogin() {
        catalogOpen = false;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        page("NuvioTRlns · Aile hesabı", true);
        EditText server = BuildConfig.FAMILY_ORIGIN.isEmpty()
                ? input("Aile sunucusu", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, "") : null;
        EditText email = input("E-posta", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, "");
        EditText password = input("Parola", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, "");
        button("Giriş yap", () -> {
            String address = server == null ? BuildConfig.FAMILY_ORIGIN : server.getText().toString();
            String user = email.getText().toString(), pass = password.getText().toString();
            if (user.trim().isEmpty() || pass.isEmpty() || pass.length() > 200) { status.setText("E-posta ve parolanızı girin."); return; }
            password.setText("");
            load("Aile hesabı doğrulanıyor…", () -> {
                FamilyApi.Login session = FamilyApi.login(address, user, pass);
                vault.write(session.api().link());
                FamilySync.save(vault, session);
                return session.api();
            }, family -> {
                api = family;
                sync = FamilySync.open(vault, api);
                nativeRepos = new UserNativeRepositories(this, vault, api);
                collection = FamilyApi.APPROVED;
                showFamilyHome();
            });
        });
        if (updater().configured()) button("Güncellemeleri kontrol et", () -> checkRelease(true));
        credits();
    }

    private void credits() {
        button("Hakkında · TMDB", () -> new AlertDialog.Builder(this).setTitle("The Movie Database").setIcon(R.drawable.rating_tmdb)
                .setMessage("This product uses the TMDB API but is not endorsed or certified by TMDB.\n\nTürkiye platform verileri: JustWatch.")
                .setPositiveButton("TMDB", (dialog, which) -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.themoviedb.org"))))
                .setNegativeButton("Kapat", null).show());
    }

    private void showFamilyHome() {
        catalogOpen = true;
        page("NuvioTRlns", true);
        FamilyApi family = api;
        button("Yeniden dene", this::showFamilyHome);
        button("Aile hesabından çık", this::offerSignOut);
        load("Aile kaynakları hazırlanıyor…", family::manifest, manifest -> {
            familyManifest = manifest;
            showCatalog();
            io.execute(family::prepareNative);
            UserNativeRepositories repos = nativeRepos;
            FamilySync session = sync;
            io.execute(() -> {
                try { repos.sync(session, false); } catch (Exception unavailable) { }
            });
        });
    }

    private void showCatalog() {
        releasePlayer();
        catalogOpen = true;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        page("NuvioTRlns", true);
        List<String> enabled = FamilyApi.availableCatalogs(familyManifest, type);
        if (!enabled.isEmpty() && !enabled.contains(collection)) collection = enabled.get(0);
        EditText search = input("Türkçe veya orijinal adla ara", InputType.TYPE_CLASS_TEXT, query);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        Runnable submit = () -> { query = search.getText().toString().trim(); offset = 0; showCatalog(); };
        search.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            submit.run();
            return true;
        });
        button("Ara", submit);
        switcher("Film", "Dizi", type.equals("movie"), value -> {
            type = value ? "movie" : "series"; category = "Popüler"; offset = 0; showCatalog();
        });
        if (enabled.size() > 1) switcher("Oynatılabilir", "TMDB Keşif", collection.equals(FamilyApi.APPROVED),
                value -> { collection = value ? FamilyApi.APPROVED : FamilyApi.DISCOVERY; offset = 0; showCatalog(); });
        if (enabled.contains(FamilyApi.DISCOVERY) && query.isEmpty() && collection.equals(FamilyApi.DISCOVERY)) {
            button("Kategori · " + category, () -> {
                FamilyApi family = api;
                String mediaType = type;
                load("Kategoriler alınıyor…", () -> family.categories(mediaType), options ->
                    new AlertDialog.Builder(this).setTitle("Keşif kategorisi")
                        .setItems(options.toArray(new String[0]), (dialog, index) -> {
                            category = options.get(index); offset = 0; showCatalog();
                        }).setNegativeButton("Kapat", null).show());
            });
        }
        Switch audio = new Switch(this);
        audio.setText("Orijinal sesi tercih et");
        audio.setChecked(originalAudio);
        audio.setOnCheckedChangeListener((view, checked) -> {
            originalAudio = checked;
            getPreferences(MODE_PRIVATE).edit().putBoolean("originalAudio", checked).apply();
        });
        content.addView(audio);
        if (sync != null) button("İzlemeye devam et", this::showWatching);
        button("Nuvio depoları", this::showRepositories);
        button("Aile hesabından çık", this::offerSignOut);
        if (enabled.isEmpty()) {
            status.setText("Aile sunucusu bu tür için bir katalog sunmuyor.");
            return;
        }
        FamilyApi family = api;
        String selectedType = type, selectedCollection = collection, selectedQuery = query;
        int selectedOffset = offset;
        String selectedCategory = category;
        load("Katalog yükleniyor…", () -> family.catalog(selectedType, selectedCollection, selectedQuery, selectedOffset,
                selectedCategory), rows -> {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null || !EndpointPolicy.isMediaId(row.optString("id"), false)) continue;
                String title = row.optString("name", "İçerik");
                String year = row.optString("releaseInfo");
                button(year.isEmpty() ? title : title + " · " + year, () -> showDetail(selectedType, row));
            }
            if (rows.length() == 0) status.setText(selectedCollection.equals(FamilyApi.APPROVED)
                    ? "Bu sayfada izinli yayın kaydı bulunamadı." : "Bu sayfada içerik bulunamadı.");
            int step = selectedCollection.equals(FamilyApi.DISCOVERY) ? 20 : 24;
            if (offset > 0) button("Önceki sayfa", () -> { offset = Math.max(0, offset - step); showCatalog(); });
            if (rows.length() > 0 && offset + step <= 9980) button("Sonraki sayfa", () -> { offset += step; showCatalog(); });
            if (updater().configured()) button("Güncellemeleri kontrol et", () -> checkRelease(true));
            credits();
        });
    }

    private void offerSignOut() {
        new AlertDialog.Builder(this).setTitle("Aile bağlantısını bu cihazdan kaldır")
                .setPositiveButton("Kaldır", (dialog, which) -> {
                    if (sync != null) sync.close();
                    vault.clear();
                    api = null;
                    sync = null;
                    nativeRepos = null;
                    familyManifest = null;
                    query = "";
                    offset = 0;
                    showLogin();
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    private void showRepositories() {
        UserNativeRepositories repos = nativeRepos;
        FamilySync session = sync;
        catalogOpen = false;
        page("Nuvio depoları", true);
        button("Kataloğa dön", this::showCatalog);
        EditText address = input("HTTPS manifest bağlantısı veya depo listesi", InputType.TYPE_CLASS_TEXT, "");
        address.setSingleLine(false);
        address.setMinLines(3);
        button("Depoları içe aktar", () -> new AlertDialog.Builder(this)
                .setTitle("Depoları etkinleştir")
                .setMessage("Yalnızca kurma ve içerik erişim izniniz olan depoları ekleyin. Uygulama listedeki depolardan sağlayıcı kodu çalıştırır.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("İznim var", (dialog, which) -> {
                    String value = address.getText().toString();
                    load("Depolar denetleniyor…", () -> {
                        var additions = org.nuviotrlns.repos.RepoList.importText(value);
                        repos.validate(additions);
                        var changed = repos.snapshot();
                        changed.putAll(additions);
                        org.nuviotrlns.repos.RepoList.json(changed);
                        for (String url : additions.keySet()) repos.check(url);
                        repos.save(changed);
                        return synchronizeRepositories(repos, session);
                    }, message -> { showRepositories(); status.setText(message); });
                }).show());
        if (session != null) button("Aile hesabındaki listeyi al", () -> new AlertDialog.Builder(this)
                .setTitle("Aile listesini al")
                .setMessage("Bu cihazdaki eşitlenmemiş depo değişiklikleri aile listesindeki değerlerle değiştirilecek.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Listeyi al", (dialog, which) ->
                        load("Aile listesi yükleniyor…", () -> repos.sync(session, true),
                                message -> { showRepositories(); status.setText(message); })).show());
        for (var repo : repos.snapshot().entrySet()) button(repo.getKey(), () -> new AlertDialog.Builder(this)
                .setTitle(repo.getKey())
                .setItems(new String[]{repo.getValue() ? "Devre dışı bırak" : "Etkinleştir", "Yenile", "Kaldır"}, (dialog, action) ->
                        load("Depo işleniyor…", () -> {
                            var updated = repos.snapshot();
                            if (action == 1) { repos.check(repo.getKey()); return "Depo güncellendi."; }
                            if (action == 2) updated.remove(repo.getKey());
                            else updated.put(repo.getKey(), !repo.getValue());
                            repos.save(updated);
                            return synchronizeRepositories(repos, session);
                        }, message -> { showRepositories(); status.setText(message); }))
                .setNegativeButton("Kapat", null).show());
    }

    private static String synchronizeRepositories(UserNativeRepositories repos, FamilySync session) {
        try { return repos.sync(session, false); }
        catch (Exception unavailable) { return "Cihaza kaydedildi. Aile eşitlemesi şu anda kullanılamıyor."; }
    }

    private void showWatching() {
        FamilySync familySync = sync;
        FamilyApi family = api;
        catalogOpen = false;
        page("İzlemeye devam et", true);
        button("Kataloğa dön", this::showCatalog);
        load("İzleme ilerlemesi yükleniyor…", familySync::watching, keys -> {
            if (keys.isEmpty()) status.setText("Devam edilecek içerik yok.");
            for (String key : keys) {
                String[] parts = key.split("/", 2);
                if (parts.length != 2 || !EndpointPolicy.isMediaId(parts[1], parts[0].equals("series"))) continue;
                String id = parts[1];
                String metadataId = parts[0].equals("series") ? id.substring(0, id.lastIndexOf(':')) : id;
                if (parts[0].equals("series")) metadataId = metadataId.substring(0, metadataId.lastIndexOf(':'));
                String showId = metadataId;
                button((parts[0].equals("movie") ? "Film" : "Bölüm") + " · " + id, () -> {
                    load("İçerik bilgisi alınıyor…", () -> family.detail(parts[0], showId), metadata ->
                            sources(parts[0], id, metadata == null ? id : metadata.optString("name", id)));
                });
            }
        });
    }

    private void switcher(String left, String right, boolean selected, Success<Boolean> selectedSide) {
        LinearLayout row = new LinearLayout(this);
        Button a = new Button(this), b = new Button(this);
        a.setAllCaps(false); b.setAllCaps(false);
        a.setText(left); b.setText(right);
        a.setEnabled(!selected); b.setEnabled(selected);
        a.setOnClickListener(v -> selectedSide.accept(true));
        b.setOnClickListener(v -> selectedSide.accept(false));
        row.addView(a, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(row);
    }

    private void showDetail(String contentType, JSONObject item) {
        catalogOpen = false;
        String id = item.optString("id");
        String title = item.optString("name", "İçerik");
        page(title, true);
        button("Kataloğa dön", this::showCatalog);
        String overview = item.optString("description");
        if (!overview.trim().isEmpty()) text(overview, 17);
        if (contentType.equals("movie")) {
            button("Oynat", () -> sources(contentType, id, title));
        } else {
            FamilyApi family = api;
            load("Bölümler aranıyor…", () -> family.detail(contentType, id), info -> {
                JSONArray episodes = info == null ? null : info.optJSONArray("videos");
                if (episodes == null || episodes.length() == 0) {
                    status.setText("Bu içerik için bölüm bilgisi bulunamadı.");
                    return;
                }
                for (int i = 0; i < episodes.length(); i++) {
                    JSONObject row = episodes.optJSONObject(i);
                    if (row == null || !EndpointPolicy.isMediaId(row.optString("id"), true)) continue;
                    String label = "S" + row.optInt("season") + " B" + row.optInt("episode") + " · " + row.optString("title");
                    button(label, () -> sources(contentType, row.optString("id"), title + " · " + label));
                }
            });
        }
    }

    private void sources(String contentType, String id, String title) {
        FamilyApi family = api;
        FamilySync familySync = sync;
        UserNativeRepositories repos = nativeRepos;
        boolean preference = originalAudio;
        load("İzinli kaynaklar aranıyor…", () -> {
            var sources = new java.util.LinkedHashMap<java.net.URI, FamilyApi.Stream>();
            try {
                for (var stream : family.streams(contentType, id, preference, title)) sources.putIfAbsent(stream.uri(), stream);
            } catch (Exception e) {
                if (repos.snapshot().isEmpty()) throw e;
            }
            for (var stream : repos.streams(contentType, id, title)) sources.putIfAbsent(stream.uri(), stream);
            List<FamilyApi.Stream> streams = new java.util.ArrayList<>(sources.values());
            FamilySync.Resume resume = familySync == null || streams.isEmpty() ?
                    new FamilySync.Resume(0, -1) : familySync.resume(contentType + "/" + id);
            return new Playable(streams, resume);
        }, playable -> {
            List<FamilyApi.Stream> streams = playable.streams();
            if (streams.isEmpty()) { status.setText("Bu içerik için erişebildiğiniz video kaynağı bulunamadı."); return; }
            openPlayer(contentType, id, title, streams, playable.resume());
        });
    }

    private void openPlayer(String contentType, String id, String title, List<FamilyApi.Stream> streams, FamilySync.Resume resume) {
        releasePlayer();
        playingKey = contentType + "/" + id;
        playingRevision = resume.revision();
        page(title, false);
        button("Kataloğa dön", this::showCatalog);
        int[] selected = {0};
        if (streams.size() > 1) button("Kaynak seç", () -> {
            if (loadingScreen == screen || player == null) return;
            String[] labels = streams.stream().map(FamilyApi.Stream::title).toArray(String[]::new);
            new AlertDialog.Builder(this).setTitle("Video kaynağı")
                    .setSingleChoiceItems(labels, selected[0], (dialog, which) -> {
                        dialog.dismiss();
                        if (player == null || which == selected[0]) return;
                        selected[0] = which;
                        startStream(contentType, id, streams.get(which), Math.max(0, player.getCurrentPosition()));
                    }).setNegativeButton("Kapat", null).show();
        });
        PlayerView video = new PlayerView(this);
        video.setUseController(true);
        content.addView(video, new LinearLayout.LayoutParams(-1, 0, 1));
        player = new ExoPlayer.Builder(this).setMediaSourceFactory(new DefaultMediaSourceFactory(
                new DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(false))).build();
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguage(originalAudio ? null : "tr").setPreferredTextLanguage("tr").build());
        video.setPlayer(player);
        player.addListener(new Player.Listener() {
            @Override public void onPlayerError(PlaybackException error) {
                if (loadingScreen == screen) return;
                if (player != null && selected[0] + 1 < streams.size()) {
                    selected[0]++;
                    startStream(contentType, id, streams.get(selected[0]), Math.max(0, player.getCurrentPosition()));
                } else status.setText("Video kaynağı açılamadı.");
            }
        });
        startStream(contentType, id, streams.get(0), resume.position());
        playbackClock.postDelayed(saveProgress, 120_000);
    }

    private void startStream(String contentType, String id, FamilyApi.Stream stream, long position) {
        FamilyApi family = api;
        load("Video ve Türkçe altyazı hazırlanıyor…", () -> {
            try { return family.subtitles(contentType, id, stream); }
            catch (Exception ignored) { return null; }
        }, subtitle -> {
            if (player == null) return;
            MediaItem.Builder item = new MediaItem.Builder().setUri(Uri.parse(stream.uri().toString()));
            String path = stream.uri().getPath().toLowerCase(Locale.ROOT);
            if (path.endsWith(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8);
            if (path.endsWith(".mpd")) item.setMimeType(MimeTypes.APPLICATION_MPD);
            if (subtitle != null) item.setSubtitleConfigurations(Collections.singletonList(
                    new MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitle.toString())).setMimeType(MimeTypes.TEXT_VTT)
                            .setLanguage("tr").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()));
            player.setMediaItem(item.build(), Math.max(0, position));
            player.prepare();
            player.play();
        });
    }

    private void checkRelease(boolean manual) {
        AppUpdater updater = updater();
        if (!updater.configured() || updating) return;
        updating = true;
        updates.execute(() -> {
            try {
                ReleaseManifest.Release release = updater.check();
                runOnUiThread(() -> {
                    updating = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (release == null) {
                        if (manual) Toast.makeText(this, "Yeni doğrulanmış sürüm yok.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    new AlertDialog.Builder(this).setTitle("NuvioTRlns güncellemesi")
                            .setMessage("İmzalı sürüm " + release.version() + " hazır.")
                            .setPositiveButton("İndir ve doğrula", (d, n) -> install(updater, release))
                            .setNegativeButton("Daha sonra", null).show();
                });
            } catch (Exception ignored) {
                runOnUiThread(() -> {
                    updating = false;
                    if (manual && !isDestroyed()) Toast.makeText(this, "Güncelleme doğrulanamadı.", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void install(AppUpdater updater, ReleaseManifest.Release release) {
        if (updating) return;
        updating = true;
        updates.execute(() -> {
            try {
                Intent confirmation = updater.prepareInstallation(release);
                runOnUiThread(() -> {
                    updating = false;
                    if (!isFinishing() && !isDestroyed()) {
                        try { startActivity(confirmation); }
                        catch (Exception e) { Toast.makeText(this, "Android kurulum ekranı açılamadı.", Toast.LENGTH_LONG).show(); }
                    }
                });
            } catch (Exception ignored) {
                runOnUiThread(() -> {
                    updating = false;
                    if (!isDestroyed()) Toast.makeText(this, "APK güvenlik kontrolünden geçmedi.", Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void checkpointPlayback() {
        FamilySync familySync = sync;
        if (familySync == null || player == null || playingKey == null || player.getDuration() <= 0) return;
        long position = Math.min(player.getDuration(), player.getCurrentPosition());
        if ((position < 5_000 && checkpointPosition < 0) || position == checkpointPosition) return;
        try {
            familySync.checkpoint(playingKey, playingRevision, position, player.getDuration(), checkpointPosition < 0);
            checkpointPosition = position;
            io.execute(() -> {
                try { familySync.flush(); } catch (Exception retryOnNextUse) { }
            });
        } catch (Exception e) {
            Toast.makeText(this, "İzleme ilerlemesi bu cihazda kaydedilemedi.", Toast.LENGTH_SHORT).show();
        }
    }

    private void releasePlayer() {
        playbackClock.removeCallbacks(saveProgress);
        checkpointPlayback();
        checkpointPosition = -1;
        playingKey = null;
        if (player != null) { player.release(); player = null; }
    }

    @Override public void onBackPressed() {
        if (!catalogOpen && api != null) showCatalog();
        else super.onBackPressed();
    }

    @Override protected void onStop() {
        if (player != null) { player.pause(); checkpointPlayback(); }
        super.onStop();
    }

    @Override protected void onDestroy() {
        releasePlayer();
        io.shutdownNow();
        updates.shutdownNow();
        super.onDestroy();
    }
}
