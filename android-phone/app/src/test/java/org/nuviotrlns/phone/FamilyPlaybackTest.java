package org.nuviotrlns.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import java.util.Arrays;
import java.util.Collections;
import java.net.URI;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class FamilyPlaybackTest {
    @Test public void prefersThePlayableCatalogWhenBothAreAdvertised() throws Exception {
        JSONObject manifest = new JSONObject("""
                {"resources":["subtitles","stream"],"catalogs":[
                  {"type":"movie","id":"nuviotrlns-tmdb"},
                  {"type":"movie","id":"unrelated"},
                  {"type":"series","id":"nuviotrlns-tmdb"},
                  {"type":"movie","id":"nuviotrlns-approved"}]}
                """);
        assertEquals(Arrays.asList(FamilyApi.APPROVED, FamilyApi.DISCOVERY), FamilyApi.availableCatalogs(manifest, "movie"));
        assertEquals(Collections.singletonList(FamilyApi.DISCOVERY), FamilyApi.availableCatalogs(manifest, "series"));
        assertTrue(FamilyApi.hasStreams(manifest));
    }

    @Test public void existingSubtitleOnlyFamilyManifestsRemainValid() throws Exception {
        JSONObject manifest = new JSONObject("{\"resources\":[\"subtitles\"],\"catalogs\":[]}");
        assertTrue(FamilyApi.availableCatalogs(manifest, "movie").isEmpty());
        assertFalse(FamilyApi.hasStreams(manifest));
        assertTrue(FamilyApi.hasStreams(new JSONObject("{\"resources\":[{\"name\":\"stream\"}]}")));
    }

    @Test public void nativeManifestOnlySelectsTheFirstPartyProvider() throws Exception {
        JSONObject manifest = new JSONObject("""
                {"scrapers":[{"id":"nuviotrlns-dynamic","filename":"dynamic.js",
                  "enabled":true,"supportedTypes":["tv"]}]}
                """);
        assertTrue(NativeFamilyApi.serves(manifest, "series"));
        assertFalse(NativeFamilyApi.serves(manifest, "movie"));
        manifest.getJSONArray("scrapers").getJSONObject(0).put("filename", "external.js");
        assertFalse(NativeFamilyApi.serves(manifest, "series"));
    }

    @Test public void bothAddonTransportsUseTheSameDirectStreamPolicy() throws Exception {
        JSONArray rows = new JSONArray("""
                [{"url":"https://media.example.org/video.m3u8","title":"İlk"},
                 {"url":"https://media.example.org/video.m3u8","title":"Tekrar"},
                 {"url":"https://media.example.org/proxy.mp4","behaviorHints":{"proxyHeaders":{}}},
                 {"url":"https://fixture.family.workers.dev/video.mp4"},
                 {"url":"https://media.example.org/torrent.mp4","infoHash":"fixture"},
                 {"url":"https://media.example.org/video.mpd","title":"İkinci"}]
                """);
        assertEquals(Arrays.asList("İlk", "İkinci"), FamilyApi.directStreams(
                URI.create("https://fixture.family.workers.dev"), rows, "Video")
                .stream().map(FamilyApi.Stream::title).collect(java.util.stream.Collectors.toList()));
    }
}
