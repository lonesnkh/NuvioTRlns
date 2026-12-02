package org.nuviotrlns.update;

import static org.junit.Assert.*;
import java.net.URI;
import org.junit.Test;

public final class ReleaseNetworkTest {
    private static final String REPO = "https://github.com/lonesnkh/NuvioTRlns/releases/";
    private static final String TV = "org.nuviotrlns.tv";
    private static final URI TV_CHANNEL = URI.create(REPO + "latest/download/tv.json");

    @Test public void releaseIsBoundToRepositoryAndPlatform() {
        assertTrue(ReleaseNetwork.githubChannel(TV_CHANNEL, TV));
        assertFalse(ReleaseNetwork.githubChannel(TV_CHANNEL, "org.nuviotrlns.phone"));
        assertTrue(ReleaseNetwork.permitsArtifact(TV_CHANNEL, URI.create(REPO + "download/android-2/tv.apk"), TV));
        assertFalse(ReleaseNetwork.permitsArtifact(TV_CHANNEL, URI.create(REPO + "download/android-2/phone.apk"), TV));
        assertFalse(ReleaseNetwork.permitsArtifact(TV_CHANNEL, URI.create(REPO.replace("lonesnkh/NuvioTRlns", "other/NuvioTRlns") +
                "download/android-2/tv.apk"), TV));
    }

    @Test public void redirectsPermitOnlyTaggedManifestAndGitHubReleaseCdn() {
        URI version = ReleaseNetwork.redirect(TV_CHANNEL, "/lonesnkh/NuvioTRlns/releases/download/android-2/tv.json", TV);
        assertTrue(ReleaseNetwork.releaseCdn(ReleaseNetwork.redirect(version,
                "https://release-assets.githubusercontent.com/github-production-release-asset/abc?fixture=123", TV)));
        assertThrows(SecurityException.class, () -> ReleaseNetwork.redirect(TV_CHANNEL,
                "/lonesnkh/NuvioTRlns/releases/download/android-2/phone.json", TV));
        assertThrows(SecurityException.class, () -> ReleaseNetwork.redirect(version, "http://release-assets.githubusercontent.com/a", TV));
        assertThrows(SecurityException.class, () -> ReleaseNetwork.redirect(version, "https://release-assets.githubusercontent.com.evil.example/a", TV));
        assertThrows(SecurityException.class, () -> ReleaseNetwork.redirect(
                URI.create("https://release-assets.githubusercontent.com/a"), "https://objects.githubusercontent.com/b", TV));
    }
}
