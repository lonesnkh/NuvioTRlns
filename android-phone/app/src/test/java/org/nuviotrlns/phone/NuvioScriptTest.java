package org.nuviotrlns.phone;

import static org.junit.Assert.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public final class NuvioScriptTest {
    private static final URI ORIGIN = URI.create("https://fixture.family.workers.dev");

    @Test public void installsExecutesAndRefreshesThePublishedModuleWithoutCredentials() throws Exception {
        String code;
        try (var input = getClass().getResourceAsStream("/dynamic.js")) {
            assertNotNull(input);
            code = new String(input.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n")
                    .replace("'https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/plugins/v1/runtime.json'",
                            "\"" + ORIGIN + "/native/v1/runtime.json\"");
        }
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        String id = "tmdb:123:2:4";
        String suffix = "/stream/series/tmdb%3A123%3A2%3A4/audioLanguage=original";
        AtomicInteger installs = new AtomicInteger();
        NativeFamilyApi api = new NativeFamilyApi(ORIGIN, (url, max) -> {
            assertEquals(ORIGIN, EndpointPolicy.origin(url));
            return switch (url.getRawPath()) {
                case "/native/v1/manifest.json" -> {
                    installs.incrementAndGet();
                    yield """
                            {"scrapers":[{"id":"nuviotrlns-dynamic","filename":"dynamic.js",
                            "enabled":true,"supportedTypes":["tv"]}]}
                            """;
                }
                case "/native/v1/dynamic.js" -> code;
                case "/native/v1/release.json" -> "{\"version\":\"1.0.0\",\"sha256\":\"" + sha + "\"}";
                case "/native/v1/runtime.json" -> "{\"schema\":1,\"origin\":\"" + ORIGIN + "\"}";
                case "/provider/v1/stream/series/tmdb%3A123%3A2%3A4/audioLanguage=original" ->
                        "{\"streams\":[{\"url\":\"https://media.example.org/episode.mp4\",\"title\":\"Orijinal\"}]}";
                default -> throw new AssertionError("Unexpected network request");
            };
        });
        api.install();
        List<FamilyApi.Stream> rows = api.streams("series", id, suffix, "Dizi");
        assertEquals(1, rows.size());
        assertEquals("https://media.example.org/episode.mp4", rows.get(0).uri().toString());
        assertEquals(1, installs.get());
    }

    @Test(timeout = 3000) public void stopsLoopsAndDoesNotExposeJava() throws Exception {
        assertEquals(0, NuvioScript.streams("while (true) {}", 1, "movie", -1, -1, url -> null).length());
        String code = """
                module.exports.getStreams = function() {
                  return [{java:typeof java, Packages:typeof Packages, require:typeof require}];
                };
                """;
        var row = NuvioScript.streams(code, 1, "movie", -1, -1, url -> null).getJSONObject(0);
        assertEquals("undefined", row.getString("java"));
        assertEquals("undefined", row.getString("Packages"));
        assertEquals("undefined", row.getString("require"));
    }
}
