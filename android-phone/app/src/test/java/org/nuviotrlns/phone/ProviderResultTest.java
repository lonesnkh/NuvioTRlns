package org.nuviotrlns.phone;

import static org.junit.Assert.*;
import java.net.URI;
import org.json.JSONObject;
import org.junit.Test;

public final class ProviderResultTest {
    private static final URI FAMILY = URI.create("https://fixture.workers.dev");

    @Test public void acceptsNuvioObjectUrlsAndExplicitHlsWithoutAnExtension() throws Exception {
        var row = new JSONObject("""
                {"url":{"url":"https://assets.example.org/media/abc?signature=fixture"},
                 "type":"hls","quality":"1080p","language":"Türkçe"}
                """);
        var stream = ProviderResult.stream(FAMILY, row, "Başlık", "Sağlayıcı");
        assertNotNull(stream);
        assertEquals("application/x-mpegURL", stream.mime());
        assertEquals("Başlık · 1080p · Türkçe", stream.title());
    }

    @Test public void refusesProxyHeadersAndUnverifiedResultShapes() throws Exception {
        for (String row : new String[]{
                "{\"url\":\"https://example.org/file\",\"infoHash\":\"anything\"}",
                "{\"url\":\"https://example.org/file\"}",
                "{\"url\":\"https://example.org/file.m3u8\",\"headers\":{\"Cookie\":\"fixture\"}}",
                "{\"url\":\"https://example.org/file.m3u8\",\"behaviorHints\":{\"proxyHeaders\":{}}}",
                "{\"url\":\"https://fixture.workers.dev/p/x.mp4\"}"}) {
            assertNull(ProviderResult.stream(FAMILY, new JSONObject(row), "Başlık", "Sağlayıcı"));
        }
    }
}
