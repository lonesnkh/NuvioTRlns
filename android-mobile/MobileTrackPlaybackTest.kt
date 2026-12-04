@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package org.nuviotrlns.phone

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.autosync.AutoSyncPlayerController
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.PlatformPlayerSurface
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.SubtitleAppearance
import com.nuvio.app.features.player.SubtitleStyleState
import com.nuvio.app.features.player.normalizeLanguageCode
import com.nuvio.app.features.player.resolvePreferredAudioLanguageTargets
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MobileTrackPlaybackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun listsBothAudioTracksAndRendersInternalAndFamilySubtitles() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val video = File(context.cacheDir, "track-acceptance.mkv")
        val familyTrack = File(context.cacheDir, "family-vtt/831/" + "a".repeat(64) + ".vtt")
        instrumentation.context.assets.open("nuviotrlns-tracks/tracks.mkv").use { input ->
            video.outputStream().use(input::copyTo)
        }
        familyTrack.parentFile!!.mkdirs()
        familyTrack.writeText("WEBVTT\n\n00:00:01.000 --> 00:00:08.000\nAile Türkçe altyazı\n")
        var player: PlayerEngineController? = null
        var failure: String? = null
        MobileFamilySubtitles.activate(context, 831)
        try {
            compose.setContent {
                NuvioTheme {
                    PlatformPlayerSurface(
                        sourceUrl = Uri.fromFile(video).toString(),
                        modifier = Modifier.fillMaxSize(),
                        playbackEngine = AndroidPlaybackEngine.ExoPlayer,
                        playWhenReady = false,
                        onControllerReady = {
                            player = it
                            // The original player exposes styled cues to Compose semantics.
                            it.applySubtitleStyle(SubtitleStyleState(
                                fontSizeSp = 28,
                                backgroundColor = Color.Black.copy(alpha = 0.65f),
                                appearance = SubtitleAppearance("serif", 16, true, 80, 3),
                            ))
                        },
                        onSnapshot = {},
                        onError = { failure = it },
                    )
                }
            }
            compose.waitUntil(25_000) {
                compose.runOnIdle { player?.getAudioTracks()?.size == 2 && player?.getSubtitleTracks()?.size == 1 }
            }
            fun activeAudio() = player!!.getAudioTracks().firstOrNull { it.isSelected }?.let { normalizeLanguageCode(it.language) }
            fun setPreferred(preference: String, selected: String) {
                compose.runOnIdle {
                    player!!.applyAudioLanguagePreferences(resolvePreferredAudioLanguageTargets(
                        preferredAudioLanguage = preference, secondaryPreferredAudioLanguage = null,
                        deviceLanguages = listOf("tr"), contentOriginalLanguage = "en",
                    ))
                }
                compose.waitUntil(10_000) { compose.runOnIdle { activeAudio() == selected } }
            }
            compose.runOnIdle {
                assertNull(failure)
                assertEquals(setOf("en", "tr"), player!!.getAudioTracks().map { normalizeLanguageCode(it.language) }.toSet())
            }
            setPreferred("tr", "tr")
            setPreferred("original", "en")
            compose.runOnIdle {
                player!!.selectSubtitleTrack(player!!.getSubtitleTracks().single().index)
                player!!.seekTo(3_000)
                player!!.play()
            }
            fun awaitCaption(label: String) = compose.waitUntil(15_000) {
                compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            awaitCaption("Dahili Türkçe altyazı")
            compose.runOnIdle {
                player!!.seekTo(3_000)
                (player as AutoSyncPlayerController)
                    .setSubtitleUriWithSelectedAutoSync(Uri.fromFile(familyTrack).toString())
            }
            awaitCaption("Aile Türkçe altyazı")
            compose.runOnIdle {
                player!!.pause()
                player!!.setSubtitleDelayMs(10_000)
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Aile Türkçe altyazı", substring = true).fetchSemanticsNodes().isEmpty()
            }
            compose.runOnIdle { player!!.setSubtitleDelayMs(0) }
            awaitCaption("Aile Türkçe altyazı")
        } finally {
            MobileFamilySubtitles.lock()
            familyTrack.delete()
            video.delete()
        }
    }
}
