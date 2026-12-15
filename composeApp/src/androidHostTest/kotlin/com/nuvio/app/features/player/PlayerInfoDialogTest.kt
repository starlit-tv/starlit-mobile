package com.nuvio.app.features.player

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.core.ui.NuvioTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w740dp-h360dp-land-xhdpi")
class PlayerInfoDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun landscapeDiagnosticsKeepsCopyAndCloseVisibleWhileScrolling() {
        var closed = false
        compose.setContent {
            NuvioTheme {
                PlaybackDiagnosticsDialog(
                    snapshot = PlayerPlaybackSnapshot(
                        isLoading = false,
                        isPlaying = true,
                        positionMs = 65_000,
                        durationMs = 3_900_000,
                        videoWidth = 1920,
                        videoHeight = 1080,
                    ),
                    onDismiss = { closed = true },
                )
            }
        }
        compose.onNodeWithContentDescription("Close").assertIsDisplayed()
        compose.onNodeWithText("01:05 / 1:05:00").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Only measurements", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Copy sanitized report").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test
    fun localSourceExplainsRestrictionWithoutOfferingDirectCast() {
        var closed = false
        compose.setContent {
            NuvioTheme {
                CastCompatibilityDialog(
                    eligibility = CastCompatibility.PeerToPeerOrLocal,
                    sourceUrl = null,
                    resumePositionMs = 0,
                    onCastStarted = { error("Ineligible media must stay local") },
                    onDisconnect = {},
                    onDismiss = { closed = true },
                )
            }
        }
        compose.onNodeWithText("This is a local file", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Play on TV").assertDoesNotExist()
        compose.onNodeWithText("Local files, P2P", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test
    @Config(qualifiers = "en-w320dp-h640dp-port-xhdpi")
    fun compactReceiverRequiresConsentAndPreventsRepeatedLoads() {
        val consent = CastLoadConsent("https://media.example.com/video.mp4")
        var requests = 0
        compose.setContent {
            NuvioTheme {
                CastReceiverPanel(
                    consent = consent,
                    mimeType = "video/mp4",
                    hasRemoteMedia = true,
                    remotePlaying = false,
                    receiverButton = {},
                    onDisconnect = { consent.updateReceiver(null) },
                    onTogglePlayback = {},
                    onPlay = {
                        check(consent.beginLoad("receiver") != null)
                        requests++
                    },
                )
            }
        }
        val rights = compose.onNodeWithText("This is public", substring = true)
        val play = compose.onNodeWithText("Play on TV")
        rights.assertIsNotEnabled()
        play.assertDoesNotExist()
        compose.runOnIdle { consent.updateReceiver("receiver") }
        play.assertIsNotEnabled()
        rights.performClick().assertIsOn()
        play.assertIsEnabled().performClick()
        play.assertIsNotEnabled()
        rights.assertIsNotEnabled()
        compose.onNodeWithText("Disconnect receiver").assertIsDisplayed().performClick()
        rights.assertIsOff()
        play.assertDoesNotExist()
        compose.runOnIdle { assertTrue(requests == 1) }
    }
}
