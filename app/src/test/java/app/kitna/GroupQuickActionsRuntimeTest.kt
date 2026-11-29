package app.kitna

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
class GroupQuickActionsRuntimeTest {
    @get:Rule(order = 0) val clean = CleanLocalBookRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var vm: KitnaViewModel
    private val group = Group("trip", "Vrindavan", listOf("self", "alex"))
    private fun localBook(): Book = Book(people = listOf(Person("self", "You"), Person("alex", "Alex")), groups = listOf(group))
    private fun app(book: Book = localBook()) {
        vm = KitnaViewModel(compose.activity.application as Application)
        compose.waitUntil(10_000) { vm.book.value != null }
        runBlocking { vm.store.replace(book) }
        compose.setContent { MangaTheme(false) { KitnaApp("Light", {}, vm) } }
        compose.onNodeWithText("Your groups").assertIsDisplayed()
    }
    private fun overflow() { compose.onNodeWithContentDescription("More actions for ${group.name}").performClick() }
    private fun settledBook(): Book = localBook().copy(
        expenses = listOf(Expense("dinner", group.id, "Dinner", 10000, mapOf("self" to 10000), mapOf("self" to 5000, "alex" to 5000))),
        settlements = listOf(Settlement("paid", group.id, "alex", "self", 5000))
    )

    @Test fun settledGroupsHaveOneDisclosureAndRemainAvailableWithoutChangingHistory() {
        val original = settledBook()
        app(original)
        compose.onNodeWithText(group.name).assertDoesNotExist()
        // The overall balance summary uses the same phrase; the list's empty state follows it.
        compose.onAllNodesWithText("You're all settled up").onLast().assertIsDisplayed()
        compose.onNodeWithText("Your settled groups and their history are still here.").assertIsDisplayed()
        compose.onAllNodesWithText("Show settled groups (1)").assertCountEquals(1)
        compose.onNodeWithText("Show settled groups (1)").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText(group.name).assertIsDisplayed()
        compose.onNodeWithText("Hide settled groups").performScrollTo().performClick()
        compose.onAllNodesWithText("You're all settled up").onLast().performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Your settled groups and their history are still here.").assertIsDisplayed()
        compose.onAllNodesWithText("Show settled groups (1)").assertCountEquals(1)
        assertEquals(original, vm.book.value)
    }

    @Test fun settledGroupCanBeFoundBySearchWithoutExpandingTheList() {
        app(settledBook())
        compose.onNodeWithText(group.name).assertDoesNotExist()
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Search all records").performTextInput(group.name)
        // Search input and expense results also contain the name; open the actual group row.
        compose.onNode(hasText(group.name) and hasText("${group.members.size} people") and hasClickAction()).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Group settings").assertIsDisplayed()
    }

    @Test fun archivedSettledGroupsAreVisibleWithOnlyTheArchivedChoiceEnabled() {
        app(settledBook().copy(groups = listOf(group.copy(archived = true))))
        compose.onNodeWithText(group.name).assertDoesNotExist()
        compose.onNodeWithText("Show archived").performClick()
        compose.onNodeWithText(group.name).assertIsDisplayed()
        compose.onNodeWithText("Show settled groups (1)").assertDoesNotExist()
        overflow()
        compose.onNodeWithText("Restore group").assertIsEnabled()
    }

    @Test fun groupsWithDebtsBetweenOtherMembersRemainVisibleWithClearSummary() {
        val otherGroup = group.copy(members = listOf("self", "alex", "sam"))
        val book = localBook().copy(people = localBook().people + Person("sam", "Sam"), groups = listOf(otherGroup), expenses = listOf(Expense("other-debt", group.id, "Taxi", 10000, mapOf("alex" to 10000), mapOf("sam" to 10000))))
        app(book)
        compose.onNodeWithText(group.name).assertIsDisplayed()
        compose.onNodeWithText("Other balances open").assertIsDisplayed()
        compose.onNodeWithText("Show settled groups (1)").assertDoesNotExist()
    }

    @Test fun unsimplifiedZeroNetCyclesRemainVisibleAsOpenBalances() {
        val cycleGroup = group.copy(members = listOf("self", "alex", "sam"), simplifyDebts = false)
        fun debt(id: String, payer: String, share: String) = Expense(id, group.id, id, 10000, mapOf(payer to 10000), mapOf(share to 10000))
        val book = localBook().copy(people = localBook().people + Person("sam", "Sam"), groups = listOf(cycleGroup), expenses = listOf(debt("one", "self", "alex"), debt("two", "alex", "sam"), debt("three", "sam", "self")))
        app(book)
        compose.onNodeWithText(group.name).assertIsDisplayed()
        compose.onNodeWithText("Open balances").assertIsDisplayed()
        compose.onNodeWithText("Alex owes you ₹100.00").assertIsDisplayed()
        compose.onNodeWithText("Show settled groups (1)").assertDoesNotExist()
    }

    @Test fun longPressOpensQuickActionsWithoutOpeningTheGroup() {
        app()
        compose.onNodeWithText(group.name).performTouchInput { longClick() }
        compose.onNodeWithText("Archive group").assertIsDisplayed()
        compose.onNodeWithText("Add members").assertIsDisplayed()
        compose.onNodeWithText("Group settings").assertIsDisplayed()
        compose.onNodeWithText("Leave group").assertDoesNotExist()
        assertEquals(group, vm.book.value!!.groups.single())
    }

    @Test fun overflowHasAnAccessibleTouchTargetAndArchiveRestoreKeepHistory() {
        val bill = Expense("dinner", group.id, "Dinner", 10000, mapOf("self" to 10000), mapOf("self" to 5000, "alex" to 5000))
        val repayment = Settlement("paid", group.id, "alex", "self", 5000)
        val original = localBook().copy(expenses = listOf(bill), settlements = listOf(repayment))
        app(original)
        compose.onNodeWithText("Show settled groups (1)").performClick()
        compose.onNodeWithContentDescription("More actions for ${group.name}").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        overflow()
        compose.onNodeWithText("Archive group").performClick()
        compose.waitUntil(10_000) { vm.book.value!!.groups.single().archived && !vm.saving.value }
        compose.onNodeWithText(group.name).assertDoesNotExist()
        compose.onNodeWithText("Show archived").performClick()
        overflow()
        compose.onNodeWithText("Restore group").assertIsEnabled().performClick()
        compose.waitUntil(10_000) { !vm.book.value!!.groups.single().archived && !vm.saving.value }
        assertEquals(original.expenses, vm.book.value!!.expenses)
        assertEquals(original.settlements, vm.book.value!!.settlements)
        assertEquals(original.people, vm.book.value!!.people)
        assertTrue(Accounting.transfers(vm.book.value!!, group.id).isEmpty())
    }

    @Test fun outstandingBalancesExplainWhyArchiveIsUnavailable() {
        val bill = Expense("dinner", group.id, "Dinner", 10000, mapOf("self" to 10000), mapOf("self" to 5000, "alex" to 5000))
        app(localBook().copy(expenses = listOf(bill)))
        overflow()
        compose.onNodeWithText("Archive group").assertIsNotEnabled()
        compose.onNodeWithText("Settle this group's balances before archiving.").assertIsDisplayed()
        assertFalse(vm.book.value!!.groups.single().archived)
        assertEquals(bill, vm.book.value!!.expenses.single())
    }

    @Test fun quickAddExpenseKeepsTheSelectedGroupAsItsDefault() {
        app()
        overflow()
        compose.onAllNodesWithText("Add expense").onLast().performClick()
        compose.onNodeWithText("All of ${group.name}").assertIsDisplayed()
        compose.onNodeWithText("Description").assertIsDisplayed()
        compose.onNodeWithText("Archive group").assertDoesNotExist()
        assertTrue(vm.book.value!!.expenses.isEmpty())
    }

    @Test fun quickMembersAndSettingsReturnToGroupsAndDetailSettingsReturnToGroup() {
        app()
        overflow()
        compose.onNodeWithText("Add members").performClick()
        compose.onNodeWithText("Already in group").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Your groups").assertIsDisplayed()
        overflow()
        compose.onNodeWithText("Group settings").performClick()
        compose.onNodeWithContentDescription("Edit group").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Your groups").assertIsDisplayed()
        compose.onNodeWithText(group.name).performClick()
        compose.onNodeWithContentDescription("Group settings").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Group settings").assertIsDisplayed()
        compose.onNodeWithText("Your groups").assertDoesNotExist()
    }

    @Test fun ownerLeaveConfirmationExplainsTransferAndRequiresExplicitAcceptance() {
        var leaving = true
        var confirmed = false
        val visible = mutableStateOf(true)
        compose.setContent { MangaTheme(false) { Surface(Modifier.fillMaxSize()) { if (visible.value) LeaveGroupConfirmation(group, owner = true, onDismiss = { leaving = false; visible.value = false }, onConfirm = { confirmed = true }) } } }
        compose.onNodeWithText("Ownership will transfer to another friend who has joined.", substring = true).assertIsDisplayed()
        assertFalse(confirmed)
        compose.onNodeWithText("Stay in group").performClick()
        assertFalse(leaving)
        assertFalse(confirmed)
        compose.runOnIdle { visible.value = true }
        compose.onNodeWithText("Leave group").performClick()
        assertTrue(confirmed)
    }

    @Test fun quickActionsRenderInLightAndDarkWithLeaveAndArchiveRestrictions() {
        val dark = mutableStateOf(false)
        val availability = GroupActionAvailability(true, false, "Settle this group's balances before archiving.", true, "Send this group's saved changes before leaving.")
        compose.setContent { MangaTheme(dark.value) { Surface(Modifier.fillMaxSize()) { GroupActionsSheet(group, availability, false, {}, {}, {}, {}, {}, {}) } } }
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
        compose.onNodeWithText("Archive group").assertIsNotEnabled()
        compose.onNodeWithText("Leave group").assertIsNotEnabled()
        screenshot("v074-group-actions-light")
        compose.runOnIdle { dark.value = true }
        screenshot("v074-group-actions-dark")
    }
}
