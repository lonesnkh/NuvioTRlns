/* NuvioTRlns changes, 2026. SPDX-License-Identifier: GPL-3.0-only */
package com.nuvio.tv.core.family

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamAutoPlayMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.nuviotrlns.repos.RepoList
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object FamilyRepoSync {
    private const val alias = "family-repo-sync"
    private const val slot = "repositorySync"
    private const val interval = 10 * 60_000L

    fun matchesAccount(settings: SharedPreferences, origin: String, account: String): Boolean = runCatching {
        val profile = identity(settings)
        profile.getString("origin") == origin && profile.getString("account") == account
    }.getOrDefault(false)

    suspend fun disconnect(context: Context) {
        val settings = context.getSharedPreferences("family_account", Context.MODE_PRIVATE)
        val manager = dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, FamilyNativePlugins::class.java)
            .pluginManager()
        val owned = settings.all.keys.filter { it.startsWith("managedNativeRepos:") && it.count { ch -> ch == ':' } == 1 }
            .flatMap { settings.getStringSet(it, emptySet()).orEmpty() }.toSet()
        for (repository in manager.repositories.first()) if (repository.url.trimEnd('/') in owned) manager.removeRepository(repository.id)
        val edit = settings.edit().remove(slot)
        settings.all.keys.filter { it.startsWith("managedNativeRepos:") }.forEach { edit.remove(it) }
        edit.apply()
    }

    fun authorize(context: Context, origin: String, session: JSONObject) {
        val settings = context.getSharedPreferences("family_account", Context.MODE_PRIVATE)
        val account = java.util.UUID.fromString(session.getString("account")).toString()
        val refresh = session.getString("refresh")
        require(Regex("[A-Za-z0-9._~-]{8,2048}").matches(refresh))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        val identity = JSONObject().put("origin", origin).put("account", account).put("refresh", refresh)
        val sealed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(cipher.doFinal(identity.toString().toByteArray()), Base64.NO_WRAP)
        check(settings.edit().putString("origin", origin).putString("account", account).putString(slot, sealed).commit())
    }

    private fun identity(settings: SharedPreferences): JSONObject {
        val encrypted = settings.getString(slot, "").orEmpty().split(':', limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, Base64.decode(encrypted[0], Base64.NO_WRAP)))
        return JSONObject(cipher.doFinal(Base64.decode(encrypted[1], Base64.NO_WRAP)).decodeToString())
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(alias)) return store.getKey(alias, null) as SecretKey
        require(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    suspend fun applyRemote(context: Context, manager: PluginManager, player: PlayerSettingsDataStore,
                            settings: SharedPreferences, origin: String) {
        if (!settings.contains(slot)) return
        try {
            val profile = identity(settings)
            if (profile.getString("origin") != origin) return
            val account = profile.getString("account")
            val key = "managedNativeRepos:" + account
            val now = System.currentTimeMillis()
            val next = settings.getLong(key + ":after", 0)
            if (next > now && next - now <= interval) return
            settings.edit().putLong(key + ":after", now + interval).apply()
            val (token, snapshot) = withContext(Dispatchers.IO) {
                val auth = post(origin, "refresh", JSONObject().put("refresh", profile.getString("refresh")), null)
                val session = auth.getJSONObject("sync")
                check(session.getString("account") == account)
                authorize(context, origin, session)
                val token = auth.getString("token")
                check(Regex("[A-Za-z0-9._-]{20,4096}").matches(token))
                token to post(origin, "read", JSONObject().put("scope", "addons").put("item", RepoList.ITEM), token)
                    .getJSONArray("items").optJSONObject(0)
            }
            try { preferences(origin, token, player, settings, account) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
            if (snapshot == null) return
            val revision = snapshot.getInt("revision")
            val expected = RepoList.parse(snapshot.getJSONObject("value").getJSONArray("repositories"))
                .filterKeys { !RepoList.restricted(it, origin) }
            val managed = settings.getStringSet(key, emptySet()).orEmpty().toMutableSet()
            val local = manager.repositories.first().associateBy { it.url.trimEnd('/') }
            if (settings.getInt(key + ":revision", -1) == revision) {
                val updated = expected.toMutableMap()
                for (url in managed) {
                    if (url !in expected) continue
                    val repo = local[url]
                    if (repo == null) updated.remove(url)
                }
                if (updated != expected) {
                    val body = JSONObject().put("scope", "addons").put("item", RepoList.ITEM)
                        .put("base", revision).put("operation", java.util.UUID.randomUUID().toString())
                        .put("value", JSONObject().put("repositories", RepoList.json(updated)))
                    val result = withContext(Dispatchers.IO) { post(origin, "write", body, token) }
                    if (result.optString("status") in setOf("applied", "duplicate")) {
                        managed.retainAll(updated.keys)
                        settings.edit().putInt(key + ":revision", result.getInt("revision"))
                            .putStringSet(key, managed.toSet()).apply()
                    }
                }
                val refreshAfter = settings.getLong(key + ":refresh", 0)
                if (now >= refreshAfter) {
                    for ((url, enabled) in updated) if (enabled && url in managed)
                        local[url]?.let { manager.refreshRepository(it.id) }
                    settings.edit().putLong(key + ":refresh", now + 24 * 60 * 60_000L).apply()
                }
                for ((url, enabled) in updated) if (enabled && url in managed)
                    local[url]?.let { providerChoices(origin, token, manager, settings, url, it.id, false) }
                return
            }
            for (url in managed.toList()) {
                if (url in expected) continue
                local[url]?.let { manager.removeRepository(it.id) }
                managed.remove(url)
                settings.edit().putStringSet(key, managed.toSet()).apply()
            }
            var complete = true
            for ((url, enabled) in expected) {
                val existing = local[url]
                if (existing != null && url !in managed) continue
                if (!enabled && existing == null) continue
                val repository = existing ?: manager.addRepository(url).getOrNull()
                if (repository == null) { complete = false; continue }
                if (enabled && existing != null && manager.refreshRepository(repository.id).isFailure) complete = false
                manager.toggleAllScrapersForRepo(repository.id, enabled)
                if (enabled) providerChoices(origin, token, manager, settings, url, repository.id, true)
                managed.add(url)
                settings.edit().putStringSet(key, managed.toSet()).apply()
            }
            if (complete) settings.edit().putInt(key + ":revision", revision).apply()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { }
    }

    private suspend fun providerChoices(origin: String, token: String, manager: PluginManager, settings: SharedPreferences,
                                        url: String, repositoryId: String, reset: Boolean) {
        try {
            val item = RepoList.providerItem(url)
            val cache = "family:" + item
            val row = withContext(Dispatchers.IO) {
                post(origin, "read", JSONObject().put("scope", "addons").put("item", item), token)
                    .getJSONArray("items").optJSONObject(0)
            }
            val revision = row?.optInt("revision", 0) ?: 0
            val remote = row?.optJSONObject("value")?.optJSONArray("ids")
                ?.let { RepoList.providerChoices(it) }.orEmpty().toMutableMap()
            val scrapers = manager.scrapers.first().filter { it.repositoryId == repositoryId }
                .associateBy { RepoList.providerKey(it.id.removePrefix("$repositoryId:")) }
            val previous = RepoList.providerChoices(JSONArray(settings.getString(cache, "[]") ?: "[]"))
            var nextRevision = revision
            if (!reset && settings.contains("$cache:revision")) {
                val changed = scrapers.filter { (key, scraper) -> previous[key]?.let { it != scraper.enabled } == true }
                if (changed.isNotEmpty()) {
                    remote.putAll(changed.mapValues { it.value.enabled })
                    val write = JSONObject().put("scope", "addons").put("item", item).put("base", revision)
                        .put("operation", java.util.UUID.randomUUID().toString())
                        .put("value", JSONObject().put("ids", RepoList.providerChoices(remote)))
                    val result = withContext(Dispatchers.IO) { post(origin, "write", write, token) }
                    if (result.optString("status") !in setOf("applied", "duplicate")) return
                    nextRevision = result.getInt("revision")
                }
            }
            val current = scrapers.mapValues { (key, scraper) ->
                val enabled = remote[key] ?: if (reset) scraper.manifestEnabled else scraper.enabled
                if (enabled != scraper.enabled) manager.toggleScraper(scraper.id, enabled)
                enabled
            }
            settings.edit().putString(cache, RepoList.providerChoices(current).toString())
                .putInt("$cache:revision", nextRevision).apply()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }
    }

    private suspend fun preferences(origin: String, token: String, player: PlayerSettingsDataStore,
                                    settings: SharedPreferences, account: String) {
        val item = "playback-controls"
        val row = withContext(Dispatchers.IO) {
            post(origin, "read", JSONObject().put("scope", "catalogs").put("item", item), token)
                .getJSONArray("items").optJSONObject(0)
        }
        val revision = row?.getInt("revision") ?: 0
        val ids = row?.getJSONObject("value")?.optJSONArray("ids")
        val remote = (0 until (ids?.length() ?: 0)).mapNotNull { ids?.optString(it) }.toMutableSet()
        val key = "controls:$account"
        val local = player.playerSettings.first()
        var audio = local.preferredAudioLanguage.takeIf { it == "tr" || it == "original" }?.let { "audio-$it" }.orEmpty()
        var source = when (local.streamAutoPlayMode) {
            StreamAutoPlayMode.FIRST_STREAM -> "source-auto"
            StreamAutoPlayMode.MANUAL -> "source-manual"
            else -> ""
        }
        var next = revision
        if (settings.getInt("$key:revision", -1) != revision) {
            remote.firstOrNull { it == "audio-tr" || it == "audio-original" }?.let {
                player.setPreferredAudioLanguage(it.removePrefix("audio-"))
                audio = it
            }
            if (source.isNotEmpty()) remote.firstOrNull { it == "source-auto" || it == "source-manual" }?.let {
                player.setStreamAutoPlayMode(if (it == "source-auto") StreamAutoPlayMode.FIRST_STREAM else StreamAutoPlayMode.MANUAL)
                source = it
            }
        } else {
            val before = remote.toSet()
            if (audio.isNotEmpty() && audio != settings.getString("$key:audio", "")) {
                remote.removeAll(setOf("audio-tr", "audio-original"))
                remote.add(audio)
            }
            if (source.isNotEmpty() && source != settings.getString("$key:source", "")) {
                remote.removeAll(setOf("source-auto", "source-manual"))
                remote.add(source)
            }
            if (before != remote) {
                val body = JSONObject().put("scope", "catalogs").put("item", item).put("base", revision)
                    .put("operation", java.util.UUID.randomUUID().toString())
                    .put("value", JSONObject().put("ids", org.json.JSONArray(remote)))
                val result = withContext(Dispatchers.IO) { post(origin, "write", body, token) }
                if (result.optString("status") !in setOf("applied", "duplicate")) return
                next = result.getInt("revision")
            }
        }
        settings.edit().putInt("$key:revision", next).putString("$key:audio", audio).putString("$key:source", source).apply()
    }

    private fun post(origin: String, route: String, body: JSONObject, token: String?): JSONObject {
        val connection = URL("$origin/family/sync/$route").openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Origin", origin)
            connection.setRequestProperty("Content-Type", "application/json")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            check(connection.responseCode == 200)
            return connection.inputStream.bufferedReader().use {
                val chars = CharArray(8193)
                var used = 0
                while (used < chars.size) {
                    val count = it.read(chars, used, chars.size - used)
                    if (count < 0) break
                    used += count
                }
                check(used < chars.size)
                JSONObject(String(chars, 0, used))
            }
        } finally { connection.disconnect() }
    }
}
