package com.nuvio.app.features.streams

import com.nuvio.app.features.addons.AddonManifest

object FamilyMediaIds {
    var alternate: (suspend (String, String, Int?, Int?) -> String?)? = null
        internal set
}

internal fun AddonManifest.supportsStreamWithFamilyPair(type: String, id: String): Boolean {
    if (supportsStream(type, id)) return true
    if (FamilyMediaIds.alternate == null) return false
    val prefix = when {
        id.startsWith("tmdb:") -> "tt"
        id.startsWith("tt") -> "tmdb:"
        else -> return false
    }
    return resources.any { resource -> resource.name == "stream" && type in resource.types &&
        resource.idPrefixes.any { prefix.startsWith(it) || it.startsWith(prefix) } }
}
