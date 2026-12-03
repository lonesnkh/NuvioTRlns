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
            IProviderFetch bridge = new IProviderFetch.Stub() {
                @Override public String get(String url) {
                    throw new AssertionError("QuickJS should use the HTTP request broker");
                }
                @Override public String request(String url, String method, String headers, String payload, String redirect) {
                    assertNotEquals(app.getApplicationInfo().uid, android.os.Binder.getCallingUid());
                    try {
                        assertEquals("application/json", new org.json.JSONObject(headers).getString("accept"));
                        String body;
                        if ("GET".equals(method)) {
                            assertEquals("https://provider.example.org/detail", url);
                            body = "<article><a class='play' href='https://media.example.org/approved-fixture.mp4'>play</a></article>";
                        } else {
                            assertEquals("POST", method);
                            assertEquals("https://provider.example.org/search", url);
                            assertEquals("{\"id\":\"8765\"}", new org.json.JSONObject(payload).getString("value"));
                            body = "{\"file\":\"https://media.example.org/approved-fixture.mp4\"}";
                        }
                        return new org.json.JSONObject().put("ok", true).put("status", 200)
                                .put("headers", new org.json.JSONObject().put("content-type", "application/json"))
                                .put("body", body).put("bodyBase64", java.util.Base64.getEncoder()
                                    .encodeToString(body.getBytes(StandardCharsets.UTF_8))).toString();
                    } catch (org.json.JSONException bad) { throw new AssertionError(bad); }
                }
            };
            String htmlProvider = """
                    module.exports.getStreams = async (id, kind, season, episode) => {
                      if (id !== '8765' || kind !== 'tv' || season !== 3 || episode !== 2) throw Error('identity');
                      const [response, digest] = await Promise.all([
                        fetch(new URL('/detail', 'https://provider.example.org'), {headers:new Headers({Accept:'application/json'})}),
                        Promise.resolve(require('crypto-js').SHA256('abc').toString())]);
                      if (response.headers.get('Content-Type') !== 'application/json' ||
                        digest !== 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad') return [];
                      const $ = require('cheerio-without-node-native').load(await response.text());
                      return [{url:$('article').find('a.play').attr('href')}];
                    };
                    """;
            String jsonProvider = """
                    async function getStreams(id) {
                      const response = await fetch('https://provider.example.org/search', {
                        method:'POST', headers:[['Accept','application/json']], body:JSON.stringify({id})
                      });
                      const bytes = new Uint8Array(await response.arrayBuffer());
                      return bytes.length ? [{url:(await response.json()).file}] : [];
                    }
                    """;
            for (String provider : new String[]{htmlProvider, jsonProvider}) {
                String rows = isolated.streams(provider, 8765, "tv", 3, 2, bridge);
                assertEquals(source.get(0).uri().toString(), new org.json.JSONArray(rows).getJSONObject(0).getString("url"));
            }
            String wrapped = isolated.streams("""
                    module.exports.default = {
                      getStreams() { return Promise.resolve({streams:[
                        {url: {url: 'https://media.example.org/approved-fixture.mp4'}}
                      ]}); }
                    };
                    """, 8765, "tv", 3, 2, bridge);
            assertEquals(source.get(0).uri().toString(), new org.json.JSONArray(wrapped).getJSONObject(0)
                    .getJSONObject("url").getString("url"));
            assertEquals("javascript", new org.json.JSONObject(isolated.streams(
                    "module.exports = () => { throw Error('synthetic private detail'); };",
                    8765, "tv", 3, 2, bridge)).getString("error"));
            assertEquals("shape", new org.json.JSONObject(isolated.streams(
                    "module.exports = () => ({ unexpected: true });",
                    8765, "tv", 3, 2, bridge)).getString("error"));
            assertEquals("[]", isolated.streams("module.exports = () => [];", 8765, "tv", 3, 2, bridge));
            assertEquals("timeout", new org.json.JSONObject(
                    isolated.streams("while (true) {}", 8765, "tv", 3, 2, bridge)).getString("error"));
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
