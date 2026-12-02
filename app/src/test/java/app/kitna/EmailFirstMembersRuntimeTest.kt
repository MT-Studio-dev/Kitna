package app.kitna

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.kitna.core.*
import app.kitna.ui.*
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
class EmailFirstMembersRuntimeTest {
    @get:Rule(order = 0) val clean = CleanLocalBookRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var vm: KitnaViewModel
    private val group = Group("home", "Home", listOf("self"))
    private fun seed(book: Book = Book(groups = listOf(group))) {
        vm = KitnaViewModel(compose.activity.application as Application)
        compose.waitUntil(10_000) { vm.book.value != null }
        runBlocking { vm.store.replace(book) }
    }
    private fun members() {
        compose.setContent { val book by vm.book.collectAsState(); MangaTheme(false) { AddFriendsScreen(book!!, vm, book!!.groups.single(), {}, {}) } }
    }

    @Test fun manualGroupMemberRequiresEmailUntilExplicitlySkipped() {
        seed(); members()
        compose.onNodeWithText("Add a new person").performScrollTo().performClick()
        compose.onNodeWithText("Friend's name").performTextInput("Sam")
        compose.onNodeWithText("Email address").assertIsDisplayed()
        compose.onNodeWithText("Select member").assertIsNotEnabled()
        compose.onAllNodesWithText("Add without email").onLast().performClick()
        compose.onNodeWithText("Select member").assertIsEnabled().performClick()
        compose.onNodeWithText("Add (1)").performClick()
        compose.waitUntil(10_000) { vm.book.value!!.groups.single().members.size == 2 }
        assertEquals("", vm.book.value!!.people.first { it.name == "Sam" }.email)
        assertNull(vm.cloud.state.value.session)
    }

    @Test fun defaultEmailIsValidatedNormalizedAndSavedBeforeAdding() {
        seed(); members()
        compose.onNodeWithText("Add a new person").performScrollTo().performClick()
        compose.onNodeWithText("Friend's name").performTextInput("Sam")
        compose.onNodeWithText("Email address").performTextInput("bad-address")
        compose.onNodeWithText("Select member").performClick()
        compose.onAllNodesWithText("Enter a valid email address, or leave it blank for a local friend.").onLast().assertIsDisplayed()
        assertEquals(1, vm.book.value!!.people.size)
        compose.onNodeWithText("Email address").performTextReplacement("SAM@Example.com")
        compose.onNodeWithText("Select member").performClick()
        compose.onNodeWithText("Add (1)").performClick()
        compose.waitUntil(10_000) { vm.book.value!!.groups.single().members.size == 2 }
        assertEquals("sam@example.com", vm.book.value!!.people.first { it.name == "Sam" }.email)
    }

    @Test fun selectingExistingNameOnlyFriendRequiresEmailOrExplicitChoice() {
        seed(Book(people = listOf(Person("self", "You"), Person("sam", "Sam")), groups = listOf(group))); members()
        compose.onNodeWithText("Sam").performScrollTo().performClick()
        compose.onNodeWithText("Add Sam").assertIsDisplayed()
        compose.onNodeWithText("Save email & select").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Add (1)").assertDoesNotExist()
        compose.onNodeWithText("Sam").performScrollTo().performClick()
        compose.onNodeWithText("Email address").performTextInput("sam@example.com")
        compose.onNodeWithText("Save email & select").performClick()
        compose.onNodeWithText("Add (1)").performClick()
        compose.waitUntil(10_000) { "sam" in vm.book.value!!.groups.single().members }
        assertEquals("sam@example.com", vm.book.value!!.people.first { it.id == "sam" }.email)
    }

    @Test fun groupCreationOffersExplicitNameOnlyMemberChoice() {
        seed(Book(people = listOf(Person("self", "You"), Person("sam", "Sam"))))
        compose.setContent { val book by vm.book.collectAsState(); MangaTheme(false) { GroupEditor(book!!, null, vm) {} } }
        compose.onNodeWithText("Group name").performTextInput("Trip")
        compose.onNodeWithText("Add members · 1 selected").performScrollTo().performClick()
        compose.onNodeWithText("Sam").performScrollTo().performClick()
        compose.onNodeWithText("Add Sam").assertIsDisplayed()
        compose.onAllNodesWithText("Add without email").onLast().performClick()
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(10_000) { vm.book.value!!.groups.isNotEmpty() }
        assertEquals(setOf("self", "sam"), vm.book.value!!.groups.single().members.toSet())
    }
}
