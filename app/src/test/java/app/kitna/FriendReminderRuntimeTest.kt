package app.kitna

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.kitna.core.*
import app.kitna.ui.FriendReminderPreview
import app.kitna.ui.friendReminderDraft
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class FriendReminderRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val first = Group("first", "Private group name", listOf("self", "alex", "sam"), simplifyDebts = false)
    private val second = first.copy(id = "second", name = "Another private group")
    private fun bill(id: String, group: Group, payer: String, total: Long) = Expense(id, group.id, "Private bill", total,
        mapOf(payer to total), mapOf("self" to total / 2, "alex" to total / 2))
    private fun book(opposing: Boolean = false) = Book(
        people = listOf(Person("self", "You"), Person("alex", "Alex", email = "private@example.test"), Person("sam", "Sam")),
        groups = listOf(first, second),
        expenses = listOf(bill("one", first, "self", 20000L)) + if (opposing) listOf(bill("two", second, "alex", 8000L)) else emptyList()
    )

    @Test fun reminderUsesPositiveNetAndExplainsOpposingLedgersWithoutLeakingGroupDetails() {
        val current = book(opposing = true)
        val draft = checkNotNull(friendReminderDraft(current, "alex"))
        assertEquals(6000L, draft.amount)
        assertEquals(10000L, draft.owedToYou)
        assertEquals(4000L, draft.owedByYou)
        assertTrue(draft.message.contains("₹100.00 you owe me and ₹40.00 I owe you"))
        assertTrue(draft.message.contains("net balance is ₹60.00"))
        assertFalse(draft.message.contains("Private group"))
        assertFalse(draft.message.contains("Sam"))
        assertFalse(draft.message.contains("private@example.test"))
        assertNull(friendReminderDraft(current, "self"))
        assertNull(friendReminderDraft(current, "missing"))
        assertNull(friendReminderDraft(current.copy(groups = current.groups.map { it.copy(deleted = true) }), "alex"))
        assertNull(friendReminderDraft(current.copy(expenses = emptyList()), "alex"))
        assertNull(friendReminderDraft(current.copy(expenses = listOf(bill("reverse", first, "alex", 20000L))), "alex"))
        val zero = current.copy(expenses = listOf(bill("one", first, "self", 20000L), bill("two", second, "alex", 20000L)))
        assertNull(friendReminderDraft(zero, "alex"))
    }

    @Test fun previewWaitsForExplicitCopyOrShareAndUsesUnaddressedAndroidChooser() {
        val current = book()
        val draft = checkNotNull(friendReminderDraft(current, "alex"))
        compose.setContent { MaterialTheme { FriendReminderPreview(current, "alex") {} } }
        compose.onNodeWithText("Recipient: Alex").assertIsDisplayed()
        compose.onNodeWithText("Amount owed to you: ₹100.00").assertIsDisplayed()
        assertNull(shadowOf(compose.activity).nextStartedActivity)
        compose.onNodeWithText("Copy reminder").performScrollTo().performClick()
        compose.onNodeWithText("Reminder copied").assertExists()
        val clipboard = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(draft.message, clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertNull(shadowOf(compose.activity).nextStartedActivity)
        compose.onNodeWithText("Share reminder").performClick()
        val chooser = checkNotNull(shadowOf(compose.activity).nextStartedActivity)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION") val target = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, target.action)
        assertEquals("text/plain", target.type)
        assertEquals(draft.message, target.getStringExtra(Intent.EXTRA_TEXT))
        assertFalse(target.hasExtra(Intent.EXTRA_EMAIL))
        assertFalse(target.hasExtra(Intent.EXTRA_STREAM))
        assertNull(target.component)
        assertNull(target.`package`)
        assertEquals(book(), current)
    }

    @Test fun settlingWhilePreviewIsOpenRemovesShareAndCopyActions() {
        val state = mutableStateOf(book())
        compose.setContent { MaterialTheme { FriendReminderPreview(state.value, "alex") {} } }
        compose.onNodeWithText("Share reminder").assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(settlements = listOf(Settlement("settled", first.id, "alex", "self", 10000L))) }
        compose.onNodeWithText("No reminder needed").assertIsDisplayed()
        compose.onNodeWithText("Share reminder").assertDoesNotExist()
        compose.onNodeWithText("Copy reminder").assertDoesNotExist()
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }
}
