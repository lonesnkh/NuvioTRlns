package org.nuviotrlns.phone

import com.nuvio.app.features.watchprogress.WatchProgressEntry
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object MobileFamilyProgress {
    suspend fun read(profile: FamilySync): List<WatchProgressEntry> = withContext(Dispatchers.IO) {
        val rows = profile.continueRows()
        (0 until rows.length()).mapNotNull { index -> rows.optJSONObject(index)?.let(::entry) }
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
