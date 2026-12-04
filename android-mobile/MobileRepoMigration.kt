package org.nuviotrlns.phone

import android.content.Context
import com.nuvio.app.features.addons.AddAddonResult
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.plugins.AddPluginRepositoryResult
import com.nuvio.app.features.plugins.PluginRepository
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.nuviotrlns.repos.RepoList

object MobileRepoMigration {
    private val migration = Mutex()

    suspend fun importExisting(context: Context) {
        migration.withLock { importPending(context) }
    }

    private suspend fun importPending(context: Context) {
        val vault = LinkVault(context)
        val link = vault.read()
        if (link.isEmpty()) return
        val origin = runCatching { EndpointPolicy.workerOrigin(EndpointPolicy.origin(EndpointPolicy.https(link)).toString()) }
            .getOrNull() ?: return
        val slot = "native-repos:" + UUID.nameUUIDFromBytes(link.toByteArray(Charsets.UTF_8))
        val stored = runCatching { JSONObject(vault.read(slot)) }.getOrNull() ?: return
        val repositories = runCatching { RepoList.parse(stored.getJSONArray("repositories")) }.getOrNull() ?: return
        val stremioUrls = stored.optJSONArray("localStremio")?.let { rows ->
            (0 until rows.length()).map(rows::optString).toSet()
        }.orEmpty()
        val preferences = runCatching { JSONObject(vault.read("$slot:providers")).optJSONObject("choices") }.getOrNull()
        val completed = runCatching { JSONObject(vault.read("$slot:mobile-migration")) }.getOrElse { JSONObject() }

        AddonRepository.initialize()
        PluginRepository.initialize()
        for ((url, enabled) in repositories) {
            if (completed.optString(url) == "done" || RepoList.restricted(url, origin.toString())) continue
            val alreadyInstalled = if (url in stremioUrls) {
                AddonRepository.uiState.value.addons.any { it.manifestUrl == url }
            } else {
                PluginRepository.uiState.value.repositories.any { it.manifestUrl == url }
            }
            if (!alreadyInstalled || completed.optString(url) == "pending") {
                completed.put(url, "pending")
                if (runCatching { vault.write("$slot:mobile-migration", completed.toString()) }.isFailure) return
                val imported = if (url in stremioUrls) copyStremio(url, enabled, alreadyInstalled)
                    else copyNative(url, enabled, preferences?.optJSONArray(url), alreadyInstalled)
                if (!imported) continue
            }
            completed.put(url, "done")
            if (runCatching { vault.write("$slot:mobile-migration", completed.toString()) }.isFailure) return
        }
    }

    private suspend fun copyStremio(url: String, enabled: Boolean, installed: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (!installed && AddonRepository.addAddon(url) !is AddAddonResult.Success) return@withContext false
        AddonRepository.setAddonEnabled(url, enabled)
        true
    }

    private suspend fun copyNative(url: String, enabled: Boolean, encoded: org.json.JSONArray?, installed: Boolean): Boolean {
        val choices = encoded?.let { runCatching { RepoList.providerChoices(it) }.getOrNull() } ?: emptyMap()
        if (!installed && PluginRepository.addRepository(url) !is AddPluginRepositoryResult.Success) return false
        val prefix = url.lowercase() + ":"
        PluginRepository.uiState.value.scrapers.filter { it.repositoryUrl == url }.forEach { scraper ->
            val oldId = scraper.id.removePrefix(prefix)
            PluginRepository.toggleScraper(scraper.id, enabled && (choices[RepoList.providerKey(oldId)] ?: scraper.enabled))
        }
        return true
    }
}
