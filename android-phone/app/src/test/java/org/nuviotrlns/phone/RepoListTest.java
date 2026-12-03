package org.nuviotrlns.phone;

import static org.junit.Assert.*;
import org.junit.Test;
import org.nuviotrlns.repos.RepoList;

public final class RepoListTest {
    @Test public void importsAndRoundTripsStandardRepoLists() throws Exception {
        var repos = RepoList.importText("""
                {"plugins":[
                  {"manifestUrl":"https://one.example/manifest.json"},
                  {"url":"https://two.example/nuvio/manifest.json","enabled":false},
                  {"url":"https://one.example/manifest.json"}]}
                """);
        assertEquals(2, repos.size());
        assertEquals(Boolean.FALSE, repos.get("https://two.example/nuvio/manifest.json"));
        assertEquals(repos, RepoList.parse(RepoList.json(repos)));
        assertThrows(IllegalArgumentException.class, () -> RepoList.manifest("https://one.example/p/token/manifest.json"));
        assertThrows(IllegalArgumentException.class, () -> RepoList.manifest("https://one.example/manifest.json?key=secret"));
        assertTrue(RepoList.restricted("https://izlelan.com/manifest.json", "https://family.example"));
    }

    @Test public void acceptsTheNativeGlobalEntryPoint() throws Exception {
        var rows = NuvioScript.streams("function getStreams(id,type){return Promise.resolve([{name:type+id}]);}",
                82, "movie", -1, -1, url -> null);
        assertEquals("movie82", rows.getJSONObject(0).getString("name"));
    }
}
