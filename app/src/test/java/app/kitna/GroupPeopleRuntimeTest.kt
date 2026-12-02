package app.kitna

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupPeopleRuntimeTest {
    @get:Rule(order = 0) val clean = CleanLocalBookRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private fun screenshot(name: String) {
        compose.waitForIdle()
        lateinit var bitmap: Bitmap
        compose.runOnUiThread { val view = compose.activity.window.decorView; bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888); view.draw(Canvas(bitmap)) }
        val target = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        target.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }; bitmap.recycle()
    }
    @Test fun peopleOpensTheSameEditableMemberDetailsAndKeepsHistoryOnRemoval() {
        val vm = KitnaViewModel(compose.activity.application as Application)
        compose.waitUntil(10_000) { vm.book.value != null }
        val group = Group("home", "Weekend home", listOf("self", "alex"))
        val expense = Expense("bill", group.id, "Dinner", 10000, mapOf("self" to 10000L), mapOf("self" to 5000L, "alex" to 5000L))
        runBlocking { vm.store.replace(Book(people = listOf(Person("self", "You"), Person("alex", "Alex")), groups = listOf(group), expenses = listOf(expense))) }
        val dark = mutableStateOf(false)
        compose.setContent { val current by vm.book.collectAsState(); MangaTheme(dark.value) { GroupPeopleScreen(current!!, current!!.groups.single(), vm, {}, {}) } }
        compose.onNodeWithText("People").assertIsDisplayed()
        compose.onNodeWithText("Add members").assertIsDisplayed()
        compose.onNodeWithText("owes").assertIsDisplayed()
        compose.onNodeWithText("gets back").assertIsDisplayed()
        compose.onNodeWithText("you owe").assertDoesNotExist()
        screenshot("v080-people-light")
        compose.runOnIdle { dark.value = true }; screenshot("v080-people-dark")
        compose.onNodeWithText("Alex").performClick()
        compose.onNodeWithText("Member details").assertIsDisplayed()
        compose.onAllNodesWithText("Add email").onLast().assertIsDisplayed()
        compose.onNodeWithText("Remove from group").performClick()
        compose.onNodeWithText("Remove member").performClick()
        compose.waitUntil(10_000) { "alex" in vm.book.value!!.inactiveMemberIds(vm.book.value!!.groups.single()) }
        compose.onNodeWithText("Left group · history kept").assertIsDisplayed()
        assertEquals(listOf(expense), vm.book.value!!.expenses)
        assertEquals(5000L, Accounting.balances(vm.book.value!!, group.id)["self"])
    }
}
