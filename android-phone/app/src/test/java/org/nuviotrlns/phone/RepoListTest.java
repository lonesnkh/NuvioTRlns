package org.nuviotrlns.phone;

import static org.junit.Assert.*;
import org.junit.Test;
import org.nuviotrlns.repos.RepoList;

public final class RepoListTest {
    @org.junit.Test public void providerChoicesStayStableAcrossManifestReordering() throws Exception {
        String repo = "https://packages.example.org/repo/manifest.json";
        String first = org.nuviotrlns.repos.RepoList.providerKey("fixture-long-provider-id");
        var settings = new java.util.LinkedHashMap<String, Boolean>();
        for (int i = 95; i >= 0; i--) settings.put(org.nuviotrlns.repos.RepoList.providerKey("id-" + i), i % 2 == 0);
        settings.put(first, false);
        var wire = org.nuviotrlns.repos.RepoList.providerChoices(settings);
        org.junit.Assert.assertTrue(wire.length() <= 60);
        org.junit.Assert.assertEquals(settings, org.nuviotrlns.repos.RepoList.providerChoices(wire));
        org.junit.Assert.assertNotEquals(org.nuviotrlns.repos.RepoList.providerItem(repo),
                org.nuviotrlns.repos.RepoList.providerItem("https://another.example.org/repo/manifest.json"));
    }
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
