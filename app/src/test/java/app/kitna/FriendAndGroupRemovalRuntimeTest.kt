package app.kitna

import android.graphics.Bitmap
import android.graphics.Canvas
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FriendAndGroupRemovalRuntimeTest {
    @get:Rule(order=0) val clean=CleanLocalBookRule()
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    private fun text(value:String) {
        try { compose.waitUntil(10_000){compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()} }
        catch (failure:Throwable) { throw AssertionError("Missing '$value':\n${compose.onRoot().printToString()}",failure) }
    }
    private fun screenshot(name:String) {
        compose.waitForIdle()
        lateinit var bitmap:Bitmap
        compose.runOnUiThread {
            val view=compose.activity.window.decorView
            bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
        }
        File("build/screenshots/$name.png").apply{parentFile!!.mkdirs()}.outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
        }
        bitmap.recycle()
    }
    private fun seed(settled:Boolean):Pair<KitnaViewModel,Book> {
        text("Groups")
        val vm=ViewModelProvider(compose.activity)[KitnaViewModel::class.java]
        val book=Book(people=listOf(Person("self","You"),Person("alex","Alex")),groups=listOf(Group("trip","Weekend",listOf("self","alex"))),
            expenses=listOf(Expense("dinner","trip","Dinner",10000,mapOf("self" to 10000L),mapOf("self" to 5000L,"alex" to 5000L))),
            settlements=if(settled)listOf(Settlement("payment","trip","alex","self",5000))else emptyList(),
            comments=listOf(Comment("comment","dinner","History kept",authorId="alex")))
        runBlocking{vm.store.replace(book)};compose.waitForIdle();return vm to book
    }
    private fun friendSettings() {
        compose.onAllNodesWithText("Friends").onLast().performClick();text("Alex")
        compose.onNodeWithText("Alex").performClick();compose.onNodeWithContentDescription("Friend settings").performClick()
        compose.onNodeWithText("Remove from friends list").performScrollTo().performClick()
    }
    @Test fun settledFriendCanLeaveTheListDespiteGroupHistoryAndAddBackReusesIdentity() {
        val(vm,before)=seed(true);friendSettings()
        compose.onNodeWithText("Remove friend").performClick();text("Removed from friends · history kept")
        compose.onNodeWithText("Alex").assertDoesNotExist()
        assertTrue(vm.book.value!!.people.last().hiddenFromFriends)
        assertEquals(before.expenses,vm.book.value!!.expenses);assertEquals(before.settlements,vm.book.value!!.settlements)
        assertEquals(before.comments,vm.book.value!!.comments);assertEquals(before.groups,vm.book.value!!.groups)
        compose.onNodeWithContentDescription("Add friend").performClick();text("Removed friends")
        compose.onNodeWithText("Add back").performScrollTo().performClick()
        compose.waitUntil(10_000){!vm.book.value!!.people.last().hiddenFromFriends}
        assertEquals(before.people,vm.book.value!!.people)
        compose.onNodeWithContentDescription("Back").performClick();text("Alex")
    }
    @Test fun unpaidFriendRemovalShowsAnExplanationAndNeverRemovesTheFriendOrDebt() {
        val(vm,before)=seed(false);friendSettings()
        compose.onNodeWithText("Settle up before removing Alex").assertIsDisplayed()
        compose.onNodeWithText("Remove friend").assertDoesNotExist()
        compose.onNodeWithText("OK").performClick()
        assertEquals(before,vm.book.value)
        assertEquals(5000L,Accounting.friendBalances(vm.book.value!!)["alex"])
    }
    @Test fun deletingGroupWithHistoryIsVisibleInSettingsRecoverableAndRestoresExactDebt() {
        val(vm,before)=seed(false);text("Weekend")
        compose.onNodeWithText("Weekend").performClick()
        compose.onNodeWithContentDescription("Group settings").performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Delete group"))
        compose.onNodeWithText("Delete group").performClick()
        compose.onNodeWithText("Delete Weekend?").assertIsDisplayed()
        screenshot("v081-group-delete")
        compose.onAllNodesWithText("Delete group").onLast().performClick()
        compose.waitUntil(10_000){vm.book.value!!.groups.single().deleted}
        text("Group deleted · restore it in Recently deleted")
        compose.onNodeWithText("Weekend").assertDoesNotExist()
        assertEquals(before.expenses,vm.book.value!!.expenses);assertEquals(before.comments,vm.book.value!!.comments)
        assertEquals(0L,Accounting.friendBalances(vm.book.value!!)["alex"])
        compose.onAllNodesWithText("Account").onLast().performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Settings"));compose.onNodeWithText("Settings").performClick()
        // Keep the target above the simulated Android navigation region.
        compose.onNodeWithText("Erase all local data").performScrollTo()
        compose.waitForIdle()
        compose.onNodeWithText("Recently deleted").performClick()
        text("Deleted groups");compose.onNodeWithText("Weekend").assertIsDisplayed()
        screenshot("v081-group-restore")
        compose.onNodeWithText("Restore group").performClick()
        compose.waitUntil(10_000){!vm.book.value!!.groups.single().deleted}
        assertEquals(before.groups,vm.book.value!!.groups);assertEquals(before.expenses,vm.book.value!!.expenses)
        assertEquals(5000L,Accounting.friendBalances(vm.book.value!!)["alex"])
    }
}
