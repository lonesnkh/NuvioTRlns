package org.nuviotrlns.phone

import android.content.Context
import com.nuvio.app.features.plugins.runtime.PluginRuntime
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object MobileFamilyIdentity {
    fun install(context: Context) {
        val vault = LinkVault(context.applicationContext)
        PluginRuntime.familyTmdbId = { id, type, season, episode ->
            withContext(Dispatchers.IO) { resolve(vault, id, type, season, episode) }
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
        val source = id.substringBefore(':') + suffix
        if (!source.startsWith("tt") || !EndpointPolicy.isMediaId(source, suffix.isNotEmpty())) return null

        return runCatching {
            val manifest = EndpointPolicy.https(vault.read())
            val origin = EndpointPolicy.workerOrigin(EndpointPolicy.origin(manifest).toString())
            val addon = EndpointPolicy.familyAddon(origin, manifest.toString()).toString().removeSuffix("/manifest.json")
            val url = URI.create("$addon/identity/$stremioType/$source")
            val result = HttpJson.request(url, null, emptyMap())
            match(source, suffix, result)
        }.getOrNull()
    }

    internal fun match(imdb: String, episodeSuffix: String, result: JSONObject): String? {
        if (result.optString("imdb") != imdb) return null
        val tmdb = result.optString("tmdb")
        if (!tmdb.startsWith("tmdb:") || !tmdb.endsWith(episodeSuffix) ||
            !EndpointPolicy.isMediaId(tmdb, episodeSuffix.isNotEmpty())) return null
        return tmdb.removePrefix("tmdb:").removeSuffix(episodeSuffix)
    }
}
