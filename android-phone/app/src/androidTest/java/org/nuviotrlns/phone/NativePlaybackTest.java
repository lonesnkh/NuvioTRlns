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
        FamilyApi.Stream live = null;
        try {
            var isolated = service.get(8, TimeUnit.SECONDS);
            IProviderFetch bridge = new IProviderFetch.Stub() {
                @Override public android.os.ParcelFileDescriptor request(String url, String method, String headers, String payload, String redirect) {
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
                        return ProviderParcel.write(new org.json.JSONObject().put("ok", true).put("status", 200)
                                .put("headers", new org.json.JSONObject().put("content-type", "application/json"))
                                .put("body", body).put("bodyBase64", java.util.Base64.getEncoder()
                                    .encodeToString(body.getBytes(StandardCharsets.UTF_8))).toString());
                    } catch (org.json.JSONException bad) { throw new AssertionError(bad); }
                }
            };
            String htmlProvider = """
                    module.exports.getStreams = async (id, kind, season, episode) => {
                      try {
                      if (id !== '8765' || kind !== 'tv' || season !== 3 || episode !== 2) throw Error('identity');
                      const [response, digest, timer] = await Promise.all([
                        fetch(new URL('/detail', 'https://provider.example.org'), {headers:new Headers({Accept:'application/json'})}),
                        Promise.resolve(require('crypto-js').SHA256('abc').toString()),
                        new Promise(resolve => {
                          const ignored = setTimeout(resolve, 1, false);
                          clearTimeout(ignored);
                          const interval = setInterval(() => { clearInterval(interval); resolve(true); }, 4);
                        })]);
                      if (response.headers.get('Content-Type') !== 'application/json' ||
                        !timer || digest !== 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad') return [];
                      const $ = require('cheerio-without-node-native').load(await response.text());
                      return [{url:$('article').find('a.play').attr('href')}];
                      } catch (error) {
                        return [{fixtureError:String(error)}];
                      }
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
                String rows = run(isolated, provider, 8765, "tv", 3, 2, "fixture-provider", bridge);
                assertTrue(provider == htmlProvider ? "Async HTML and timer provider: " + rows : "JSON provider: " + rows,
                        rows.startsWith("["));
                var row = new org.json.JSONArray(rows).getJSONObject(0);
                assertFalse(row.optString("fixtureError"), row.has("fixtureError"));
                assertEquals(source.get(0).uri().toString(), row.getString("url"));
            }
            String wrapped = run(isolated, """
                    module.exports.default = {
                      getStreams() { return Promise.resolve({streams:[
                        {url: {url: 'https://media.example.org/approved-fixture.mp4'}}
                      ]}); }
                    };
                    """, 8765, "tv", 3, 2, "fixture-provider", bridge);
            assertEquals(source.get(0).uri().toString(), new org.json.JSONArray(wrapped).getJSONObject(0)
                    .getJSONObject("url").getString("url"));
            assertEquals("javascript", new org.json.JSONObject(run(isolated,
                    "module.exports = () => { throw Error('synthetic private detail'); };",
                    8765, "tv", 3, 2, "fixture-provider", bridge)).getString("error"));
            assertEquals("shape", new org.json.JSONObject(run(isolated,
                    "module.exports = () => ({ unexpected: true });",
                    8765, "tv", 3, 2, "fixture-provider", bridge)).getString("error"));
            assertEquals("result-size", new org.json.JSONObject(run(isolated,
                    "module.exports = () => [{url:'https://example.org/file.mp4',large:'x'.repeat(280000)}];",
                    8765, "tv", 3, 2, "fixture-provider", bridge)).getString("error"));
            assertEquals("[]", run(isolated, "module.exports = () => [];", 8765, "tv", 3, 2, "fixture-provider", bridge));
            assertParallelLargeFetch(isolated);
            if ("verify".equals(InstrumentationRegistry.getArguments().getString("phase")))
                live = licensedSource(worker, isolated);
            assertEquals("timeout", new org.json.JSONObject(
                    run(isolated, "while (true) {}", 8765, "tv", 3, 2, "fixture-provider", bridge)).getString("error"));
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
        if (live != null) playLicensedSource(live);
    }

    private static String run(IProviderSandbox service, String code, int id, String type, int season, int episode,
                              String provider, IProviderFetch broker) throws Exception {
        try (var script = ProviderParcel.write(code)) {
            return ProviderParcel.read(service.streams(script, id, type, season, episode, provider, broker), ProviderParcel.RESULT);
        }
    }

    private static void assertParallelLargeFetch(IProviderSandbox isolated) throws Exception {
        CountDownLatch both = new CountDownLatch(2);
        var broker = new IProviderFetch.Stub() {
            @Override public android.os.ParcelFileDescriptor request(String url, String method, String headers, String payload, String redirect) {
                both.countDown();
                try {
                    if (!both.await(4, TimeUnit.SECONDS)) return null;
                    String body = url.endsWith("/large") ? "Türkçe" + "x".repeat(500_000) : "küçük";
                    return ProviderParcel.write(new org.json.JSONObject().put("ok", true).put("status", 200).put("headers", new org.json.JSONObject())
                            .put("bodyBase64", java.util.Base64.getUrlEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8))).toString());
                } catch (Exception unavailable) { return null; }
            }
        };
        String result = run(isolated, """
                module.exports = async () => {
                  const responses = await Promise.all([
                    fetch('https://fixture.example.org/large'), fetch('https://fixture.example.org/small')
                  ]);
                  const [large,small] = await Promise.all(responses.map(response => response.text()));
                  if (large.length !== 500006 || !large.startsWith('Türkçe') || small !== 'küçük') throw Error('bridge');
                  const document = require('cheerio-without-node-native').load('<main data-fixture="large"></main>' + large);
                  if (document('main').attr('data-fixture') !== 'large') throw Error('HTML limit');
                  return [{url:'https://fixture.example.org/fixture.mp4'}];
                };
                """, 603, "movie", -1, -1, "fixture", broker);
        assertEquals(1, new org.json.JSONArray(result).length());
    }

    private static FamilyApi.Stream licensedSource(URI origin, IProviderSandbox isolated) throws Exception {
        // Sintel trailer, (c) Blender Foundation, CC BY 3.0, https://durian.blender.org/about/.
        String url = "https://media.w3.org/2010/05/sintel/trailer.mp4";
        var httpFailure = new AtomicReference<String>();
        var bridge = new IProviderFetch.Stub() {
            @Override public android.os.ParcelFileDescriptor request(String address, String method, String headers, String payload, String redirect) {
                if (!url.equals(address) || !"GET".equals(method)) return null;
                try { return ProviderParcel.write(ProviderHttp.request(origin, address, method, headers, payload, false)); }
                catch (Exception refused) {
                    httpFailure.set(refused.getClass().getSimpleName());
                    return ProviderParcel.write("{\"ok\":false,\"status\":0,\"headers\":{},\"bodyBase64\":\"\"}");
                }
            }
        };
        String script = """
                module.exports = async (id, type, season, episode) => {
                  if (type !== 'movie' || id !== '45745' || season !== null || episode !== null ||
                      SCRAPER_ID !== 'blender-authorized-fixture') throw Error('contract');
                  const url = 'https://media.w3.org/2010/05/sintel/trailer.mp4';
                  const responses = await Promise.all([
                    fetch(url, {headers:{Range:'bytes=0-524287'}}),
                    fetch(url, {headers:{Range:'bytes=524288-1048575'}})
                  ]);
                  const [first,second] = await Promise.all(responses.map(row => row.arrayBuffer()));
                  if (first.byteLength !== 524288 || second.byteLength !== 524288) throw Error('range sizes');
                  return responses.every(row => row.status === 206 && row.headers.get('content-type').startsWith('video/mp4'))
                    ? [{url:{url}, name:'Sintel · Blender Foundation'}] : [];
                };
                """;
        String result = "";
        for (int attempt = 0; attempt < 3; attempt++) {
            httpFailure.set(null);
            result = run(isolated, script, 45745, "movie", -1, -1, "blender-authorized-fixture", bridge);
            if (!java.util.Set.of("SocketTimeoutException", "InterruptedIOException", "ConnectException",
                    "UnknownHostException", "SocketException", "EOFException", "StreamResetException",
                    "ConnectionShutdownException").contains(java.util.Objects.toString(httpFailure.get(), ""))) break;
        }
        assertNull("Licensed HTTPS fixture request failed", httpFailure.get());
        assertTrue("Licensed HTTPS fixture did not return a provider result", result.startsWith("["));
        FamilyApi.Stream stream = ProviderResult.stream(origin, new org.json.JSONArray(result).getJSONObject(0),
                "Sintel", "Kabul testi");
        assertNotNull(stream);
        return stream;
    }

    private static void playLicensedSource(FamilyApi.Stream stream) throws Exception {
        var runner = InstrumentationRegistry.getInstrumentation();
        var player = new AtomicReference<ExoPlayer>();
        var failure = new AtomicReference<PlaybackException>();
        var ready = new CountDownLatch(1);
        runner.runOnMainSync(() -> {
            var exo = new ExoPlayer.Builder(runner.getTargetContext()).build();
            player.set(exo);
            exo.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_READY) ready.countDown();
                }
                @Override public void onPlayerError(PlaybackException error) {
                    failure.set(error);
                    ready.countDown();
                }
            });
            exo.setMediaItem(new MediaItem.Builder().setUri(stream.uri().toString()).setMimeType(stream.mime()).build());
            exo.prepare();
            exo.play();
        });
        try {
            assertTrue("Licensed HTTPS video did not become playable", ready.await(30, TimeUnit.SECONDS));
            assertNull(failure.get());
            for (int i = 0; i < 12; i++) {
                var position = new java.util.concurrent.atomic.AtomicLong();
                runner.runOnMainSync(() -> position.set(player.get().getCurrentPosition()));
                if (position.get() > 1000) return;
                Thread.sleep(250);
            }
            fail("Licensed HTTPS playback did not advance");
        } finally { runner.runOnMainSync(() -> player.get().release()); }
    }
}
