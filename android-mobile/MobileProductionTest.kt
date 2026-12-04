// The instrumented app and Compose library are different Gradle modules.
@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package org.nuviotrlns.phone

import android.content.ComponentName
import android.content.pm.ServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.FamilyAddonTransport
import com.nuvio.app.features.autosync.AutoSyncSubtitleHttp
import com.nuvio.app.features.catalog.fetchCatalogPage
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.player.FamilySubtitleDefaults
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.plugins.PluginScraper
import com.nuvio.app.features.plugins.runtime.PluginRuntime
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.nuviotrlns.repos.RepoList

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

    @Test fun standardNuvioCatalogSearchAndDetailsUseTheManagedFamilyAddon() = runBlocking {
        val url = FamilyAddonTransport.MANIFEST
        val raw = JSONObject("""{
          "id":"org.nuviotrlns.family","name":"Aile","version":"0.6.0","types":["movie","series"],
          "resources":["catalog","meta","subtitles"],"idPrefixes":["tmdb:"],
          "catalogs":[{"id":"nuviotrlns-tmdb","type":"movie","name":"Keşif","extra":[
            {"name":"genre","options":["Disney+ · Türkiye","Popüler"]},{"name":"search"},{"name":"skip"}
          ]}]
        }""")
        val requested = java.util.concurrent.ConcurrentLinkedQueue<String>()
        FamilyAddonTransport.load = { address ->
            val path = MobileFamilyCatalog.path(address)
            requested.add(path)
            when {
                path == "/manifest.json" -> MobileFamilyCatalog.manifest(raw)
                path.startsWith("/catalog/") ->
                    """{"metas":[{"id":"tmdb:21","type":"movie","name":"Original Film","description":"Türkçe açıklama"}]}"""
                path == "/meta/movie/tmdb%3A21.json" ->
                    """{"meta":{"id":"tmdb:21","type":"movie","name":"Original Film","description":"Türkçe açıklama"}}"""
                path == "/meta/series/tmdb%3A22.json" ->
                    """{"meta":{"id":"tmdb:22","type":"series","name":"Original Series","videos":[
                      {"id":"tmdb:22:2:3","season":2,"episode":3,"title":"Üçüncü bölüm"}
                    ]}}"""
                else -> error("Unexpected fixture path")
            }
        }
        try {
            AddonRepository.setFamilyAddonActive(true)
            AddonRepository.initialize()
            withTimeout(5_000) { AddonRepository.awaitManifestsLoaded() }
            val managed = AddonRepository.uiState.value.addons.single { it.manifestUrl == url }.manifest!!
            assertEquals(listOf("Disney+ · Türkiye", "Popüler"), managed.catalogs.single().extra.first().options)
            assertFalse(managed.resources.any { it.name == "subtitles" })
            val page = fetchCatalogPage(url, "movie", "nuviotrlns-tmdb", genre = "Disney+ · Türkiye")
            assertEquals("Original Film", page.items.single().name)
            fetchCatalogPage(url, "movie", "nuviotrlns-tmdb", search = "Türkçe film")
            assertTrue(requested.any { "search=T%C3%BCrk%C3%A7e%20film" in it })
            assertTrue(requested.any { "genre=Disney%2B%20%C2%B7%20T%C3%BCrkiye" in it })
            assertEquals("Türkçe açıklama", MetaDetailsRepository.fetch("movie", "tmdb:21", cacheResult = false)?.description)
            val episode = MetaDetailsRepository.fetch("series", "tmdb:22", cacheResult = false)?.videos?.single()
            assertEquals(2, episode?.season)
            assertEquals(3, episode?.episode)
            assertTrue(runCatching { MobileFamilyCatalog.path("https://nuviotrlns-family.invalid/family/session") }.isFailure)
        } finally {
            MobileFamilyCatalog.lock()
        }
        assertFalse(AddonRepository.uiState.value.addons.any { it.manifestUrl == url })
    }

    @Test fun legacyRepoMigrationKeepsStremioDisabledAndRestoresNativeProviderChoices() = runBlocking {
        val vault = LinkVault(context)
        val slot = "native-repos:" + UUID.nameUUIDFromBytes(vault.read().toByteArray(Charsets.UTF_8))
        val original = vault.read(slot)
        val native = "https://fixture.example.org/native/manifest.json"
        val stremio = "https://fixture.example.org/stremio/manifest.json"
        val oldTransport = PluginRuntime.repositoryText
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                ProfileRepository.activateFamilyProfile(NuvioProfile(
                    id = "repo-test", userId = "test", profileIndex = 827, name = "Repo fixture",
                    usesPrimaryAddons = true, usesPrimaryPlugins = true,
                ))
            }
            vault.write(slot, JSONObject()
                .put("repositories", JSONArray()
                    .put(JSONObject().put("url", native).put("enabled", true))
                    .put(JSONObject().put("url", stremio).put("enabled", false)))
                .put("localStremio", JSONArray().put(stremio)).toString())
            vault.write("$slot:providers", JSONObject().put("choices", JSONObject()
                .put(native, RepoList.providerChoices(mapOf(RepoList.providerKey("blocked") to false)))).toString())
            PluginRuntime.repositoryText = { address, _ ->
                when {
                    address == native -> """{"name":"Fixture","version":"1","scrapers":[
                      {"id":"allowed","name":"Allowed","version":"1","filename":"allowed.js"},
                      {"id":"blocked","name":"Blocked","version":"1","filename":"blocked.js"}
                    ]}"""
                    address.startsWith("https://fixture.example.org/native/") -> "module.exports.getStreams = async () => [];"
                    else -> error("Unexpected fixture address")
                }
            }
            MobileRepoMigration.importExisting(context)
            assertFalse(AddonRepository.uiState.value.addons.single { it.manifestUrl == stremio }.enabled)
            val rows = PluginRepository.uiState.value.scrapers.filter { it.repositoryUrl == native }
            assertTrue(rows.single { it.id.endsWith(":allowed") }.enabled)
            assertFalse(rows.single { it.id.endsWith(":blocked") }.enabled)
        } finally {
            PluginRuntime.repositoryText = oldTransport
            vault.write(slot, original)
        }
    }
}
