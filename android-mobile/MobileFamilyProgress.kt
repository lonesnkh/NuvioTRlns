package org.nuviotrlns.phone

import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressPlaybackSession
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object MobileFamilyProgress {
    data class Snapshot(val entries: List<WatchProgressEntry> = emptyList(), val revisions: Map<String, Int> = emptyMap())
    private val operations = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun read(profile: FamilySync): Snapshot = withContext(Dispatchers.IO) {
        val rows = profile.continueRows()
        val records = (0 until rows.length()).mapNotNull(rows::optJSONObject)
        Snapshot(records.mapNotNull(::entry), records.associate { it.getString("item_key") to it.getInt("revision") })
    }

    fun activate(profileIndex: Int, profile: FamilySync, snapshot: Snapshot) {
        val writes = Mutex()
        val last = LinkedHashMap<String, Pair<Long, Long>>()
        WatchProgressRepository.familyCheckpoint = { session, playback ->
            if (session.profileId == profileIndex) {
                mediaKey(session)?.let { key ->
                    safeProgress(playback)?.let { value ->
                        operations.launch {
                            writes.withLock {
                                if (last[key] == value) return@withLock
                                // An unknown base can insert a missing profile row. An existing profile row
                                // has a nonnegative revision and the Worker rejects the stale write.
                                val queued = runCatching {
                                    profile.checkpoint(key, snapshot.revisions[key] ?: -1, value.first, value.second, key !in last)
                                }.isSuccess
                                if (queued) {
                                    last[key] = value
                                    if (last.size > 256) last.remove(last.keys.first())
                                    runCatching { profile.flush() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun lock() {
        WatchProgressRepository.familyCheckpoint = null
    }

    private fun mediaKey(session: WatchProgressPlaybackSession): String? {
        val type = session.contentType
        if (type != "movie" && type != "series") return null
        val candidate = session.videoId
        if (EndpointPolicy.isMediaId(candidate, type == "series")) return "$type/$candidate"
        return null
    }

    private fun safeProgress(snapshot: PlayerPlaybackSnapshot): Pair<Long, Long>? {
        val duration = snapshot.durationMs
        val position = snapshot.positionMs
        if (snapshot.isOpening || position <= 0 || duration <= 0 || position > duration) return null
        return position to duration
    }

    private fun entry(row: JSONObject): WatchProgressEntry? {
        val key = row.optString("item_key")
        val mediaType = key.substringBefore('/')
        val id = key.substringAfter('/', "")
        val episode = mediaType == "series"
        if ((!episode && mediaType != "movie") || !EndpointPolicy.isMediaId(id, episode)) return null
        val parent = if (episode) id.substringBeforeLast(':').substringBeforeLast(':') else id
        val seriesParts = id.split(':')
        val progress = row.optJSONObject("value") ?: return null
        val position = progress.optLong("positionMs", -1)
        val duration = progress.optLong("durationMs", 0)
        val updated = runCatching { Instant.parse(row.getString("updated_at")).toEpochMilli() }.getOrNull() ?: return null
        if (position <= 0 || duration < 0 || (duration > 0 && position > duration)) return null
        return WatchProgressEntry(
            contentType = mediaType, parentMetaId = parent, parentMetaType = mediaType,
            videoId = id, title = parent, lastPositionMs = position, durationMs = duration, lastUpdatedEpochMs = updated,
            seasonNumber = if (episode) seriesParts[seriesParts.lastIndex - 1].toInt() else null,
            episodeNumber = if (episode) seriesParts.last().toInt() else null,
        )
    }
}
