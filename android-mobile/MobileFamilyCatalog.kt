package org.nuviotrlns.phone

import android.content.Context
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.FamilyAddonTransport
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal object MobileFamilyCatalog {
    fun activate(context: Context) {
        val vault = LinkVault(context)
        val api = FamilyApi(vault.read())
        FamilyAddonTransport.load = { url ->
            withContext(Dispatchers.IO) {
                try {
                    response(api, url)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    throw IOException("Aile kataloğu yüklenemedi.")
                }
            }
        }
        AddonRepository.setFamilyAddonActive(true)
    }

    fun lock() {
        FamilyAddonTransport.load = null
        AddonRepository.setFamilyAddonActive(false)
    }

    private val resourcePath = Regex(
        "/(catalog|meta|stream)/(movie|series)/([a-zA-Z0-9_:%-]{1,95})(?:/([^/]{1,850}))?\\.json",
    )

    internal fun path(url: String): String {
        val request = URI.create(url)
        require(request.scheme == "https" && request.rawAuthority == FamilyAddonTransport.HOST &&
            request.rawQuery == null && request.rawFragment == null)
        val path = request.rawPath
        if (path == "/manifest.json") return path
        val match = requireNotNull(resourcePath.matchEntire(path))
        val (resource, type, encodedId, extra) = match.destructured
        val id = URLDecoder.decode(encodedId, Charsets.UTF_8.name())
        if (resource == "catalog") {
            require(id == FamilyApi.APPROVED || id == FamilyApi.DISCOVERY)
            require(extra.isEmpty() || extra.split('&').all {
                it.matches(Regex("(?:search|genre|skip)=[a-zA-Z0-9_%.~+!-]+"))
            })
        } else {
            require(extra.isEmpty() && EndpointPolicy.isMediaId(id, resource == "stream" && type == "series"))
        }
        return path
    }

    internal fun manifest(raw: JSONObject): String {
        require(raw.optString("id") == "org.nuviotrlns.family")
        val copy = JSONObject(raw.toString())
        val resources = raw.optJSONArray("resources") ?: return copy.toString()
        val allowed = JSONArray()
        for (i in 0 until resources.length()) {
            val entry = resources.get(i)
            // The family subtitle adapter keeps the private file URLs out of Nuvio.
            if (entry != "subtitles" && (entry as? JSONObject)?.optString("name") != "subtitles") allowed.put(entry)
        }
        return copy.put("resources", allowed).toString()
    }

    private fun response(api: FamilyApi, url: String): String {
        val path = path(url)
        if (path == "/manifest.json") return manifest(api.manifest())
        val base = api.link().removeSuffix("/manifest.json")
        return HttpJson.request(URI.create(base + path), null, emptyMap()).toString()
    }
}
