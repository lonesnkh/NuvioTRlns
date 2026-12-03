package org.nuviotrlns.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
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
    private static final int NIGHT = 0xff11151e, PANEL = 0xff202837, INK = 0xfff1f5fb, MINT = 0xff81e0c8;
    private enum Hub { HOME, DISCOVER, SEARCH, LIBRARY, SETTINGS }
    private final CatalogArtwork artwork = new CatalogArtwork();
    private LinearLayout pageRoot;
    private Hub hub = Hub.HOME;
    private Runnable pendingSearch;
    private AppUpdater updater() { return new AppUpdater(this, BuildConfig.UPDATE_CHANNEL, BuildConfig.UPDATE_PUBLIC_KEY); }
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService sourceSearch = Executors.newSingleThreadExecutor();
    private ProviderSearchControl activeSearch;
    private final ExecutorService updates = Executors.newSingleThreadExecutor();
    private LinkVault vault;
    private FamilyApi api;
    private FamilySync sync;
    private FamilySync household;
    private String profileId = "";
    private boolean profilesAvailable;
    private boolean choosingProfile;
    private boolean editingProfile;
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
    private boolean autoSync;
    private boolean autoSource;
    private volatile int subtitleDelayMs;
    private int controlGeneration;
    private Runnable stallTimer;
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

    private record Playable(List<FamilyApi.Stream> streams, FamilySync.Resume resume,
                            List<UserNativeRepositories.Diagnostic> diagnostics, boolean familyUnavailable) {}

    private interface Success<T> { void accept(T value); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        vault = new LinkVault(this);
        String stored = vault.read();
        try { if (!stored.isEmpty()) api = new FamilyApi(stored); }
        catch (IllegalArgumentException e) { vault.clear(); }
        if (api != null) {
            sync = FamilySync.open(vault, api);
            household = sync;
            nativeRepos = new UserNativeRepositories(this, vault, api);
        }
        originalAudio = getPreferences(MODE_PRIVATE).getBoolean("originalAudio", false);
        autoSync = getPreferences(MODE_PRIVATE).getBoolean("autoSync", true);
        autoSource = getPreferences(MODE_PRIVATE).getBoolean("autoSource", true);
        subtitleDelayMs = getPreferences(MODE_PRIVATE).getInt("subtitleDelayMs", 0);
        if (api == null) showLogin(); else showProfiles(true);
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
        cancelSourceSearch();
        if (pendingSearch != null) playbackClock.removeCallbacks(pendingSearch);
        screen++;
        LinearLayout root = new LinearLayout(this);
        pageRoot = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(NIGHT);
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
            root.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
        } else root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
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
        view.setTextColor(INK);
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
        load(note, action, result, error -> "İstek tamamlanamadı. Bağlantıyı veya aile oturumunu kontrol edin.");
    }

    private <T> void load(String note, Callable<T> action, Success<T> result,
                          java.util.function.Function<Exception, String> explain) {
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
                        status.setText(explain.apply(e));
                });
            }
        });
    }

    private void showLogin() {
        catalogOpen = false;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        page("NuvioTRlns · Aile bağlantısı", true);
        EditText server = BuildConfig.FAMILY_ORIGIN.isEmpty()
                ? input("Aile sunucusu", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, "") : null;
        EditText field = input("Aile erişim anahtarı",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, "");
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setSaveEnabled(false);
        button("Cihazı bağla", () -> {
            String address = server == null ? BuildConfig.FAMILY_ORIGIN : server.getText().toString();
            String code;
            try { code = FamilyApi.familyKey(field.getText().toString()); }
            catch (IllegalArgumentException invalid) { status.setText(invalid.getMessage()); return; }
            load("Aile bağlantısı doğrulanıyor…", () -> {
                FamilyApi.Login session = FamilyApi.connect(address, code);
                FamilySync.save(vault, session);
                return session.api();
            }, family -> {
                field.setText("");
                api = family;
                sync = FamilySync.open(vault, api);
                household = sync;
                nativeRepos = new UserNativeRepositories(this, vault, api);
                collection = FamilyApi.APPROVED;
                showProfiles(false);
            }, error -> error instanceof HttpJson.Rejected response && response.status == 403 ?
                    "Aile erişim anahtarı kabul edilmedi." :
                    "Aile servisine şu anda bağlanılamıyor. Biraz sonra tekrar deneyin.");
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
            int controls = controlGeneration;
            io.execute(() -> {
                try { repos.sync(session, false); } catch (Exception unavailable) { }
                if (session == null) return;
                for (var row : repos.snapshot().entrySet()) if (row.getValue()) {
                    try { repos.syncProviderChoices(row.getKey(), session); } catch (Exception unavailable) { }
                }
                try {
                    var prefs = session.playbackPreferences();
                    runOnUiThread(() -> {
                        if (api != family || controls != controlGeneration || !catalogOpen || isFinishing() || isDestroyed()) return;
                        boolean previousAudio = originalAudio;
                        if (!prefs.audio().isEmpty()) originalAudio = "audio-original".equals(prefs.audio());
                        if (!prefs.selection().isEmpty()) autoSource = "source-auto".equals(prefs.selection());
                        if (prefs.autoSync() != null) autoSync = prefs.autoSync();
                        if (prefs.delay() != null) subtitleDelayMs = prefs.delay();
                        if (profileId.isEmpty()) getPreferences(MODE_PRIVATE).edit().putBoolean("originalAudio", originalAudio)
                                .putBoolean("autoSource", autoSource).apply();
                        if (originalAudio != previousAudio) showCatalog();
                    });
                } catch (Exception ignored) { }
            });
        });
    }

    private String profileMemory() { return "profile:" + api.localProfileKey(); }

    private void showProfiles(boolean restore) {
        if (household == null) { showFamilyHome(); return; }
        releasePlayer();
        sync = household;
        choosingProfile = true;
        editingProfile = false;
        catalogOpen = false;
        page("Kim izliyor?", true);
        button("Mevcut aile arşivi", () -> enterProfile("", "", false));
        if (profilesAvailable) button("Profil oluştur", () -> editProfile(null, ""));
        FamilySync root = household;
        load("Aile profilleri yükleniyor…", root::profiles, rows -> {
            if (!profilesAvailable) button("Profil oluştur", () -> editProfile(null, ""));
            profilesAvailable = true;
            var remember = new Switch(this);
            remember.setText("PIN’siz son profili hatırla");
            remember.setChecked(getPreferences(MODE_PRIVATE).getBoolean(profileMemory() + ":remember", false));
            remember.setOnCheckedChangeListener((view, checked) ->
                    getPreferences(MODE_PRIVATE).edit().putBoolean(profileMemory() + ":remember", checked).apply());
            content.addView(remember);
            String previous = remember.isChecked() && restore ? getPreferences(MODE_PRIVATE).getString(profileMemory(), "") : "";
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                boolean locked = row.optBoolean("locked");
                String name = row.optString("name");
                button(avatarLabel(row.optString("avatar")) + " " + name + (locked ? "  ·  🔒" : ""), () ->
                        unlockProfile(row, ticket -> enterProfile(row.optString("id"), ticket, locked)));
                button(name + " · Düzenle", () -> unlockProfile(row, ticket -> editProfile(row, ticket)));
                if (!locked && row.optString("id").equals(previous)) {
                    unlockProfile(row, ticket -> enterProfile(previous, ticket, false));
                    return;
                }
            }
        }, error -> {
            if (error instanceof HttpJson.Rejected rejected && rejected.status == 404) {
                profilesAvailable = false;
                enterProfile("", "", false);
                return "";
            }
            return profileProblem(error);
        });
    }

    private static final String[] AVATARS = {"blue", "green", "gold", "pink", "violet", "gray"};
    private static final String[] AVATAR_LABELS = {"🔵 Mavi", "🟢 Yeşil", "🟡 Sarı", "🌸 Pembe", "🟣 Mor", "⚪ Gri"};
    private static String avatarLabel(String id) {
        int index = java.util.Arrays.asList(AVATARS).indexOf(id);
        return AVATAR_LABELS[index < 0 ? 0 : index];
    }

    private EditText pinInput() {
        EditText pin = new EditText(this);
        pin.setHint("4 haneli PIN");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4)});
        pin.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        pin.setSaveEnabled(false);
        return pin;
    }

    private void unlockProfile(JSONObject row, Success<String> next) {
        if (!row.optBoolean("locked")) { requestProfileTicket(row, null, next); return; }
        EditText input = pinInput();
        var dialog = new AlertDialog.Builder(this).setTitle("Profil PIN’i").setView(input)
                .setNegativeButton("Vazgeç", null).setPositiveButton("Aç", (window, index) -> {
                    String pin = input.getText().toString();
                    input.setText("");
                    if (pin.length() == 4) requestProfileTicket(row, pin, next);
                    else status.setText("Dört haneli PIN girin.");
                }).create();
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void requestProfileTicket(JSONObject row, String pin, Success<String> next) {
        FamilySync root = household;
        load("Profil açılıyor…", () -> root.openProfile(row.getString("id"), pin), next, MainActivity::profileProblem);
    }

    private void enterProfile(String id, String ticket, boolean locked) {
        choosingProfile = false;
        profileId = id;
        sync = id.isEmpty() ? household : household.forProfile(id, ticket);
        if (household != null) getPreferences(MODE_PRIVATE).edit().putString(profileMemory(), locked ? "" : id).apply();
        originalAudio = id.isEmpty() && getPreferences(MODE_PRIVATE).getBoolean("originalAudio", false);
        autoSync = id.isEmpty() ? getPreferences(MODE_PRIVATE).getBoolean("autoSync", true) : true;
        autoSource = id.isEmpty() ? getPreferences(MODE_PRIVATE).getBoolean("autoSource", true) : true;
        subtitleDelayMs = id.isEmpty() ? getPreferences(MODE_PRIVATE).getInt("subtitleDelayMs", 0) : 0;
        showFamilyHome();
    }

    private void editProfile(JSONObject existing, String ticket) {
        editingProfile = true;
        page(existing == null ? "Profil oluştur" : "Profili düzenle", true);
        button("Profillere dön", () -> showProfiles(false));
        EditText name = input("Profil adı", InputType.TYPE_CLASS_TEXT, existing == null ? "" : existing.optString("name"));
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});
        android.widget.Spinner avatar = new android.widget.Spinner(this);
        avatar.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, AVATAR_LABELS));
        avatar.setSelection(existing == null ? 0 : Math.max(0, java.util.Arrays.asList(AVATARS).indexOf(existing.optString("avatar"))));
        content.addView(avatar);
        EditText pin = pinInput();
        content.addView(pin);
        var removePin = new android.widget.CheckBox(this);
        removePin.setText("PIN’i kaldır");
        if (existing != null && existing.optBoolean("locked")) content.addView(removePin);
        button("Kaydet", () -> {
            String profileName = name.getText().toString().trim();
            String typedPin = pin.getText().toString();
            boolean reset = removePin.isChecked();
            if (profileName.isEmpty() || (!typedPin.isEmpty() && typedPin.length() != 4)) {
                status.setText("Profil adı girin. PIN kullanacaksanız dört hane girin.");
                return;
            }
            String avatarId = AVATARS[avatar.getSelectedItemPosition()];
            FamilySync root = household;
            pin.setText("");
            load("Profil kaydediliyor…", () -> {
                root.manageProfile(existing == null ? "create" : "update", existing == null ? null : existing.getString("id"),
                        ticket, profileName, avatarId, reset || typedPin.isEmpty() ? null : typedPin, reset || !typedPin.isEmpty());
                return true;
            }, done -> showProfiles(false), MainActivity::profileProblem);
        });
        if (existing != null) button("Profili sil", () -> new AlertDialog.Builder(this).setTitle("Profil silinsin mi?")
                .setMessage("Bu profilin izleme verileri silinecek.")
                .setNegativeButton("Vazgeç", null).setPositiveButton("Sil", (dialog, which) ->
                        load("Profil siliniyor…", () -> {
                            household.manageProfile("remove", existing.getString("id"), ticket, null, null, null, false);
                            return true;
                        }, done -> showProfiles(false), MainActivity::profileProblem)).show());
    }

    private static String profileProblem(Exception error) {
        if (error instanceof HttpJson.Rejected rejected) {
            if (rejected.status == 429) return "PIN deneme sınırı doldu. Daha sonra tekrar deneyin.";
            if (rejected.status == 403) return "PIN geçersiz veya profil kilitli.";
        }
        return "Profil işlemi tamamlanamadı.";
    }

    private void showCatalog() {
        releasePlayer();
        catalogOpen = true;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (hub != Hub.DISCOVER) hub = Hub.HOME;
        page(hub == Hub.DISCOVER ? "Keşfet" : "NuvioTRlns", true);
        navigation(hub);
        List<String> enabled = FamilyApi.availableCatalogs(familyManifest, type);
        if (!enabled.isEmpty() && !enabled.contains(collection)) collection = enabled.get(0);
        if (hub == Hub.HOME) { homeCatalog(enabled); return; }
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
            catalogRail(content, selectedCollection.equals(FamilyApi.APPROVED) ? "Oynatılabilir katalog" : "TMDB kataloğu",
                    selectedType, rows, new java.util.HashSet<>());
            if (rows.length() == 0) status.setText(selectedCollection.equals(FamilyApi.APPROVED)
                    ? "Bu sayfada izinli yayın kaydı bulunamadı." : "Bu sayfada içerik bulunamadı.");
            int step = selectedCollection.equals(FamilyApi.DISCOVERY) ? 20 : 24;
            if (offset > 0) button("Önceki sayfa", () -> { offset = Math.max(0, offset - step); showCatalog(); });
            if (rows.length() > 0 && offset + step <= 9980) button("Sonraki sayfa", () -> { offset += step; showCatalog(); });
        });
    }

    private void navigation(Hub selected) {
        LinearLayout nav = new LinearLayout(this);
        nav.setBackgroundColor(PANEL);
        nav.setPadding(0, dp(4), 0, dp(4));
        String[] names = {"Ana sayfa", "Keşfet", "Arama", "Kütüphanem", "Ayarlar"};
        for (Hub tab : Hub.values()) {
            TextView target = catalogText(names[tab.ordinal()], 11, tab == selected ? MINT : INK);
            target.setGravity(android.view.Gravity.CENTER);
            target.setMinHeight(dp(48));
            target.setFocusable(true);
            target.setSelected(tab == selected);
            target.setOnClickListener(view -> navigate(tab));
            nav.addView(target, new LinearLayout.LayoutParams(0, -2, 1));
        }
        pageRoot.addView(nav, new LinearLayout.LayoutParams(-1, -2));
    }

    private void navigate(Hub tab) {
        hub = tab;
        releasePlayer();
        query = "";
        offset = 0;
        switch (tab) {
            case HOME -> showCatalog();
            case DISCOVER -> { collection = FamilyApi.DISCOVERY; category = "Popüler"; showCatalog(); }
            case SEARCH -> showSearch();
            case LIBRARY -> showWatching();
            case SETTINGS -> showSettings();
        }
    }

    private void showSettings() {
        catalogOpen = false;
        page("Ayarlar", true);
        navigation(Hub.SETTINGS);
        Switch audio = new Switch(this);
        audio.setText("Orijinal sesi tercih et");
        audio.setChecked(originalAudio);
        audio.setOnCheckedChangeListener((view, checked) -> {
            originalAudio = checked;
            if (profileId.isEmpty()) getPreferences(MODE_PRIVATE).edit().putBoolean("originalAudio", checked).apply();
            syncPlaybackPreference(checked ? "audio-original" : "audio-tr", null);
        });
        content.addView(audio);
        button("Nuvio depoları", this::showRepositories);
        if (profilesAvailable) button("Profil değiştir", () -> showProfiles(false));
        button("Oynatma ayarları", () -> playbackSettings(() -> {}));
        if (updater().configured()) button("Güncellemeleri kontrol et", () -> checkRelease(true));
        button("Aile hesabından çık", this::offerSignOut);
        credits();
    }

    private record Rail(String name, String type, JSONArray rows) {}

    private void homeCatalog(List<String> enabled) {
        if (sync != null) button("İzlemeye devam et", () -> navigate(Hub.LIBRARY));
        var skeleton = new View(this);
        skeleton.setBackgroundColor(PANEL);
        skeleton.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        content.addView(skeleton, new LinearLayout.LayoutParams(-1, dp(220)));
        FamilyApi family = api;
        load("Ana sayfa yükleniyor…", () -> {
            var rails = new java.util.ArrayList<Rail>();
            if (enabled.contains(FamilyApi.DISCOVERY)) {
                addRail(rails, family, "Bu hafta trend · TMDB", "movie", FamilyApi.DISCOVERY, "Bu hafta trend");
                addRail(rails, family, "Popüler diziler · TMDB", "series", FamilyApi.DISCOVERY, "Popüler");
                addRail(rails, family, "Yeni çıkan filmler · TMDB", "movie", FamilyApi.DISCOVERY, "Yeni çıkanlar");
            }
            if (enabled.contains(FamilyApi.APPROVED))
                addRail(rails, family, "Oynatılabilir katalog", "movie", FamilyApi.APPROVED, "Popüler");
            return rails;
        }, rails -> {
            content.removeView(skeleton);
            if (rails.isEmpty()) { status.setText("Kataloglar şu anda yüklenemedi."); return; }
            Rail first = rails.get(0);
            JSONObject lead = first.rows().optJSONObject(0);
            if (lead != null && lead.has("background")) {
                hero(lead, () -> showDetail(first.type(), lead));
                if (!first.name().equals("Oynatılabilir katalog")) text("TMDB keşif kataloğu", 13);
            }
            var seen = new java.util.HashSet<String>();
            for (Rail rail : rails) catalogRail(content, rail.name(), rail.type(), rail.rows(), seen);
        });
    }

    private static void addRail(List<Rail> rails, FamilyApi family, String name, String type, String catalog, String category) {
        try {
            JSONArray rows = family.catalog(type, catalog, "", 0, category);
            if (rows.length() > 0) rails.add(new Rail(name, type, rows));
        } catch (Exception unavailable) { }
    }

    private void showSearch() {
        catalogOpen = true;
        page("Arama", true);
        navigation(Hub.SEARCH);
        String searchType = type;
        var family = api;
        var enabled = FamilyApi.availableCatalogs(familyManifest, searchType);
        switcher("Film", "Dizi", "movie".equals(searchType), value -> {
            type = value ? "movie" : "series";
            showSearch();
        });
        EditText input = input("Türkçe veya orijinal içerik adı", InputType.TYPE_CLASS_TEXT, query);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        content.addView(results);
        int current = screen;
        Runnable change = () -> {
            if (pendingSearch != null) playbackClock.removeCallbacks(pendingSearch);
            String term = input.getText().toString().trim();
            query = term;
            results.removeAllViews();
            if (term.length() < 2 || enabled.isEmpty()) {
                status.setText("");
                for (String previous : searchHistory()) {
                    Button recent = new Button(this);
                    recent.setAllCaps(false);
                    recent.setText(previous);
                    recent.setOnClickListener(view -> input.setText(previous));
                    results.addView(recent);
                }
                return;
            }
            if (term.length() > 100) { status.setText("Arama en çok 100 karakter olmalı."); return; }
            status.setText("Aranıyor…");
            pendingSearch = () -> io.execute(() -> {
                var matches = new java.util.ArrayList<Rail>();
                boolean replied = false;
                for (String catalog : enabled) {
                    try {
                        JSONArray rows = family.catalog(searchType, catalog, term, 0, "Popüler");
                        replied = true;
                        if (rows.length() > 0) matches.add(new Rail(FamilyApi.APPROVED.equals(catalog) ?
                                "Oynatılabilir katalog" : "TMDB sonuçları", searchType, rows));
                    } catch (Exception unavailable) { }
                }
                boolean available = replied;
                runOnUiThread(() -> {
                    if (screen != current || !term.equals(query)) return;
                    status.setText(!available ? "Arama servisine ulaşılamadı." : matches.isEmpty() ? "Sonuç bulunamadı." : "");
                    var seen = new java.util.HashSet<String>();
                    for (Rail rail : matches) catalogRail(results, rail.name(), rail.type(), rail.rows(), seen);
                });
            });
            playbackClock.postDelayed(pendingSearch, 400);
        };
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            rememberSearch(input.getText().toString().trim());
            change.run();
            return true;
        });
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { change.run(); }
            @Override public void afterTextChanged(android.text.Editable text) { }
        });
        change.run();
    }

    private List<String> searchHistory() {
        var terms = new java.util.ArrayList<String>();
        try {
            JSONArray saved = new JSONArray(vault.read("search-history:" + api.localProfileKey() + profileHistorySuffix()));
            for (int i = 0; i < Math.min(saved.length(), 8); i++) terms.add(saved.getString(i));
        } catch (Exception ignored) { }
        return terms;
    }

    private void rememberSearch(String term) {
        if (term.length() < 2 || term.length() > 100) return;
        var terms = searchHistory();
        terms.remove(term);
        terms.add(0, term);
        try { vault.write("search-history:" + api.localProfileKey() + profileHistorySuffix(),
                new JSONArray(terms.subList(0, Math.min(terms.size(), 8))).toString()); }
        catch (Exception ignored) { }
    }

    private String profileHistorySuffix() { return profileId.isEmpty() ? "" : ":" + profileId; }

    private TextView catalogText(String label, int size, int color) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextColor(color);
        view.setTextSize(size);
        return view;
    }

    private void hero(JSONObject item, Runnable open) {
        String address = item.optString("background");
        if (!CatalogArtwork.allowed(address)) return;
        FrameLayout feature = new FrameLayout(this);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(PANEL);
        feature.addView(image, new FrameLayout.LayoutParams(-1, -1));
        artwork.bind(image, address);
        TextView title = catalogText(item.optString("name"), 26, INK);
        title.setPadding(dp(14), dp(18), dp(14), dp(13));
        title.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, NIGHT}));
        feature.addView(title, new FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM));
        if (open != null) {
            feature.setOnClickListener(view -> open.run());
            feature.setFocusable(true);
        }
        feature.setContentDescription(item.optString("name"));
        content.addView(feature, new LinearLayout.LayoutParams(-1, dp(220)));
    }

    private void catalogRail(LinearLayout parent, String title, String kind, JSONArray rows, java.util.Set<String> seen) {
        HorizontalScrollView viewport = new HorizontalScrollView(this);
        viewport.setHorizontalScrollBarEnabled(false);
        LinearLayout rail = new LinearLayout(this);
        viewport.addView(rail);
        var images = new java.util.ArrayList<ImageView>();
        var urls = new java.util.ArrayList<String>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject item = rows.optJSONObject(i);
            if (item == null || !EndpointPolicy.isMediaId(item.optString("id"), false) ||
                    !seen.add(kind + "/" + item.optString("id"))) continue;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundColor(PANEL);
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(image, new LinearLayout.LayoutParams(-1, dp(167)));
            var label = catalogText(item.optString("name", "İçerik"), 14, INK);
            label.setPadding(dp(8), dp(7), dp(8), dp(8));
            label.setMaxLines(2);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(label);
            card.setContentDescription(item.optString("name"));
            card.setFocusable(true);
            card.setOnClickListener(view -> {
                if (hub == Hub.SEARCH) rememberSearch(query);
                showDetail(kind, item);
            });
            var columns = new LinearLayout.LayoutParams(dp(113), dp(220));
            columns.setMarginEnd(dp(9));
            rail.addView(card, columns);
            images.add(image);
            urls.add(item.optString("poster"));
        }
        if (images.isEmpty()) return;
        var heading = catalogText(title, 20, INK);
        heading.setPadding(0, dp(16), 0, dp(8));
        parent.addView(heading);
        parent.addView(viewport, new LinearLayout.LayoutParams(-1, -2));
        Runnable visible = () -> {
            int left = viewport.getScrollX(), right = left + viewport.getWidth() + dp(115);
            for (int i = 0; i < images.size(); i++) {
                View card = rail.getChildAt(i);
                if (card.getRight() >= left && card.getLeft() <= right) artwork.bind(images.get(i), urls.get(i));
            }
        };
        viewport.setOnScrollChangeListener((v, x, y, oldX, oldY) -> visible.run());
        viewport.post(visible);
    }

    private void offerSignOut() {
        new AlertDialog.Builder(this).setTitle("Aile bağlantısını bu cihazdan kaldır")
                .setPositiveButton("Kaldır", (dialog, which) -> {
                    if (sync != null) sync.close();
                    vault.clear();
                    api = null;
                    sync = null;
                    household = null;
                    profileId = "";
                    choosingProfile = false;
                    editingProfile = false;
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
                        var changed = repos.snapshot();
                        int installed = 0;
                        List<String> issues = new java.util.ArrayList<>();
                        for (var entry : additions.entrySet()) {
                            try {
                                String url = entry.getKey();
                                if (!changed.containsKey(url) && changed.size() == 16)
                                    throw new IllegalArgumentException("En çok 16 depo eklenebilir.");
                                repos.check(url);
                                changed.put(url, entry.getValue());
                                installed++;
                            } catch (Exception bad) {
                                issues.add(java.net.URI.create(entry.getKey()).getHost() + " · " + UserNativeRepositories.problem(bad));
                            }
                        }
                        if (installed == 0 && issues.isEmpty()) return "Eklenecek depo bulunamadı.";
                        if (installed == 0) return String.join("\n", issues);
                        repos.save(changed);
                        return installed + " depo denetlendi. " + synchronizeRepositories(repos, session) +
                                (issues.isEmpty() ? "" : "\n" + String.join("\n", issues));
                    }, message -> { showRepositories(); status.setText(message); }, UserNativeRepositories::problem);
                }).show());
        if (session != null) button("Aile hesabındaki listeyi al", () -> new AlertDialog.Builder(this)
                .setTitle("Aile listesini al")
                .setMessage("Bu cihazdaki eşitlenmemiş native depo değişiklikleri aile listesindeki değerlerle değiştirilecek. Stremio eklentileri bu cihazda kalır.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Listeyi al", (dialog, which) ->
                        load("Aile listesi yükleniyor…", () -> repos.sync(session, true),
                                message -> { showRepositories(); status.setText(message); })).show());
        for (var repo : repos.snapshot().entrySet()) button(repo.getKey(), () -> new AlertDialog.Builder(this)
                .setTitle(repo.getKey())
                .setItems(new String[]{"Sağlayıcılar", repo.getValue() ? "Devre dışı bırak" : "Etkinleştir", "Yenile", "Kaldır"}, (dialog, action) -> {
                    if (action == 0) { showRepoProviders(repo.getKey()); return; }
                    load("Depo işleniyor…", () -> {
                            var updated = repos.snapshot();
                            if (action == 2) {
                                String format = repos.check(repo.getKey());
                                repos.save(updated);
                                return format + " manifesti güncellendi. " + synchronizeRepositories(repos, session);
                            }
                            if (action == 3) updated.remove(repo.getKey());
                            else updated.put(repo.getKey(), !repo.getValue());
                            repos.save(updated);
                            return synchronizeRepositories(repos, session);
                        }, message -> { showRepositories(); status.setText(message); }, UserNativeRepositories::problem);
                })
                .setNegativeButton("Kapat", null).show());
    }

    private void showRepoProviders(String url) {
        UserNativeRepositories repos = nativeRepos;
        FamilySync session = sync;
        load("Sağlayıcılar yükleniyor…", () -> {
            try { repos.syncProviderChoices(url, session); } catch (Exception ignored) { }
            return repos.settings(url);
        }, settings -> {
            page(settings.name(), true);
            button("Depolara dön", this::showRepositories);
            if (settings.providers().isEmpty()) {
                status.setText("Stremio eklentisi tek sağlayıcı olarak yönetiliyor.");
                return;
            }
            button("Tümünü aç", () -> setRepoProviders(url, null, true));
            button("Tümünü kapat", () -> setRepoProviders(url, null, false));
            for (var row : settings.providers()) {
                var toggle = new android.widget.Switch(this);
                toggle.setText(row.label() + (row.added() ? " · Yeni" : ""));
                toggle.setChecked(row.enabled());
                toggle.setOnCheckedChangeListener((view, checked) -> {
                    view.setEnabled(false);
                    setRepoProviders(url, row.id(), checked);
                });
                content.addView(toggle);
                if (row.health() != null) {
                    var health = row.health();
                    var last = health.last();
                    text(last.state().label + (last.http() > 0 ? " · HTTP " + last.http() : "") +
                            " · " + health.elapsedMs() + " ms · " + health.successful() + "/" + health.searched() + " kaynaklı", 13);
                }
            }
        }, UserNativeRepositories::problem);
    }

    private void setRepoProviders(String url, String id, boolean enabled) {
        UserNativeRepositories repos = nativeRepos;
        load("Sağlayıcı tercihleri kaydediliyor…", () -> {
            repos.setProviders(url, id, enabled);
            return true; // The provider screen refresh uploads these persisted changes.
        }, saved -> showRepoProviders(url), UserNativeRepositories::problem);
    }

    private static String synchronizeRepositories(UserNativeRepositories repos, FamilySync session) {
        try { return repos.sync(session, false); }
        catch (Exception unavailable) { return "Cihaza kaydedildi. Aile eşitlemesi şu anda kullanılamıyor."; }
    }

    private void showWatching() {
        FamilySync familySync = sync;
        FamilyApi family = api;
        catalogOpen = false;
        page("Kütüphanem", true);
        navigation(Hub.LIBRARY);
        text("İzlemeye devam et", 19);
        if (familySync == null) { status.setText("İzleme eşitlemesi bu cihazda kullanılamıyor."); return; }
        button("Favoriler", () -> showSavedCollection(true));
        button("İzleme listem", () -> showSavedCollection(false));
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

    private void showSavedCollection(boolean favorites) {
        FamilySync current = sync;
        FamilyApi family = api;
        if (current == null) return;
        page(favorites ? "Favoriler" : "İzleme listem", true);
        navigation(Hub.LIBRARY);
        button("Kütüphaneme dön", this::showWatching);
        load("Liste yükleniyor…", () -> current.collection(favorites), keys -> {
            if (keys.isEmpty()) { status.setText("Liste boş."); return; }
            for (String key : keys) {
                String[] parts = key.split("/", 2);
                if (parts.length != 2 || !EndpointPolicy.isMediaId(parts[1], false)) continue;
                button(parts[1], () -> load("İçerik bilgisi yükleniyor…", () -> family.detail(parts[0], parts[1]), metadata -> {
                    if (metadata == null) { status.setText("İçerik ayrıntısı bulunamadı."); return; }
                    showDetail(parts[0], metadata);
                }));
            }
        });
    }

    private void toggleSaved(String media, boolean favorites) {
        FamilySync current = sync;
        if (current == null) return;
        load("Liste güncelleniyor…", () -> current.toggleCollection(favorites, media), added ->
                status.setText(added ? "Listeye eklendi." : "Listeden kaldırıldı."));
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
        boolean anime = hub == Hub.DISCOVER && "Anime".equals(category);
        String id = item.optString("id");
        String title = item.optString("name", "İçerik");
        page(title, true);
        button("Kataloğa dön", this::showCatalog);
        if (sync != null) {
            button("Favoriyi değiştir", () -> toggleSaved(contentType + "/" + id, true));
            button("İzleme listesini değiştir", () -> toggleSaved(contentType + "/" + id, false));
        }
        hero(item, null);
        String year = item.optString("releaseInfo");
        if (!year.isEmpty()) text(year, 15);
        String overview = item.optString("description");
        if (!overview.trim().isEmpty()) text(overview, 17);
        if (contentType.equals("movie")) {
            button("Oynat", () -> sources(contentType, id, title, anime));
        } else {
            FamilyApi family = api;
            load("Bölümler aranıyor…", () -> family.detail(contentType, id), info -> {
                JSONArray episodes = info == null ? null : info.optJSONArray("videos");
                if (episodes == null || episodes.length() == 0) {
                    status.setText("Bu içerik için bölüm bilgisi bulunamadı.");
                    return;
                }
                var seasons = new java.util.TreeMap<Integer, List<JSONObject>>();
                for (int i = 0; i < episodes.length(); i++) {
                    JSONObject row = episodes.optJSONObject(i);
                    if (row == null || !EndpointPolicy.isMediaId(row.optString("id"), true)) continue;
                    seasons.computeIfAbsent(row.optInt("season"), ignored -> new java.util.ArrayList<>()).add(row);
                }
                if (seasons.isEmpty()) return;
                var episodeList = new LinearLayout(this);
                episodeList.setOrientation(LinearLayout.VERTICAL);
                var select = button("Sezon " + seasons.firstKey(), () -> { });
                select.setOnClickListener(view -> {
                    var values = new java.util.ArrayList<>(seasons.keySet());
                    String[] labels = values.stream().map(season -> "Sezon " + season).toArray(String[]::new);
                    new AlertDialog.Builder(this).setTitle("Sezon seç").setItems(labels, (dialog, index) -> {
                        select.setText(labels[index]);
                        renderEpisodes(episodeList, seasons.get(values.get(index)), contentType, title, anime);
                    }).setNegativeButton("Kapat", null).show();
                });
                content.addView(episodeList);
                renderEpisodes(episodeList, seasons.firstEntry().getValue(), contentType, title, anime);
            });
        }
    }

    private void renderEpisodes(LinearLayout container, List<JSONObject> episodes, String kind, String title, boolean anime) {
        container.removeAllViews();
        for (JSONObject row : episodes) {
            String label = "Bölüm " + row.optInt("episode") + " · " + row.optString("title");
            var card = new LinearLayout(this);
            card.setPadding(0, dp(6), 0, dp(6));
            var image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundColor(PANEL);
            card.addView(image, new LinearLayout.LayoutParams(dp(100), dp(58)));
            artwork.bind(image, row.optString("thumbnail"));
            var caption = catalogText(label, 15, INK);
            caption.setPadding(dp(10), dp(6), 0, 0);
            card.addView(caption, new LinearLayout.LayoutParams(0, -2, 1));
            card.setFocusable(true);
            card.setOnClickListener(view -> sources(kind, row.optString("id"), title + " · " + label, anime));
            container.addView(card);
        }
    }

    private void sources(String contentType, String id, String title) {
        sources(contentType, id, title, false);
    }

    private void sources(String contentType, String id, String title, boolean anime) {
        if (activeSearch != null) return;
        FamilyApi family = api;
        FamilySync familySync = sync;
        UserNativeRepositories repos = nativeRepos;
        boolean preference = originalAudio;
        int current = screen;
        var control = new ProviderSearchControl(autoSource, (done, total) -> runOnUiThread(() -> {
            if (screen == current && activeSearch != null)
                status.setText(done + " tamamlandı · " + (total - done) + " bekliyor");
        }));
        activeSearch = control;
        status.setText("Depolar ve içerik kimlikleri denetleniyor…");
        Button stop = button("Aramayı iptal et", () -> {});
        stop.setOnClickListener(view -> {
            cancelSourceSearch();
            view.setVisibility(View.GONE);
            status.setText("Kaynak araması iptal edildi.");
        });
        sourceSearch.execute(() -> {
            var approvedFuture = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    var results = family.streams(contentType, id, preference, title);
                    control.familyReady(!results.isEmpty());
                    return results;
                } catch (Exception unavailable) { return null; }
            });
            Playable playable;
            try {
                var ids = repos.hasEnabled() ? family.mediaIds(contentType, id) : List.of(id);
                var external = repos.streams(contentType, ids, title, anime, control);
                List<FamilyApi.Stream> approved;
                try { approved = approvedFuture.get(8, java.util.concurrent.TimeUnit.SECONDS); }
                catch (Exception unavailable) { approved = null; }
                var streams = PlaybackOrder.rank(approved == null ? List.of() : approved, external.streams(), preference, this::evidence);
                var resume = familySync == null || streams.isEmpty() ? new FamilySync.Resume(0, -1) :
                        familySync.resume(contentType + "/" + id);
                playable = new Playable(streams, resume, external.diagnostics(), approved == null);
            } catch (Exception unavailable) {
                playable = new Playable(List.of(), new FamilySync.Resume(0, -1), List.of(
                        new UserNativeRepositories.Diagnostic(0, 0, UserNativeRepositories.State.RUNTIME, 0, 0)), false);
            }
            Playable outcome = playable;
            runOnUiThread(() -> {
                if (screen != current || activeSearch != control || isFinishing() || isDestroyed()) return;
                cancelSourceSearch();
                stop.setVisibility(View.GONE);
                if (!outcome.streams().isEmpty()) { openPlayer(contentType, id, title, outcome); return; }
                boolean issue = outcome.familyUnavailable() || outcome.diagnostics().stream().anyMatch(row ->
                        row.state() != UserNativeRepositories.State.EMPTY);
                status.setText(issue ? "Bazı kaynaklar sorgulanamadı. Ayrıntıları tanılamalarda görebilirsiniz." :
                        "Tamamlanan sorgularda video kaynağı bulunamadı.");
                if (!outcome.diagnostics().isEmpty() || outcome.familyUnavailable())
                    button("Sağlayıcı tanılamaları", () -> showProviderDiagnostics(outcome));
            });
        });
    }

    private void cancelSourceSearch() {
        if (activeSearch != null) {
            activeSearch.cancel();
            activeSearch = null;
        }
    }

    private void showProviderDiagnostics(Playable playable) {
        var lines = new java.util.ArrayList<String>();
        if (playable.familyUnavailable()) lines.add("Aile kaynaklarına bağlanılamadı.");
        for (var diagnostic : playable.diagnostics()) lines.add(diagnostic.display());
        new AlertDialog.Builder(this).setTitle("Sağlayıcı tanılamaları")
                .setMessage(String.join("\n", lines))
                .setPositiveButton("Kapat", null).show();
    }

    private void openPlayer(String contentType, String id, String title, Playable playable) {
        List<FamilyApi.Stream> streams = playable.streams();
        FamilySync.Resume resume = playable.resume();
        releasePlayer();
        playingKey = contentType + "/" + id;
        playingRevision = resume.revision();
        page(title, false);
        button("Kataloğa dön", this::showCatalog);
        if (!playable.diagnostics().isEmpty() || playable.familyUnavailable())
            button("Sağlayıcı tanılamaları", () -> showProviderDiagnostics(playable));
        PlaybackOrder order = new PlaybackOrder(streams.size(), resume.position());
        long[] requestedAt = {0};
        boolean[] measured = {false};
        int playerScreen = screen;
        java.util.function.IntConsumer start = which -> {
            cancelStallTimer();
            measured[0] = false;
            requestedAt[0] = android.os.SystemClock.elapsedRealtime();
            startStream(contentType, id, streams.get(which), order.position());
        };
        Runnable manual = () -> {
            if (loadingScreen == screen || player == null || playerScreen != screen) return;
            String[] labels = streams.stream().map(this::sourceLabel).toArray(String[]::new);
            new AlertDialog.Builder(this).setTitle("Video kaynağı")
                    .setSingleChoiceItems(labels, order.current(), (dialog, which) -> {
                        dialog.dismiss();
                        if (player == null || playerScreen != screen) return;
                        if (player.getPlaybackState() == Player.STATE_READY) order.observe(player.getCurrentPosition());
                        start.accept(order.select(which));
                    }).setNegativeButton("Kapat", null).show();
        };
        button("Kaynak seç", manual);
        button("Oynatma ayarları", () -> playbackSettings(() -> {
            if (order.current() >= 0 && player != null) {
                order.observe(player.getCurrentPosition());
                start.accept(order.current());
            }
        }));
        PlayerView video = new PlayerView(this);
        video.setUseController(true);
        content.addView(video, new LinearLayout.LayoutParams(-1, 0, 1));
        player = new ExoPlayer.Builder(this).setMediaSourceFactory(new DefaultMediaSourceFactory(
                new DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(false))
                .setSubtitleParserFactory(new SubtitleTiming(() -> subtitleDelayMs))).build();
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguage(originalAudio ? null : "tr").setPreferredTextLanguage("tr").build());
        video.setPlayer(player);
        Runnable failed = () -> {
            if (loadingScreen == screen || playerScreen != screen || player == null || order.current() < 0) return;
            cancelStallTimer();
            if (player.getCurrentPosition() > 0) order.observe(player.getCurrentPosition());
            var network = getSystemService(android.net.ConnectivityManager.class);
            if (network != null && network.getActiveNetwork() == null) {
                status.setText("İnternet bağlantısı kesildi. Bağlantı gelince Kaynak seç ile yeniden deneyin.");
                return;
            }
            var row = streams.get(order.current());
            var old = evidence(row.uri());
            remember(row.uri(), new PlaybackOrder.Evidence(Math.min(5, old.failures() + 1), old.startupMs(),
                    old.height(), old.turkish(), old.audioKnown()));
            int next = autoSource ? order.next() : -1;
            if (next >= 0) start.accept(next);
            else { status.setText("Otomatik oynatma tamamlanamadı. Bir kaynak seçebilirsiniz."); manual.run(); }
        };
        player.addListener(new Player.Listener() {
            @Override public void onPlayerError(PlaybackException error) { failed.run(); }

            @Override public void onPlaybackStateChanged(int state) {
                cancelStallTimer();
                if (player == null || playerScreen != screen || order.current() < 0) return;
                if (state == Player.STATE_BUFFERING && player.getPlayWhenReady()) {
                    stallTimer = () -> {
                        if (player != null && player.getPlaybackState() == Player.STATE_BUFFERING && player.getPlayWhenReady()) failed.run();
                    };
                    playbackClock.postDelayed(stallTimer, 20_000);
                }
                if (state != Player.STATE_READY) return;
                order.observe(player.getCurrentPosition());
                if (measured[0]) return;
                measured[0] = true;
                var row = streams.get(order.current());
                int height = 0;
                boolean tr = false, known = false;
                for (var group : player.getCurrentTracks().getGroups()) for (int i = 0; i < group.length; i++) {
                    if (!group.isTrackSupported(i)) continue;
                    var format = group.getTrackFormat(i);
                    if (group.getType() == C.TRACK_TYPE_VIDEO) height = Math.max(height, format.height);
                    if (group.getType() == C.TRACK_TYPE_AUDIO && format.language != null &&
                            !format.language.equals("und")) {
                        known = true;
                        tr |= format.language.matches("(?i)(tr|tur)([-_].*)?");
                    }
                }
                var old = evidence(row.uri());
                remember(row.uri(), new PlaybackOrder.Evidence(Math.max(0, old.failures() - 1),
                        android.os.SystemClock.elapsedRealtime() - requestedAt[0], height, tr, known));
            }
        });
        if (autoSource) start.accept(order.next());
        else manual.run();
        playbackClock.postDelayed(saveProgress, 120_000);
    }

    private void cancelStallTimer() {
        if (stallTimer != null) playbackClock.removeCallbacks(stallTimer);
        stallTimer = null;
    }

    private void playbackSettings(Runnable reload) {
        String[] labels = {"Görüntü kalitesi", "Ses dili", "Altyazı", "Altyazı zamanlaması",
                autoSync ? "AutoSync kapat" : "AutoSync aç",
                originalAudio ? "Türkçe dublajı tercih et" : "Orijinal sesi tercih et",
                autoSource ? "Otomatik kaynak seçimini kapat" : "Otomatik kaynak seçimini aç"};
        new AlertDialog.Builder(this).setTitle("Oynatma ayarları").setItems(labels, (dialog, choice) -> {
            if (player == null) return;
            if (choice < 3) {
                int type = new int[]{C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT}[choice];
                new androidx.media3.ui.TrackSelectionDialogBuilder(this, labels[choice], player, type)
                        .setShowDisableOption(choice == 2).build().show();
            } else if (choice == 3) {
                subtitleTiming(reload);
            } else if (choice == 4) {
                autoSync = !autoSync;
                if (profileId.isEmpty()) getPreferences(MODE_PRIVATE).edit().putBoolean("autoSync", autoSync).apply();
                else syncSubtitlePreference(autoSync, null);
                reload.run();
            } else if (choice == 5) {
                originalAudio = !originalAudio;
                if (profileId.isEmpty()) getPreferences(MODE_PRIVATE).edit().putBoolean("originalAudio", originalAudio).apply();
                syncPlaybackPreference(originalAudio ? "audio-original" : "audio-tr", null);
                player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                        .setPreferredAudioLanguage(originalAudio ? null : "tr").build());
            } else {
                autoSource = !autoSource;
                if (profileId.isEmpty()) getPreferences(MODE_PRIVATE).edit().putBoolean("autoSource", autoSource).apply();
                syncPlaybackPreference(null, autoSource ? "source-auto" : "source-manual");
            }
        }).setNegativeButton("Kapat", null).show();
    }

    private void syncPlaybackPreference(String audio, String selection) {
        controlGeneration++;
        FamilySync session = sync;
        if (session == null) return;
        io.execute(() -> {
            try { session.updatePlaybackPreferences(audio, selection); }
            catch (Exception unavailable) { }
        });
    }

    private void syncSubtitlePreference(Boolean enabled, Integer delay) {
        controlGeneration++;
        FamilySync session = sync;
        if (session != null) io.execute(() -> {
            try { session.updatePlaybackPreferences(null, null, enabled, delay); }
            catch (Exception unavailable) { }
        });
    }

    private void subtitleTiming(Runnable reload) {
        var delay = new android.widget.SeekBar(this);
        delay.setMax(80);
        delay.setProgress(40 + subtitleDelayMs / 250);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), 0, dp(20), 0);
        TextView value = new TextView(this);
        form.addView(value);
        form.addView(delay);
        java.util.function.IntConsumer display = step -> value.setText(((step - 40) * 250) + " ms");
        display.accept(delay.getProgress());
        delay.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int step, boolean user) { display.accept(step); }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {}
        });
        new AlertDialog.Builder(this).setTitle("Altyazı zamanlaması").setView(form)
                .setPositiveButton("Uygula", (dialog, which) -> {
                    subtitleDelayMs = (delay.getProgress() - 40) * 250;
                    if (profileId.isEmpty()) getPreferences(MODE_PRIVATE).edit().putInt("subtitleDelayMs", subtitleDelayMs).apply();
                    else syncSubtitlePreference(null, subtitleDelayMs);
                    reload.run();
                }).setNegativeButton("Vazgeç", null).show();
    }

    private PlaybackOrder.Evidence evidence(java.net.URI uri) {
        try {
            String value = getSharedPreferences("playbackEvidence", MODE_PRIVATE).getString(evidenceKey(uri), "");
            String[] parts = value.split(",");
            return new PlaybackOrder.Evidence(Integer.parseInt(parts[0]), Long.parseLong(parts[1]), Integer.parseInt(parts[2]),
                    Boolean.parseBoolean(parts[3]), Boolean.parseBoolean(parts[4]));
        } catch (RuntimeException unavailable) { return PlaybackOrder.Evidence.UNKNOWN; }
    }

    private void remember(java.net.URI uri, PlaybackOrder.Evidence data) {
        getSharedPreferences("playbackEvidence", MODE_PRIVATE).edit().putString(evidenceKey(uri),
                data.failures() + "," + data.startupMs() + "," + data.height() + "," + data.turkish() + "," + data.audioKnown()).apply();
    }

    private static String evidenceKey(java.net.URI uri) {
        return java.util.UUID.nameUUIDFromBytes(uri.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    private String sourceLabel(FamilyApi.Stream stream) {
        var known = evidence(stream.uri());
        return stream.provider() + " · " + stream.title() +
                (known.height() > 0 ? " · ölçülen " + known.height() + "p" : "") +
                (known.turkish() ? " · Türkçe ses" : "") +
                (known.failures() > 0 ? " · önceki oynatma hatası" : "");
    }

    private void startStream(String contentType, String id, FamilyApi.Stream stream, long position) {
        FamilyApi family = api;
        boolean syncSubtitles = autoSync;
        load("Video ve Türkçe altyazı hazırlanıyor…", () -> {
            try { return family.subtitleOptions(contentType, id, stream); }
            catch (Exception ignored) { return Collections.<FamilyApi.Subtitle>emptyList(); }
        }, tracks -> {
            if (player == null) return;
            MediaItem.Builder item = new MediaItem.Builder().setUri(Uri.parse(stream.uri().toString()));
            String path = stream.uri().getPath().toLowerCase(Locale.ROOT);
            if (!stream.mime().isEmpty()) item.setMimeType(stream.mime());
            else if (path.endsWith(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8);
            if (path.endsWith(".mpd")) item.setMimeType(MimeTypes.APPLICATION_MPD);
            List<MediaItem.SubtitleConfiguration> configurations = new java.util.ArrayList<>();
            for (FamilyApi.Subtitle track : tracks) {
                if (!syncSubtitles && track.automatic()) continue;
                configurations.add(new MediaItem.SubtitleConfiguration.Builder(Uri.parse(track.uri().toString()))
                        .setLabel(track.label()).setMimeType(MimeTypes.TEXT_VTT).setLanguage("tr")
                        .setSelectionFlags(configurations.isEmpty() ? C.SELECTION_FLAG_DEFAULT : 0).build());
            }
            item.setSubtitleConfigurations(configurations);
            player.setMediaItem(item.build(), Math.max(0, position));
            player.play();
            player.prepare();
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
        cancelStallTimer();
        playbackClock.removeCallbacks(saveProgress);
        checkpointPlayback();
        checkpointPosition = -1;
        playingKey = null;
        if (player != null) { player.release(); player = null; }
    }

    @Override public void onBackPressed() {
        if (choosingProfile) {
            if (editingProfile && api != null) showProfiles(false);
            else super.onBackPressed();
        } else if (!catalogOpen && api != null) showCatalog();
        else if (api != null && hub != Hub.HOME) navigate(Hub.HOME);
        else super.onBackPressed();
    }

    @Override protected void onStop() {
        if (player != null) { player.pause(); checkpointPlayback(); }
        super.onStop();
    }

    @Override protected void onDestroy() {
        cancelSourceSearch();
        if (pendingSearch != null) playbackClock.removeCallbacks(pendingSearch);
        artwork.close();
        sourceSearch.shutdownNow();
        releasePlayer();
        io.shutdownNow();
        updates.shutdownNow();
        super.onDestroy();
    }
}
