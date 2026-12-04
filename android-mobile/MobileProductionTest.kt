// The instrumented app and Compose library are different Gradle modules.
@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package org.nuviotrlns.phone

import android.content.ComponentName
import android.content.pm.ServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.features.autosync.AutoSyncSubtitleHttp
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.player.FamilySubtitleDefaults
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.plugins.PluginScraper
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MobileProductionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun readsTheOldEncryptedAccountAndSeparateProfileQueuesAfterUpgrade() {
        assertEquals("org.nuviotrlns.phone", context.packageName)
        assertEquals(101L, context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode)
        val vault = LinkVault(context)
        val saved = JSONObject(vault.read("sync"))
        assertEquals("00000000-0000-4000-8000-000000000001", saved.getString("account"))
        assertEquals("fixture-refresh-token", saved.getString("refresh"))
        assertTrue(vault.read().endsWith("/addon/manifest.json"))
        val oldSlot = "native-repos:" + UUID.nameUUIDFromBytes(vault.read().toByteArray(Charsets.UTF_8))
        val oldRepo = JSONObject(vault.read(oldSlot)).getJSONArray("repositories").getJSONObject(0)
        assertEquals("https://fixture.example.org/manifest.json", oldRepo.getString("url"))
        assertFalse(oldRepo.getBoolean("enabled"))
        val queue = "outbox/fixture.family.workers.dev/" + saved.getString("account")
        assertEquals(326_000L, JSONArray(vault.read(queue)).getJSONObject(0).getJSONObject("value").getLong("positionMs"))
        val profile = vault.read("$queue/profile/00000000-0000-4000-8000-000000000005")
        assertEquals(120_000L, JSONArray(profile).getJSONObject(0).getJSONObject("value").getLong("positionMs"))
        assertFalse(profile.contains("temporary-fixture-profile-ticket"))
    }

    @Test fun runsUpstreamJavascriptInTheIsolatedServiceWithNoPrivateNetworkAccess() {
        val service = context.packageManager.getServiceInfo(ComponentName(context, MobileProviderService::class.java), 0)
        assertTrue(service.flags and ServiceInfo.FLAG_ISOLATED_PROCESS != 0)
        assertFalse(service.exported)
        assertFalse(AppFeaturePolicy.p2pEnabled)
        assertFalse(AppFeaturePolicy.inAppUpdaterEnabled)
        MobileProviderBoundary.install(context)
        val script = """
            module.exports.getStreams = async function(id, type, season, episode) {
              await new Promise(resolve => setTimeout(resolve, 3));
              const requests = await Promise.all([
                fetch('http://127.0.0.1:1/'),
                fetch('https://fixture.family.workers.dev/family/session')
              ]);
              if (TMDB_API_KEY || requests.some(row => row.status !== 0)) throw Error('isolation');
              return [{title: 'Fixture', url: 'https://media.example.org/' + [id, type, season, episode].join('/') + '.m3u8'}];
            };
        """.trimIndent()
        val scraper = PluginScraper(id = "fixture", repositoryUrl = "https://fixture.example.org/manifest.json",
            name = "Fixture", description = "", version = "1", filename = "test.js", supportedTypes = listOf("tv"),
            enabled = true, manifestEnabled = true, code = script)
        val rows = runBlocking { PluginRepository.executeScraper(scraper, "tmdb:104", "tv", 2, 3).getOrThrow() }
        assertEquals("https://media.example.org/104/tv/2/3.m3u8", rows.single().url)
    }

    @Test fun migratesSeparateLibraryGroupsAndPreferencesIntoOnlyTheSelectedProfile() {
        val mainThread = InstrumentationRegistry.getInstrumentation()
        mainThread.runOnMainSync {
            fun choose(index: Int) = ProfileRepository.activateFamilyProfile(NuvioProfile(
                id = "test-$index", userId = "test", profileIndex = index, name = "Local fixture",
                usesPrimaryAddons = true, usesPrimaryPlugins = true,
            ))
            val snapshot = MobileFamilyProfileData.Snapshot(
                favorites = listOf("movie/tt1234567"),
                watchlist = listOf("movie/tt1234567", "series/tmdb:104"),
                playback = FamilySync.PlaybackPreferences(1, "audio-tr", "source-manual", false, 250),
            )
            choose(818)
            MobileFamilyProfileData.apply(context, 818, snapshot)
            MobileFamilyProfileData.apply(context, 818, snapshot)
            val saved = LibraryRepository.savedItem("tt1234567")
            assertEquals(setOf(MobileFamilyProfileData.FAVORITES, MobileFamilyProfileData.WATCHLIST), saved?.listKeys)
            assertEquals(setOf(MobileFamilyProfileData.WATCHLIST), LibraryRepository.savedItem("tmdb:104")?.listKeys)
            assertEquals("tr", PlayerSettingsRepository.uiState.value.preferredAudioLanguage)
            assertEquals(250, FamilySubtitleDefaults.delay)
            choose(819)
            context.getSharedPreferences("MainActivity", android.content.Context.MODE_PRIVATE).edit()
                .putBoolean("originalAudio", true).putInt("subtitleDelayMs", -250).apply()
            MobileFamilyProfileData.apply(
                context, 819, MobileFamilyProfileData.Snapshot(emptyList(), emptyList(), null), legacyArchive = true,
            )
            assertFalse(LibraryRepository.isSaved("tt1234567"))
            assertEquals("original", PlayerSettingsRepository.uiState.value.preferredAudioLanguage)
            assertEquals(-250, FamilySubtitleDefaults.delay)
        }
    }

    @Test fun autoSyncReadsPrivateSubtitleOnlyInsideActiveProfileCache() {
        MobileFamilySubtitles.activate(context, 818)
        val path = File(context.cacheDir, "family-vtt/818/" + "a".repeat(64) + ".vtt")
        path.parentFile!!.mkdirs()
        val subtitle = "WEBVTT\n\n00:00:00.000 --> 00:00:02.000\nTürkçe\n"
        path.writeText(subtitle)
        val uri = android.net.Uri.fromFile(path).toString()
        try {
            val response = runBlocking { AutoSyncSubtitleHttp.get(uri, emptyMap(), 2048) }
            assertEquals(200, response.status)
            assertEquals(subtitle, response.body)
            MobileFamilySubtitles.activate(context, 819)
            assertEquals(null, runBlocking { FamilySubtitleDefaults.readPrivateTrack?.invoke(uri, 2048) })
        } finally {
            MobileFamilySubtitles.lock()
            path.delete()
        }
    }
}
