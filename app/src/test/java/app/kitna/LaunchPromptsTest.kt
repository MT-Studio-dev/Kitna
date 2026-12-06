package app.kitna

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import app.kitna.data.*
import app.kitna.ui.AppLaunchPrompts
import app.kitna.ui.AppUpdatesScreen
import app.kitna.ui.MangaTheme
import kotlinx.coroutines.*
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class LaunchPromptsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun failedCheckClearsPreviousNotesAndProvidesTheOfficialDownloadPage() {
        var offline = false
        var opened: String? = null
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val updates = AppUpdates(compose.activity, scope, AppUpdateMetadataSource {
            if (offline) throw java.io.IOException("Offline")
            "[${cachedUpdateRelease.replace("0.0.0", "99.0.0")}]"
        })
        try {
            updates.check()
            assertEquals(UpdatePhase.AVAILABLE, updates.state.phase)
            offline = true
            compose.setContent {
                CompositionLocalProvider(LocalUriHandler provides object : UriHandler {
                    override fun openUri(uri: String) { opened = uri }
                }) { MangaTheme(false) { AppUpdatesScreen(updates) {} } }
            }
            compose.onNodeWithText("Couldn't check for updates").assertIsDisplayed()
            compose.onNodeWithText("What's new").assertDoesNotExist()
            compose.onNodeWithText("Open GitHub releases").performScrollTo().performClick()
            compose.runOnIdle {
                assertNull(updates.state.release)
                assertEquals("https://github.com/MT-Studio-dev/Kitna/releases", opened)
            }
        } finally { scope.cancel() }
    }

    @Test fun aNewUpdateIsShownFirstAndAnEventCanBeReadAndAcknowledged() {
        val context = compose.activity
        for (name in listOf("app_updates", "announcements")) context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        val (updates, announcements) = runBlocking {
            val updates = AppUpdates(context, this, AppUpdateMetadataSource { "[${cachedUpdateRelease.replace("0.0.0", "99.0.0")}]" })
            val announcements = AppAnnouncements(context, this, { """{"id":"event","title":"Weekend meetup","message":"Friday at six.","expiresAt":4102444800}""" })
            updates.initialize()
            announcements.onOpen()
            updates to announcements
        }
        compose.setContent { MangaTheme(false) { AppLaunchPrompts(updates, announcements) {} } }
        compose.onNodeWithText("Kitna 99.0.0 is available").assertIsDisplayed()
        compose.onNodeWithText("Weekend meetup").assertDoesNotExist()
        compose.onNodeWithText("Later").performClick()
        compose.onNodeWithText("Weekend meetup").assertIsDisplayed()
        compose.onNodeWithText("Friday at six.").assertIsDisplayed()
        compose.onNodeWithText("Got it").performClick()
        compose.onNodeWithText("Weekend meetup").assertDoesNotExist()
        compose.runOnIdle { assertNull(announcements.current) }
    }
}
