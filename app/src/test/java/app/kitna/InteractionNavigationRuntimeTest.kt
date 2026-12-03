package app.kitna

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import app.kitna.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InteractionNavigationRuntimeTest {
    @get:Rule(order = 0) val clean = CleanLocalBookRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(compose.activity)[KitnaViewModel::class.java]
    private fun seed() {
        compose.waitUntil(10_000) { vm.book.value != null }
        val group = Group("trip", "Weekend", listOf("self", "alex"))
        val book = Book(people = listOf(Person("self", "You"), Person("alex", "Alex")), groups = listOf(group))
        val expense = Expense("dinner", "trip", "Dinner", 2000, mapOf("self" to 2000L), mapOf("self" to 1000L, "alex" to 1000L))
        runBlocking { vm.store.replace(BookActions.saveExpense(book, expense)) }
        compose.waitForIdle()
    }
    @Test fun openingNotificationWaitsForTheExpenseDraft() {
        seed()
        compose.onNodeWithText("Weekend").performClick()
        compose.onNodeWithText("Add expense", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Description").performTextInput("Ferry fare")
        compose.runOnIdle { vm.receiveCloudIntent(android.net.Uri.parse("app.kitna://group?id=trip")) }
        compose.onNodeWithText("Open after editing").performClick()
        compose.onNodeWithText("Ferry fare").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithText("Ferry fare").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.waitUntil(10_000) { vm.cloud.state.value.openGroupId == null }
        compose.onNodeWithContentDescription("Group settings").assertExists()
    }

    @Test fun recentlyDeletedReturnsToSettings() {
        seed()
        compose.onAllNodesWithText("Account").onLast().performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Settings"))
        compose.onNodeWithText("Settings").performClick()
        compose.onNodeWithText("Recently deleted").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Appearance").assertExists()
    }

    @Test fun rotationKeepsTheUpdaterAndItsActiveDownload() {
        seed()
        val updates = vm.appUpdates
        val partial = java.io.File(compose.activity.filesDir, "updates/kitna-update-test.part")
        partial.parentFile!!.mkdirs()
        partial.writeText("partial bytes")
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertSame(updates, vm.appUpdates)
        assertTrue(partial.isFile)
    }

    @Test fun activityOrdersRecordsByTimeAcrossGroups() {
        seed()
        val previous = vm.book.value!!
        val other = Group("other", "Home", listOf("self"))
        runBlocking { vm.store.replace(previous.copy(groups = previous.groups + other, activity = listOf(
            Activity("new", other.id, "Recent household event", 2000),
            Activity("old", "trip", "Earlier trip event", 1000)))) }
        compose.onAllNodesWithText("Activity").onLast().performClick()
        val first = compose.onNodeWithText("Recent household event").fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithText("Earlier trip event").fetchSemanticsNode().boundsInRoot
        assertTrue(first.top < second.top)
    }

    @Test fun pullingDownRefreshesGroupsFromStorage() {
        seed()
        val otherStore = app.kitna.data.LocalStore(compose.activity)
        try {
            runBlocking {
                val book = vm.book.value!!
                otherStore.replace(book.copy(groups = book.groups.map { it.copy(name = "Updated weekend") }))
            }
        } finally { otherStore.close() }
        compose.onNodeWithText("Weekend").assertIsDisplayed()
        compose.onNode(hasScrollToNodeAction()).performTouchInput { swipeDown() }
        compose.waitUntil(10_000) { vm.book.value?.groups?.singleOrNull()?.name == "Updated weekend" }
        compose.onNodeWithText("Updated weekend").assertIsDisplayed()
    }

    @Test fun sharingOpensFromGroupSettingsAndJoinRemainsOnGroups() {
        seed()
        compose.onNodeWithText("Weekend").performClick()
        compose.onNodeWithContentDescription("Group settings").performClick()
        compose.onNodeWithText("Sharing and sync").performScrollTo().performClick()
        compose.onNodeWithText("Continue with Google").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Group settings").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Join group").performClick()
        compose.onNodeWithText("Join group").assertIsDisplayed()
        compose.onNodeWithText("Continue with Google").assertExists()
    }

    @Test fun groupDebtSelectionRecordsTheChosenPaymentAndActivityOpensIt() {
        seed()
        compose.onNodeWithText("Weekend").performClick()
        compose.onNodeWithText("Settle up").performClick()
        compose.onNodeWithText("Select a balance to settle").assertIsDisplayed()
        compose.onNodeWithText("Alex owes You").performClick()
        compose.onNodeWithText("Amount · ₹").assertTextContains("10.00")
        compose.onNodeWithText("Record payment").performClick()
        compose.waitUntil(10_000) { vm.book.value!!.settlements.size == 1 }
        compose.onNodeWithText("Show settled history").performScrollTo().performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Dinner"))
        compose.onNodeWithText("Dinner").assertIsDisplayed()
        compose.onAllNodesWithText("Activity").onLast().performClick()
        compose.onNodeWithText("Recorded repayment · Cash").performClick()
        compose.onNodeWithText("Payment details").assertIsDisplayed()
        compose.onNodeWithText("Alex paid You").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Added Dinner").performClick()
        compose.onNodeWithText("Expense details").assertIsDisplayed()
    }

    @Test fun friendSettingsReturnsFromSharedGroupAndEditsTheSamePerson() {
        seed()
        compose.onAllNodesWithText("Friends").onLast().performClick()
        compose.onNodeWithText("Alex").performClick()
        compose.onNodeWithContentDescription("Friend settings").performClick()
        compose.onNodeWithText("Weekend").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Manage relationship").assertExists()
        compose.onNodeWithText("Edit information").performClick()
        compose.onNodeWithText("Friend's name").performTextReplacement("Alex R")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(10_000) { vm.book.value!!.people.last().name == "Alex R" }
        compose.onNodeWithText("Friend settings").assertExists()
    }
}
