package org.nuviotrlns.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import java.util.Arrays;
import java.util.Collections;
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
}
