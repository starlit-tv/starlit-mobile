package com.nuvio.app.features.library

import android.app.Application
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.poster.CustomPosterUrlStorage
import com.nuvio.app.core.storage.PlatformLocalAccountDataCleaner
import com.nuvio.app.core.sync.SyncClientIdentityStorage
import com.nuvio.app.core.ui.CardDepthStyleStorage
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.PosterCardStyleStorage
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.debrid.DebridSettingsStorage
import com.nuvio.app.features.downloads.DownloadsStorage
import com.nuvio.app.features.mdblist.MdbListSettingsStorage
import com.nuvio.app.features.mdblist.PlatformMdbListSyncStorage
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.ProfileStorage
import com.nuvio.app.features.settings.ThemeSettingsStorage
import com.nuvio.app.features.simkl.SimklAuthStorage
import com.nuvio.app.features.simkl.SimklSyncStorage
import com.nuvio.app.features.trakt.TraktAuthStorage
import com.nuvio.app.features.trakt.TraktLibraryStorage
import com.nuvio.app.features.trakt.TraktSettingsStorage
import com.nuvio.app.features.watched.WatchedStorage
import com.nuvio.app.features.watchlater.LibraryView
import com.nuvio.app.features.watchlater.LibraryViewSwitcher
import com.nuvio.app.features.watchlater.WatchLaterRepository
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class LibraryScreenAndroidTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val seededItems = listOf(
        LibraryItem(
            id = "tt1000001",
            type = "movie",
            name = "Signal Movie",
            genres = listOf("Action"),
            releaseInfo = "2024",
            savedAtEpochMs = 2_000L,
        ),
        LibraryItem(
            id = "tt1000002",
            type = "series",
            name = "Beacon Series",
            genres = listOf("Drama"),
            releaseInfo = "2023",
            savedAtEpochMs = 1_000L,
        ),
    )

    @Before
    fun setUp() {
        runCatching { ThemeSettingsStorage.initialize(context) }
        runCatching { SyncClientIdentityStorage.initialize(context) }
        runCatching { AddonStorage.initialize(context) }
        runCatching { AuthStorage.initialize(context) }
        runCatching { ServerConfigurationStorage.initialize(context) }
        runCatching { ProfileStorage.initialize(context) }
        runCatching { LibraryStorage.initialize(context) }
        runCatching { LibraryDisplaySettingsStorage.initialize(context) }
        runCatching { WatchedStorage.initialize(context) }
        runCatching { PosterCardStyleStorage.initialize(context) }
        runCatching { CustomPosterUrlStorage.initialize(context) }
        runCatching { CardDepthStyleStorage.initialize(context) }
        runCatching { DebridSettingsStorage.initialize(context) }
        runCatching { MdbListSettingsStorage.initialize(context) }
        runCatching { PlatformMdbListSyncStorage.initialize(context) }
        runCatching { TraktAuthStorage.initialize(context) }
        runCatching { TraktLibraryStorage.initialize(context) }
        runCatching { TraktSettingsStorage.initialize(context) }
        runCatching { SimklAuthStorage.initialize(context) }
        runCatching { SimklSyncStorage.initialize(context) }
        runCatching { DownloadsStorage.initialize(context) }
        runCatching { PlatformLocalAccountDataCleaner.initialize(context) }

        clearLibraryState()
        val payload = Json.encodeToString(StoredLibraryPayload(items = seededItems))
        LibraryStorage.savePayload(ProfileRepository.activeProfileId, payload)
    }

    @After
    fun tearDown() {
        clearLibraryState()
    }

    private fun clearLibraryState() {
        LibraryRepository.clearLocalState()
        LibraryDisplaySettingsRepository.clearLocalState()
        WatchLaterRepository.clearLocalState()
        LibraryStorage.savePayload(ProfileRepository.activeProfileId, "")
        LibraryDisplaySettingsStorage.savePayload("")
    }

    private fun renderLibrary() {
        compose.setContent {
            NuvioTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.background)) {
                    LibraryScreen(
                        onCalendarClick = {},
                        onDownloadsClick = {},
                        headerAccessory = {
                            LibraryViewSwitcher(
                                selected = LibraryView.Library,
                                onSelect = {},
                            )
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun openingLibraryInVerticalGridLayoutDoesNotCrashAndShowsFacetFilters() {
        LibraryDisplaySettingsRepository.setLayoutMode(LibraryLayoutMode.VERTICAL)

        renderLibrary()

        compose.onNodeWithText("Signal Movie").assertIsDisplayed()
        compose.onNodeWithText("Beacon Series").assertIsDisplayed()
        compose.onNodeWithText("All types").assertIsDisplayed()
        compose.onNodeWithText("Recently added").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("All").fetchSemanticsNodes().isNotEmpty())

        compose.onAllNodesWithText("All")[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Genre").assertIsDisplayed()
        compose.onNodeWithText("Action (1)").assertIsDisplayed()
    }

    @Test
    fun togglingBetweenHorizontalAndVerticalLayoutsDoesNotCrash() {
        LibraryDisplaySettingsRepository.setLayoutMode(LibraryLayoutMode.HORIZONTAL)

        renderLibrary()

        compose.onAllNodesWithText("Signal Movie")[0].assertIsDisplayed()
        compose.onNodeWithContentDescription("Show vertical grid").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("All types").assertIsDisplayed()
        compose.onNodeWithText("Signal Movie").assertIsDisplayed()
        compose.onNodeWithContentDescription("Show horizontal shelves").performClick()
        compose.waitForIdle()

        compose.onAllNodesWithText("Signal Movie")[0].assertIsDisplayed()
    }

    @Test
    fun switchingBetweenSavedAndCloudTabsInVerticalLayoutDoesNotCrash() {
        LibraryDisplaySettingsRepository.setLayoutMode(LibraryLayoutMode.VERTICAL)

        renderLibrary()

        compose.onNodeWithText("Signal Movie").assertIsDisplayed()
        compose.onNodeWithText("Cloud files").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Saved").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Signal Movie").assertIsDisplayed()
        compose.onNodeWithText("All types").assertIsDisplayed()
    }
}
