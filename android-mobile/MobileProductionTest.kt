package org.nuviotrlns.phone

import android.content.ComponentName
import android.content.pm.ServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.plugins.PluginScraper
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
}
