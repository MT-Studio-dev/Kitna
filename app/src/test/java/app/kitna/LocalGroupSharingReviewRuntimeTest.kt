package app.kitna

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.kitna.core.Group
import app.kitna.ui.LocalGroupSharingReview
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalGroupSharingReviewRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun localLedgerPublishingNeedsAnExplicitReviewedDecision() {
        var shares = 0
        var keeps = 0
        compose.setContent { MaterialTheme { LocalGroupSharingReview(Group("home", "Home", listOf("self")), false, { keeps++ }, { shares++ }) } }
        compose.onNodeWithText("Share Home?").assertIsDisplayed()
        compose.onNodeWithText("This uploads the group's expenses, repayments, comments, receipt photos and members to Kitna. People who join can see the group's shared records.").assertExists()
        assertEquals(0, shares)
        compose.onNodeWithText("Keep local").performClick()
        assertEquals(1, keeps)
        assertEquals(0, shares)
        compose.onNodeWithText("Share group & prepare link").performClick()
        assertEquals(1, shares)
    }

    @Test fun anUnavailableGroupCannotBePublishedFromAnOpenReview() {
        compose.setContent { MaterialTheme { LocalGroupSharingReview(Group("home", "Home", listOf("self"), deleted = true), false, {}, {}) } }
        compose.onNodeWithText("Share group & prepare link").assertIsNotEnabled()
        compose.onNodeWithText("Keep local").assertIsEnabled()
    }
}
