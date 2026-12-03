package app.kitna

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.kitna.core.Group
import app.kitna.core.Person
import app.kitna.ui.GroupMemberReviewScreen
import org.junit.Assert.*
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
class GroupMemberReviewRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val group = Group("home", "Home", listOf("self"))

    @Test fun sharedReviewShowsInvitationAndNameOnlyOutcomesBeforeExplicitConfirmation() {
        var confirmed = 0
        val busy = mutableStateOf(false)
        compose.setContent { MaterialTheme {
            GroupMemberReviewScreen(group, listOf(Person("sam", "Sam", "sam@example.com"), Person("guest", "Guest")), setOf("self"), emptySet(), shared = true, shareOnConfirmation = false,
                busy = busy.value, error = null, canConfirm = true, onBack = {}, onConfirm = { confirmed++; busy.value = true })
        } }
        compose.onNodeWithText("Review members").assertIsDisplayed()
        compose.onNodeWithText("sam@example.com").assertIsDisplayed()
        compose.onNodeWithText("Invitation in Kitna after confirmation").assertIsDisplayed()
        compose.onNodeWithText("Without email").assertIsDisplayed()
        compose.onNodeWithText("Track expenses without an account").assertIsDisplayed()
        assertEquals(0, confirmed)
        compose.onNodeWithText("Add & invite").performClick()
        assertEquals(1, confirmed)
        compose.onNodeWithText("Confirming…").assertIsNotEnabled()
        compose.onNodeWithText("Edit selection").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Back").assertIsNotEnabled()
    }

    @Test fun targetedInvitationToExistingMemberDoesNotClaimToAddAnotherMember() {
        compose.setContent { MaterialTheme {
            GroupMemberReviewScreen(group.copy(members = listOf("self", "sam")), listOf(Person("sam", "Sam", "sam@example.com")), setOf("self", "sam"), setOf("sam"), shared = true, shareOnConfirmation = false,
                busy = false, error = "Please sync before inviting.", canConfirm = true, onBack = {}, onConfirm = {})
        } }
        compose.onNodeWithText("1 selected · 0 to add").assertIsDisplayed()
        compose.onNodeWithText("Confirm invitations").assertIsEnabled()
        compose.onNodeWithText("Please sync before inviting.").performScrollTo().assertIsDisplayed()
    }
}
