package org.nuviotrlns.phone

import android.content.Context
import com.nuvio.app.features.autosync.AutoSyncPreferencesRepository
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.player.AudioLanguageOption
import com.nuvio.app.features.player.FamilySubtitleDefaults
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamAutoPlayMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object MobileFamilyProfileData {
    const val FAVORITES = "family-favorites"
    const val WATCHLIST = "family-watchlist"
    data class Snapshot(
        val favorites: List<String>?,
        val watchlist: List<String>?,
        val playback: FamilySync.PlaybackPreferences?,
    )

    suspend fun read(profile: FamilySync): Snapshot = withContext(Dispatchers.IO) {
        supervisorScope {
            val favorites = async { available { profile.favoritesForMigration() } }
            val watchlist = async { available { profile.collection(false) } }
            val playback = async { available { profile.playbackPreferences() } }
            Snapshot(favorites.await(), watchlist.await(), playback.await())
        }
    }

    fun apply(context: Context, index: Int, data: Snapshot, legacyArchive: Boolean = false) {
        val vault = LinkVault(context)
        val slot = "mobile-profile-import/$index"
        val imported = available { JSONObject(vault.read(slot)) } ?: JSONObject()
        importGroup(data.favorites, FAVORITES, imported)
        importGroup(data.watchlist, WATCHLIST, imported)
        val first = !imported.optBoolean("localDefaults")
        val previous = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE).takeIf { first && legacyArchive }
        val playback = data.playback?.takeIf { it.revision() > imported.optInt("playback", -1) }
        if (first || playback != null) {
            val audio = playback?.audio().orEmpty().ifEmpty {
                if (!first) "" else if (previous?.getBoolean("originalAudio", false) == true) "audio-original" else "audio-tr"
            }
            when (audio) {
                "audio-tr" -> PlayerSettingsRepository.setPreferredAudioLanguage("tr")
                "audio-original" -> PlayerSettingsRepository.setPreferredAudioLanguage(AudioLanguageOption.ORIGINAL)
            }
            val source = playback?.selection().orEmpty().ifEmpty {
                if (!first) "" else if (previous?.getBoolean("autoSource", true) == false) "source-manual" else "source-auto"
            }
            when (source) {
                "source-auto" -> PlayerSettingsRepository.setStreamAutoPlayMode(StreamAutoPlayMode.FIRST_STREAM)
                "source-manual" -> PlayerSettingsRepository.setStreamAutoPlayMode(StreamAutoPlayMode.MANUAL)
            }
            if (first) PlayerSettingsRepository.setPreferredSubtitleLanguage("tr")
            (playback?.autoSync() ?: previous?.getBoolean("autoSync", true))
                ?.let(AutoSyncPreferencesRepository::setPreferredSubtitleAutoSyncOnStart)
            (playback?.delay() ?: previous?.getInt("subtitleDelayMs", 0))?.let { imported.put("delay", it) }
            playback?.let { imported.put("playback", it.revision()) }
            imported.put("localDefaults", true)
        }
        FamilySubtitleDefaults.delay = imported.optInt("delay")
        vault.write(slot, imported.toString())
    }

    suspend fun enrichTitles(context: Context, index: Int, data: Snapshot) {
        val api = available { FamilyApi(LinkVault(context).read()) } ?: return
        val keys = (data.favorites.orEmpty() + data.watchlist.orEmpty()).distinct()
        val pending = keys.mapNotNull { key ->
            val id = key.substringAfter('/', "")
            LibraryRepository.savedItem(id)?.takeIf { it.name == id && it.type == key.substringBefore('/') }
        }.take(12)
        for (item in pending) {
            val meta = withContext(Dispatchers.IO) { available { api.detail(item.type, item.id) } } ?: continue
            if (ProfileRepository.activeProfileId != index) return
            val current = LibraryRepository.savedItem(item.id)?.takeIf { it.name == item.id && it.type == item.type } ?: continue
            val title = meta.optString("name").trim().takeIf(String::isNotEmpty) ?: continue
            LibraryRepository.save(current.copy(name = title, description = meta.optString("description").takeIf(String::isNotBlank)))
        }
    }

    private fun importGroup(keys: List<String>?, group: String, imported: JSONObject) {
        keys?.forEach { key ->
            val type = key.substringBefore('/')
            val id = key.substringAfter('/', "")
            if (type !in setOf("movie", "series") || !EndpointPolicy.isMediaId(id, false)) return@forEach
            val marker = "$group/$key"
            if (imported.optBoolean(marker)) return@forEach
            val previous = LibraryRepository.savedItem(id)?.takeIf { it.type == type }
            LibraryRepository.save(previous?.copy(listKeys = previous.listKeys + group) ?: LibraryItem(
                id = id, type = type, name = id, savedAtEpochMs = 0, listKeys = setOf(group),
            ))
            imported.put(marker, true)
        }
    }

    private inline fun <T> available(read: () -> T): T? = try {
        read()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }
}
