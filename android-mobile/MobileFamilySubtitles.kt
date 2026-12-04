package org.nuviotrlns.phone

import android.content.Context
import android.net.Uri
import com.nuvio.app.features.player.AddonSubtitle
import com.nuvio.app.features.player.FamilySubtitleDefaults
import com.nuvio.app.features.player.SubtitleRepository
import com.nuvio.app.features.player.SubtitleRequestExtras
import java.io.File
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal object MobileFamilySubtitles {
    private val slots = Semaphore(2)
    @Volatile private var activeCache: File? = null
    private const val MAX_TRACK_BYTES = 2 * 1024 * 1024
    private const val CACHE_LIFETIME_MS = 24 * 60 * 60_000L

    fun activate(context: Context, profileIndex: Int) {
        val vault = LinkVault(context)
        val cache = File(context.cacheDir, "family-vtt/$profileIndex")
        activeCache = cache
        FamilySubtitleDefaults.readPrivateTrack = ::readLocal
        SubtitleRepository.familyTracks = { type, id, extras ->
            withContext(Dispatchers.IO) {
                try {
                    val api = FamilyApi(vault.read())
                    load(api, cache, profileIndex, type, id, extras)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }
    }

    fun lock() {
        SubtitleRepository.familyTracks = null
        activeCache = null
        FamilySubtitleDefaults.readPrivateTrack = null
        SubtitleRepository.clear()
        FamilySubtitleDefaults.delay = 0
    }

    private suspend fun readLocal(url: String, limit: Int): String? = withContext(Dispatchers.IO) {
        if (!url.startsWith("file:")) return@withContext null
        val cache = activeCache?.canonicalFile ?: return@withContext null
        val file = runCatching { File(URI.create(url)).canonicalFile }.getOrNull() ?: return@withContext null
        if (file.parentFile != cache || !file.name.matches(Regex("[a-f0-9]{64}\\.vtt"))) return@withContext null
        check(file.isFile && file.length() in 1..minOf(limit, MAX_TRACK_BYTES).toLong())
        file.readText(Charsets.UTF_8)
    }

    private suspend fun load(
        api: FamilyApi, cache: File, profile: Int, type: String, id: String, extras: SubtitleRequestExtras?,
    ): List<AddonSubtitle> {
        if (type != "movie" && type != "series") return emptyList()
        if (!EndpointPolicy.isMediaId(id, type == "series")) return emptyList()
        val hints = FamilyApi.Stream(URI.create("https://media.invalid/"), "", extras?.filename.orEmpty().take(220),
            extras?.videoHash.orEmpty(), extras?.videoSize ?: 0)
        if (!cache.isDirectory && !cache.mkdirs()) return emptyList()
        val cutoff = System.currentTimeMillis() - CACHE_LIFETIME_MS
        cache.listFiles()?.filter { it.extension == "vtt" && it.lastModified() < cutoff }?.forEach { it.delete() }
        val options = api.subtitleOptions(type, id, hints).distinctBy { it.uri() }.sortedByDescending { it.automatic() }
        return supervisorScope {
            options.map { option ->
                async { slots.withPermit { materialize(cache, profile, option, cutoff) } }
            }.awaitAll().filterNotNull()
        }
    }

    private fun materialize(cache: File, profile: Int, option: FamilyApi.Subtitle, cutoff: Long): AddonSubtitle? {
        // The original players only receive a private local file. The family URL stays in this adapter.
        val identity = MessageDigest.getInstance("SHA-256")
            .digest("$profile:${option.uri()}".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val target = File(cache, "$identity.vtt")
        try {
            if (!target.isFile || target.lastModified() < cutoff) download(option.uri(), cache, target)
        } catch (_: Exception) {
            return null
        }
        val label = option.label().take(120)
        return AddonSubtitle(
            id = "family:$identity", url = Uri.fromFile(target).toString(), language = "tur",
            display = label, addonName = "NuvioTRlns", label = label,
        )
    }

    private fun download(uri: URI, directory: File, target: File) {
        val connection = HttpJson.open(uri)
        val output = File.createTempFile("subtitle-", ".part", directory)
        try {
            connection.connectTimeout = 3_000
            connection.readTimeout = 7_000
            check(connection.responseCode == 200)
            val bytes = connection.inputStream.use { input ->
                val result = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                val deadline = android.os.SystemClock.elapsedRealtime() + 9_000
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(result.size() + count <= MAX_TRACK_BYTES && android.os.SystemClock.elapsedRealtime() <= deadline)
                    result.write(buffer, 0, count)
                }
                result.toByteArray()
            }
            check(bytes.decodeToString(0, minOf(12, bytes.size)).removePrefix("\uFEFF").startsWith("WEBVTT"))
            output.writeBytes(bytes)
            check(output.renameTo(target) || target.isFile)
        } finally {
            connection.disconnect()
            output.delete()
        }
    }
}
