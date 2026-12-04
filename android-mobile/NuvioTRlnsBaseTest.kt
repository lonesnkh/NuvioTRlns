package com.nuvio.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nuvio.app.features.addons.AddAddonResult
import com.nuvio.app.features.addons.AddonRepository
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
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class NuvioTRlnsBaseTest {
    @Test fun nativeRepositoryAndPlayerSourcesUseUpstreamContracts() = runBlocking {
        val native = "${fixture.origin}/native/manifest.json"
        val addon = "${fixture.origin}/stremio/manifest.json"
        try {
            assertTrue(PluginRepository.addRepository(native) is AddPluginRepositoryResult.Success)
            val scraper = PluginRepository.getEnabledScrapersForType("movie").single { it.repositoryUrl == native }
            PluginRepository.toggleScraper(scraper.id, false)
            assertFalse(PluginRepository.getEnabledScrapersForType("movie").any { it.id == scraper.id })
            PluginRepository.toggleScraper(scraper.id, true)
            assertTrue(PluginRepository.getEnabledScrapersForType("movie").any { it.id == scraper.id })

            val movie = async { PluginRepository.executeScraper(scraper, "tmdb:45745", "movie", null, null).getOrThrow() }
            val series = async { PluginRepository.executeScraper(scraper, "tmdb:104", "tv", 2, 3).getOrThrow() }
            assertEquals("${fixture.origin}/media/movie.m3u8", movie.await().single().url)
            assertEquals("${fixture.origin}/media/episode.mpd", series.await().single().url)

            assertTrue(AddonRepository.addAddon(addon) is AddAddonResult.Success)
            PlayerStreamsRepository.loadSources("series", "tt0000001:2:3", season = 2, episode = 3, forceRefresh = true)
            val direct = withTimeout(25_000) {
                PlayerStreamsRepository.sourceState.first { state ->
                    state.allStreams.any { it.url == "${fixture.origin}/media/addon.m3u8" }
                }.allStreams.single { it.url == "${fixture.origin}/media/addon.m3u8" }
            }
            assertEquals("${fixture.origin}/media/addon.m3u8", direct.playableDirectUrl)
        } finally {
            PlayerStreamsRepository.clearAll()
            AddonRepository.removeAddon(addon)
            PluginRepository.removeRepository(native)
            assertFalse(PluginRepository.uiState.value.repositories.any { it.manifestUrl == native })
            assertFalse(AddonRepository.uiState.value.addons.any { it.manifestUrl == addon })
            fixture.close()
        }
    }

    // This test-owned server advertises protocol fixture URLs only. The upstream
    // SubtitlePlaybackTest exercises the actual ExoPlayer and MPV surfaces separately.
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
                        val body = payload(path)
                        val data = (body ?: "").toByteArray()
                        val status = if (body != null) "200 OK" else "404 Not Found"
                        val type = if (path?.endsWith(".js") == true) "application/javascript" else "application/json"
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
            "/lookup/45745/movie//" -> """{"title":"Film HLS","url":"$origin/media/movie.m3u8"}"""
            "/lookup/104/tv/2/3" -> """{"title":"Episode DASH","url":"$origin/media/episode.mpd"}"""
            "/stremio/manifest.json" -> """{"id":"org.nuviotrlns.ci","name":"CI Stremio","version":"1.0.0","types":["series"],"resources":["stream"],"catalogs":[],"idPrefixes":["tt"]}"""
            "/stremio/stream/series/tt0000001:2:3.json" -> """{"streams":[{"name":"CI HLS","url":"$origin/media/addon.m3u8"}]}"""
            else -> null
        }

        override fun close() = server.close()
    }
}
