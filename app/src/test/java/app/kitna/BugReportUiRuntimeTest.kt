package app.kitna

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.kitna.data.BugReportDraft
import app.kitna.ui.BugReportSheet
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BugReportUiRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun reportRequiresDescriptionAndUserCanRemoveScreenshotAndReviewLogs() {
        val screenshot = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val draft = BugReportDraft(screenshot, "2026-12-02T11:00:00Z", "event=app_resumed")
        compose.setContent { MaterialTheme { BugReportSheet(draft) {} } }
        compose.onNodeWithText("Share report").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("What happened?").performScrollTo().performTextInput("Save does not finish")
        compose.onNodeWithText("Include screenshot").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Screenshot to include in bug report").assertDoesNotExist()
        compose.onNodeWithText("Review diagnostics").performScrollTo().performClick()
        compose.onNodeWithText("event=app_resumed").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Share report").performScrollTo().assertIsEnabled()
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }

    @Test fun cancelDoesNotLaunchAnotherAppOrShareAnything() {
        val visible = mutableStateOf(true)
        compose.setContent { MaterialTheme { if (visible.value) BugReportSheet(BugReportDraft(null, "2026-12-02T11:00:00Z", "")) { visible.value = false } } }
        compose.onNodeWithText("Cancel").performScrollTo().performClick()
        compose.onNodeWithText("Report a bug").assertDoesNotExist()
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }
}
