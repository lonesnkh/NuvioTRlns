package org.nuviotrlns.phone;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@UnstableApi
public final class NativePlaybackTest {
    @Test public void installsAndPlaysTheNativeModuleResult() throws Exception {
        URI worker = URI.create("https://fixture.family.workers.dev");
        String code = """
                module.exports.getStreams = function(id, kind, season, episode) {
                  if (String(id) !== '8765' || kind !== 'tv' || season !== 3 || episode !== 2) throw new Error('identity');
                  return fetch('https://fixture.family.workers.dev/provider/v1/stream/series/tmdb%3A8765%3A3%3A2.json')
                    .then(function(response){return response.json();}).then(function(data){return data.streams;});
                };
                """;
        StringBuilder sha = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8))) {
            sha.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        }
        String suffix = "/stream/series/tmdb%3A8765%3A3%3A2/audioLanguage=tr";
        NativeFamilyApi api = new NativeFamilyApi(worker, (url, limit) -> switch (url.getRawPath()) {
            case "/native/v1/manifest.json" -> """
                    {"scrapers":[{"id":"nuviotrlns-dynamic","filename":"dynamic.js","enabled":true,"supportedTypes":["tv"]}]}
                    """;
            case "/native/v1/dynamic.js" -> code;
            case "/native/v1/release.json" -> "{\"version\":\"1.0.0\",\"sha256\":\"" + sha + "\"}";
            case "/provider/v1/stream/series/tmdb%3A8765%3A3%3A2/audioLanguage=tr" ->
                    "{\"streams\":[{\"url\":\"https://media.example.org/approved-fixture.mp4\"}]}";
            default -> throw new AssertionError("Unexpected request");
        });
        api.install();
        var source = api.streams("series", "tmdb:8765:3:2", suffix, "Kabul");
        assertEquals(1, source.size());

        var instrumentation = InstrumentationRegistry.getInstrumentation();
        Context app = instrumentation.getTargetContext();
        CompletableFuture<IProviderSandbox> service = new CompletableFuture<>();
        ServiceConnection binding = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder server) {
                service.complete(IProviderSandbox.Stub.asInterface(server));
            }
            @Override public void onServiceDisconnected(ComponentName name) { service.cancel(false); }
        };
        assertTrue(app.bindService(new Intent(app, ProviderSandbox.class), binding, Context.BIND_AUTO_CREATE));
        try {
            var isolated = service.get(8, TimeUnit.SECONDS);
            String rows = isolated.streams(code.replace("String(id) !== '8765'", "id !== '8765'"), 8765, "tv", 3, 2, new IProviderFetch.Stub() {
                @Override public String get(String url) {
                    assertEquals("https://fixture.family.workers.dev/provider/v1/stream/series/tmdb%3A8765%3A3%3A2.json", url);
                    assertNotEquals(app.getApplicationInfo().uid, android.os.Binder.getCallingUid());
                    return "{\"streams\":[{\"url\":\"https://media.example.org/approved-fixture.mp4\"}]}";
                }
            });
            assertEquals(source.get(0).uri().toString(), new org.json.JSONArray(rows).getJSONObject(0).getString("url"));
        } finally {
            app.unbindService(binding);
        }
        byte[] media = new byte[2048];
        int size = 0;
        try (var file = instrumentation.getContext().getAssets().open("provider-fixture.mp4")) {
            for (int read; size < media.length && (read = file.read(media, size, media.length - size)) > 0; ) size += read;
            assertEquals(-1, file.read());
        }
        byte[] clip = java.util.Arrays.copyOf(media, size);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<PlaybackException> failure = new AtomicReference<>();
        AtomicReference<ExoPlayer> player = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            ExoPlayer instance = new ExoPlayer.Builder(instrumentation.getTargetContext())
                    .setMediaSourceFactory(new DefaultMediaSourceFactory(() -> new ByteArrayDataSource(clip))).build();
            player.set(instance);
            instance.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_ENDED) finished.countDown();
                }
                @Override public void onPlayerError(PlaybackException error) {
                    failure.set(error);
                    finished.countDown();
                }
            });
            instance.setMediaItem(MediaItem.fromUri(source.get(0).uri().toString()));
            instance.prepare();
            instance.play();
        });
        try {
            assertTrue("Media3 did not finish the generated clip", finished.await(20, TimeUnit.SECONDS));
            assertNull(failure.get());
        } finally {
            instrumentation.runOnMainSync(() -> player.get().release());
        }
    }
}
