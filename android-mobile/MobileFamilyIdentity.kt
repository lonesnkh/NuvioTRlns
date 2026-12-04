package org.nuviotrlns.phone

import android.content.Context
import com.nuvio.app.features.plugins.runtime.PluginRuntime
import com.nuvio.app.features.streams.FamilyMediaIds
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object MobileFamilyIdentity {
    fun install(context: Context) {
        val vault = LinkVault(context.applicationContext)
        FamilyMediaIds.alternate = { id, type, season, episode ->
            withContext(Dispatchers.IO) { resolve(vault, id, type, season, episode) }
        }
        PluginRuntime.familyTmdbId = { id, type, season, episode ->
            if (!id.startsWith("tt")) null else FamilyMediaIds.alternate?.invoke(id, type, season, episode)
                ?.removePrefix("tmdb:")?.substringBefore(':')
        }
    }

    private fun resolve(vault: LinkVault, id: String, type: String, season: Int?, episode: Int?): String? {
        val stremioType = when (type.lowercase()) {
            "movie" -> "movie"
            "tv", "series", "show" -> "series"
            else -> return null
        }
        val suffix = if (stremioType == "series") {
            if (season == null || season < 0 || episode == null || episode < 1) return null
            ":$season:$episode"
        } else ""
        val base = if (id.startsWith("tmdb:")) "tmdb:" + id.removePrefix("tmdb:").substringBefore(':') else id.substringBefore(':')
        val source = base + suffix
        if (!EndpointPolicy.isMediaId(source, suffix.isNotEmpty())) return null
        if (id != base && id != source) return null

        return runCatching {
            val manifest = EndpointPolicy.https(vault.read())
            val origin = EndpointPolicy.workerOrigin(EndpointPolicy.origin(manifest).toString())
            val addon = EndpointPolicy.familyAddon(origin, manifest.toString()).toString().removeSuffix("/manifest.json")
            val pathId = URLEncoder.encode(source, Charsets.UTF_8.name())
            val url = URI.create("$addon/identity/$stremioType/$pathId.json")
            val result = HttpJson.request(url, null, emptyMap())
            match(source, suffix, result)
        }.getOrNull()
    }

    private fun match(source: String, episodeSuffix: String, result: JSONObject): String? {
        val isTmdb = source.startsWith("tmdb:")
        if (result.optString(if (isTmdb) "tmdb" else "imdb") != source) return null
        val alternate = result.optString(if (isTmdb) "imdb" else "tmdb")
        if (alternate.startsWith("tmdb:") == isTmdb || !alternate.endsWith(episodeSuffix) ||
            !EndpointPolicy.isMediaId(alternate, episodeSuffix.isNotEmpty())) return null
        return alternate
    }
}
