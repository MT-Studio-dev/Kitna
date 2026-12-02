package app.kitna

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.kitna.core.*
import app.kitna.ui.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupMemberDetailsRuntimeTest {
    @get:Rule(order = 0) val clean = CleanLocalBookRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var vm: KitnaViewModel
    private val group = Group("home", "Home", listOf("self", "alex"))
    private fun fixture() = Book(
        people = listOf(Person("self", "You"), Person("alex", "Alex")), groups = listOf(group),
        expenses = listOf(Expense("dinner", group.id, "Dinner", 10000, mapOf("self" to 10000), mapOf("alex" to 10000))),
        settlements = listOf(Settlement("partial-payment", group.id, "alex", "self", 5000))
    )
    private fun settings(book: Book = fixture(), dark: State<Boolean> = mutableStateOf(false)) {
        vm = KitnaViewModel(compose.activity.application as Application)
        compose.waitUntil(10_000) { vm.book.value != null }
        runBlocking { vm.store.replace(book) }
        compose.setContent { val current by vm.book.collectAsState(); MangaTheme(dark.value) { GroupSettingsScreen(current!!, current!!.groups.single(), vm, {}, {}, {}) } }
    }
    private fun alex() { compose.onNodeWithText("Alex").performScrollTo().assertHeightIsAtLeast(48.dp).performClick() }

    @Test fun tappingMemberShowsStatusAndItsGroupBalance() {
        settings()
        alex()
        compose.onNodeWithText("Member details").assertIsDisplayed()
        compose.onNodeWithText("Alex owes ₹50.00 in Home").assertIsDisplayed()
        compose.onAllNodesWithText("No account needed").onLast().assertIsDisplayed()
        compose.onNodeWithText("Add email").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close member details").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Member details").assertDoesNotExist()
    }

    @Test fun optionalEmailIsValidatedAndSavedWithoutRegistration() {
        settings()
        alex()
        compose.onNodeWithText("Add email").performClick()
        compose.onNodeWithText("Email address").performTextInput("bad-address")
        compose.onNodeWithText("Save email").performClick()
        compose.onNodeWithText("Enter a valid email address, or leave it blank for a local friend.").assertIsDisplayed()
        assertEquals("", vm.book.value!!.people.first { it.id == "alex" }.email)
        compose.onNodeWithText("Email address").performTextReplacement("ALEX@Example.com")
        compose.onNodeWithText("Save email").performClick()
        compose.waitUntil(10_000) { vm.book.value!!.people.first { it.id == "alex" }.email == "alex@example.com" && !vm.saving.value }
        compose.onNodeWithText("alex@example.com").assertIsDisplayed()
        compose.onNodeWithText("Email saved").assertIsDisplayed()
        assertNull(vm.cloud.state.value.session)
    }

    @Test fun removalRequiresAcceptanceAndPreservesHistoricalBalancesAndRepayments() {
        val original = fixture()
        settings(original)
        alex()
        compose.onNodeWithText("Remove from group").performClick()
        compose.onNodeWithText("Existing expenses and balances stay in Home. They won't be included in new expenses.").assertIsDisplayed()
        compose.onNodeWithText("Keep member").performClick()
        assertTrue("alex" in vm.book.value!!.activeMemberIds(group))
        compose.onNodeWithText("Remove from group").performClick()
        compose.onNodeWithText("Remove member").performClick()
        compose.waitUntil(10_000) { "alex" in vm.book.value!!.inactiveMemberIds(vm.book.value!!.groups.single()) && !vm.saving.value }
        compose.onNodeWithText("Member details").assertDoesNotExist()
        compose.onNodeWithText("Left group").performScrollTo().assertIsDisplayed()
        val after = vm.book.value!!
        assertEquals(original.expenses, after.expenses)
        assertEquals(original.settlements, after.settlements)
        assertEquals(original.people, after.people)
        assertEquals(original.groups.single().members, after.groups.single().members)
        assertEquals(Accounting.balances(original, group.id), Accounting.balances(after, group.id))
        assertFalse("alex" in after.activeMemberIds(after.groups.single()))
    }

    @Test fun selfAndArchivedMembersHaveNoUsableRemovalOrEmailEditing() {
        settings(fixture().copy(groups = listOf(group.copy(archived = true))))
        compose.onNodeWithText("You (you)").performScrollTo().performClick()
        compose.onNodeWithText("Remove from group").assertDoesNotExist()
        compose.onNodeWithText("Add email").assertDoesNotExist()
        compose.onNodeWithText("Your profile is managed from Account.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close member details").performClick()
        alex()
        compose.onNodeWithText("Remove from group").assertIsNotEnabled()
        compose.onNodeWithText("Add email").assertDoesNotExist()
        compose.onNodeWithText("Restore this group before changing its members.").assertIsDisplayed()
    }

    @Test fun closingAnEmailDraftWarnsAndKeepEditingPreservesTheText() {
        settings()
        alex()
        compose.onNodeWithText("Add email").performClick()
        compose.onNodeWithText("Email address").performTextInput("draft@example.com")
        compose.onNodeWithContentDescription("Close member details").performClick()
        compose.onNodeWithText("Discard email changes?").assertIsDisplayed()
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithText("Email address").assertTextContains("draft@example.com")
        compose.onNodeWithContentDescription("Close member details").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithText("Member details").assertDoesNotExist()
        assertEquals("", vm.book.value!!.people.first { it.id == "alex" }.email)
    }

    @Test fun memberDetailsRenderInLightAndDark() {
        val dark = mutableStateOf(false)
        settings(fixture().copy(people = fixture().people.map { if (it.id == "alex") it.copy(email = "alex@example.com") else it }), dark)
        alex()
        fun screenshot(name: String) {
            compose.waitForIdle()
            lateinit var bitmap: Bitmap
            compose.runOnUiThread {
                val view = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView ?: compose.activity.window.decorView
                bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888); view.draw(Canvas(bitmap))
            }
            File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
        compose.onNodeWithText("alex@example.com").assertIsDisplayed()
        screenshot("group-member-details-light")
        compose.runOnIdle { dark.value = true }
        screenshot("group-member-details-dark")
    }
}
