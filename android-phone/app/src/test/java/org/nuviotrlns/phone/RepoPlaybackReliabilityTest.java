package org.nuviotrlns.phone;

import static org.junit.Assert.*;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import androidx.media3.extractor.text.CuesWithTiming;

public final class RepoPlaybackReliabilityTest {
    private static final URI BASE = URI.create("https://public.example.org/repo/manifest.json");
    private static final URI FAMILY = URI.create("https://fixture.family.workers.dev");

    @Test public void acceptsLargeNativeManifestsAndSkipsUnsupportedRows() throws Exception {
        JSONArray entries = new JSONArray();
        entries.put(new JSONObject().put("filename", "../escape.js"));
        entries.put(new JSONObject().put("filename", "providers/no.js").put("disabledPlatforms", new JSONArray("[\"android\"]")));
        entries.put(new JSONObject().put("filename", "providers/embed.js").put("supportsExternalPlayer", false));
        for (int i = 0; i < 36; i++) entries.put(new JSONObject().put("name", "Provider " + i)
                .put("filename", "providers/nested/file" + i + ".js").put("supportedTypes", new JSONArray("[\"tv\"]")));
        var repository = RepoManifest.parse(BASE, new JSONObject().put("scrapers", entries));
        assertEquals(36, repository.providers().size());
        assertNull(repository.stremio());
        assertEquals(BASE.resolve("providers/nested/file0.js"), repository.providers().get(0).script());
        assertTrue(repository.providers().get(0).series());
        assertFalse(repository.providers().get(0).movie());
    }

    @Test public void stremioHonorsDeclaredResourcesTypesAndPrefixes() throws Exception {
        var repository = RepoManifest.parse(BASE, new JSONObject("""
                {"id":"test.approved","types":["movie","series"],"resources":[
                  {"name":"stream","types":["series"],"idPrefixes":["tt"]}]}
                """));
        assertTrue(repository.providers().isEmpty());
        assertEquals(BASE.resolve("stream/series/tt1234567%3A2%3A5.json"), repository.stream("series", "tt1234567:2:5"));
        assertNull(repository.stream("movie", "tt1234567"));
        assertNull(repository.stream("series", "tmdb:123:2:5"));
        assertThrows(IllegalArgumentException.class, () -> RepoManifest.parse(BASE, new JSONObject("{\"plugins\":[]}")));
    }

    @Test public void keepsDeclaredSeriesArgumentAndChecksAnimeCategory() throws Exception {
        var repository = RepoManifest.parse(BASE, new JSONObject("""
                {"scrapers":[
                  {"id":"series-plugin","filename":"series.js","supportedTypes":["series"]},
                  {"id":"anime-plugin","filename":"anime.js","supportedTypes":["anime"],"enabled":false}
                ]}
                """));
        var series = repository.providers().get(0);
        var anime = repository.providers().get(1);
        assertEquals("series-plugin", series.id());
        assertEquals("series", series.scriptType(true));
        assertTrue(series.supports(true, false));
        assertFalse(anime.supports(true, false));
        assertTrue(anime.supports(true, true));
        assertFalse(anime.enabled());
    }

    @Test public void catalogImagesAcceptOnlyExistingTmdbArtwork() {
        assertTrue(CatalogArtwork.allowed("https://image.tmdb.org/t/p/w342/fixture.jpg"));
        assertFalse(CatalogArtwork.allowed("https://image.tmdb.org.example.org/t/p/w342/fixture.jpg"));
        assertFalse(CatalogArtwork.allowed("https://image.tmdb.org/t/p/w342/fixture.jpg?token=fixture"));
        assertFalse(CatalogArtwork.allowed("http://image.tmdb.org/t/p/w342/fixture.jpg"));
    }

    @Test public void acceptsSecureRedirectAndSeparatesRepositoryFailures() throws Exception {
        assertEquals(BASE.resolve("release/manifest.json"), ProviderHttp.redirect(FAMILY, BASE, "release/manifest.json"));
        assertThrows(java.io.IOException.class, () -> ProviderHttp.redirect(FAMILY, BASE, "http://public.example.org/manifest.json"));
        assertThrows(java.io.IOException.class, () -> ProviderHttp.redirect(FAMILY, BASE, FAMILY + "/manifest.json"));
        assertTrue(UserNativeRepositories.problem(new HttpJson.Rejected(404)).contains("404"));
        assertTrue(UserNativeRepositories.problem(new HttpJson.Rejected(403)).contains("erişime izin vermedi"));
        assertTrue(UserNativeRepositories.problem(new java.net.SocketTimeoutException()).contains("zamanında"));
    }

    @Test public void mergingPrefersMeasuredAudioAndStableSourcesAndKeepsSeekPosition() {
        var first = row("first", "Dublaj");
        var stable = row("stable", "1080 başlığı");
        var high = row("high", "4K başlığı");
        var merged = PlaybackOrder.rank(Arrays.asList(first, high), Arrays.asList(stable, first), false, uri -> {
            if (uri.equals(first.uri())) return new PlaybackOrder.Evidence(0, 1900, 720, true, true);
            if (uri.equals(high.uri())) return new PlaybackOrder.Evidence(2, 800, 2160, false, true);
            return new PlaybackOrder.Evidence(0, 900, 1080, false, true);
        });
        assertEquals(Arrays.asList(first, stable, high), merged);
        assertEquals(Arrays.asList(stable, first), PlaybackOrder.rank(Arrays.asList(first, stable),
                Collections.emptyList(), true, uri -> new PlaybackOrder.Evidence(0, 0,
                        uri.equals(first.uri()) ? 720 : 1080, uri.equals(first.uri()), true)));
        var attempt = new PlaybackOrder(3, 2500);
        assertEquals(0, attempt.next());
        attempt.observe(38300);
        assertEquals(2, attempt.select(2));
        assertEquals(1, attempt.next());
        assertEquals(-1, attempt.next());
        assertEquals(38300, attempt.position());
        assertEquals(0, attempt.select(0));
    }

    @Test public void subtitleDelayClipsCuesNearTheStart() {
        var cue = new CuesWithTiming(new ArrayList<>(), 100_000, 700_000);
        assertEquals(350_000, SubtitleTiming.shift(cue, 250_000).startTimeUs);
        var earlier = SubtitleTiming.shift(cue, -250_000);
        assertEquals(0, earlier.startTimeUs);
        assertEquals(550_000, earlier.durationUs);
        assertNull(SubtitleTiming.shift(cue, -1_000_000));
    }

    private static FamilyApi.Stream row(String id, String title) {
        return new FamilyApi.Stream(URI.create("https://media.example.org/" + id + ".mp4"), title, "", "", 0);
    }
}
