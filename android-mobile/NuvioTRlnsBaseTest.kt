package com.nuvio.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.addons.AddAddonResult
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.PlatformPlayerSurface
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerStreamsRepository
import com.nuvio.app.features.plugins.AddPluginRepositoryResult
import com.nuvio.app.features.plugins.PluginRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class NuvioTRlnsBaseTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun nativeRepositoryAndPlayerSourcesUseUpstreamContracts() {
        val native = "${fixture.origin}/native/manifest.json"
        val addon = "${fixture.origin}/stremio/manifest.json"
        try {
            val resolved = runBlocking { resolveSources(native, addon) }
            playSources(resolved)
        } finally {
            PlayerStreamsRepository.clearAll()
            AddonRepository.removeAddon(addon)
            PluginRepository.removeRepository(native)
            assertFalse(PluginRepository.uiState.value.repositories.any { it.manifestUrl == native })
            assertFalse(AddonRepository.uiState.value.addons.any { it.manifestUrl == addon })
            fixture.close()
        }
    }

    private suspend fun resolveSources(native: String, addon: String): List<String> =
        kotlinx.coroutines.coroutineScope {
            assertTrue(PluginRepository.addRepository(native) is AddPluginRepositoryResult.Success)
            val scraper = PluginRepository.getEnabledScrapersForType("movie").single { it.repositoryUrl == native }
            PluginRepository.toggleScraper(scraper.id, false)
            assertFalse(PluginRepository.getEnabledScrapersForType("movie").any { it.id == scraper.id })
            PluginRepository.toggleScraper(scraper.id, true)
            assertTrue(PluginRepository.getEnabledScrapersForType("movie").any { it.id == scraper.id })

            val movie = async { PluginRepository.executeScraper(scraper, "tmdb:45745", "movie", null, null).getOrThrow() }
            val series = async { PluginRepository.executeScraper(scraper, "tmdb:104", "tv", 2, 3).getOrThrow() }
            val movieUrl = movie.await().single().url
            val episodeUrl = series.await().single().url
            assertEquals("${fixture.origin}/media/hls/movie.m3u8", movieUrl)
            assertEquals("${fixture.origin}/media/dash/episode.mpd", episodeUrl)

            assertTrue(AddonRepository.addAddon(addon) is AddAddonResult.Success)
            PlayerStreamsRepository.loadSources("series", "tt0000001:2:3", season = 2, episode = 3, forceRefresh = true)
            val addonUrl = "${fixture.origin}/media/hls/addon.m3u8"
            val direct = withTimeout(25_000) {
                PlayerStreamsRepository.sourceState.first { state ->
                    state.allStreams.any { it.url == addonUrl }
                }.allStreams.single { it.url == addonUrl }
            }
            listOf(movieUrl, episodeUrl, requireNotNull(direct.playableDirectUrl))
        }

    private fun playSources(sources: List<String>) {
        var current by mutableStateOf<String?>(null)
        var played = PlayerPlaybackSnapshot()
        var error: String? = null
        compose.setContent {
            NuvioTheme {
                current?.let { url ->
                    key(url) {
                        PlatformPlayerSurface(
                            sourceUrl = url,
                            modifier = Modifier.fillMaxSize(),
                            playbackEngine = AndroidPlaybackEngine.ExoPlayer,
                            onControllerReady = {},
                            onSnapshot = { played = it },
                            onError = { error = it },
                        )
                    }
                }
            }
        }
        for (url in sources) {
            compose.runOnIdle {
                played = PlayerPlaybackSnapshot()
                error = null
                current = url
            }
            compose.waitUntil(25_000) {
                compose.runOnIdle { error != null || played.positionMs >= 1000L && played.videoWidth > 0 }
            }
            compose.runOnIdle { assertEquals("Playback failed for ${url.substringAfterLast('/')}", null, error) }
        }
        compose.runOnIdle { current = null }
    }

    private val fixture = FixtureServer()

    private class FixtureServer : AutoCloseable {
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val origin = "http://127.0.0.1:${server.localPort}"

        init {
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val socket = try { server.accept() } catch (_: java.net.SocketException) { break }
                    socket.use { connection ->
                        connection.soTimeout = 3000
                        val input = connection.getInputStream().bufferedReader()
                        val path = input.readLine()?.split(' ')?.getOrNull(1)
                        while (!input.readLine().isNullOrEmpty()) Unit
                        val body = payload(path)?.toByteArray() ?: media(path)
                        val data = body ?: byteArrayOf()
                        val status = if (body != null) "200 OK" else "404 Not Found"
                        val type = when (path?.substringAfterLast('.')) {
                            "js" -> "application/javascript"
                            "m3u8" -> "application/vnd.apple.mpegurl"
                            "mpd" -> "application/dash+xml"
                            "ts" -> "video/mp2t"
                            "m4s" -> "video/iso.segment"
                            else -> "application/json"
                        }
                        connection.getOutputStream().apply {
                            write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(data)
                            flush()
                        }
                    }
                }
            }
        }

        private fun payload(path: String?): String? = when (path?.replace("%3A", ":", ignoreCase = true)) {
            "/native/manifest.json" -> """{"name":"CI native","version":"1","scrapers":[{"id":"fixture","name":"CI fixture","version":"1","filename":"test.js"}]}"""
            "/native/test.js" -> """
                module.exports.getStreams = async function(id, type, season, episode) {
                  await new Promise(resolve => setTimeout(resolve, 1));
                  const response = await fetch('$origin/lookup/' + [id, type, season, episode].join('/'));
                  return response.ok ? [await response.json()] : [];
                }
            """.trimIndent()
            "/lookup/45745/movie//" -> """{"title":"Film HLS","url":"$origin/media/hls/movie.m3u8"}"""
            "/lookup/104/tv/2/3" -> """{"title":"Episode DASH","url":"$origin/media/dash/episode.mpd"}"""
            "/stremio/manifest.json" -> """{"id":"org.nuviotrlns.ci","name":"CI Stremio","version":"1.0.0","types":["series"],"resources":["stream"],"catalogs":[],"idPrefixes":["tt"]}"""
            "/stremio/stream/series/tt0000001:2:3.json" -> """{"streams":[{"name":"CI HLS","url":"$origin/media/hls/addon.m3u8"}]}"""
            else -> null
        }

        private fun media(path: String?): ByteArray? {
            if (path == null || !Regex("/media/(hls|dash)/[a-zA-Z0-9_.-]+").matches(path)) return null
            val name = path.removePrefix("/media/").replace("hls/addon.m3u8", "hls/movie.m3u8")
            val assets = InstrumentationRegistry.getInstrumentation().context.assets
            return try { assets.open("nuviotrlns-streams/$name").use { it.readBytes() } }
            catch (_: java.io.IOException) { null }
        }

        override fun close() = server.close()
    }
}
