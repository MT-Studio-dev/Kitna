package app.kitna

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.kitna.ui.HelpScreen
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class PrivacyHelpRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun privacyAndDeletionOpenPublicResourcesWithoutAccountOrFinancialData() {
        compose.setContent { MaterialTheme { HelpScreen(onBack = {}) } }
        for ((label, path) in listOf("Privacy policy" to "privacy", "Request account deletion" to "delete-account")) {
            compose.onNodeWithText(label).performScrollTo().performClick()
            val intent = shadowOf(compose.activity).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals("https://mt-studio-dev.github.io/$path/", intent.dataString)
            assertTrue(intent.extras == null || intent.extras!!.isEmpty)
        }
    }

    @Test fun deletionOnlyComposesAnEmailForUserReviewAndNeverAttachesRecords() {
        compose.setContent { MaterialTheme { HelpScreen(onBack = {}) } }
        compose.onNodeWithText("Compose deletion request email").performScrollTo().performClick()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_SENDTO, intent.action)
        assertEquals("mailto", intent.data!!.scheme)
        assertEquals("official.mtstudio.dev@gmail.com", intent.data!!.schemeSpecificPart.substringBefore('?'))
        val request = intent.dataString!!
        assertTrue(request.contains("Kitna%20account%20deletion%20request"))
        assertFalse(intent.hasExtra(Intent.EXTRA_STREAM))
        assertFalse(request.contains("access_token"))
        assertFalse(request.contains("sb_publishable_"))
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }
}
