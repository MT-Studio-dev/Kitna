package app.kitna

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.kitna.core.*
import app.kitna.data.*
import app.kitna.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class InboxAndSharingRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun screenshot(name: String) {
        compose.waitForIdle()
        lateinit var bitmap: Bitmap
        compose.runOnUiThread { val view = compose.activity.window.decorView; bitmap = Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888);view.draw(Canvas(bitmap)) }
        File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) };bitmap.recycle()
    }
    private fun inbox(): CloudUiState {
        val expires = Instant.now().plusSeconds(3600).toString()
        return CloudUiState(session=sharingSession,inboxLoaded=true,friendInvitations=listOf(FriendInvitationStatus("friend-invite","Alex","alex@example.com",true,"pending",expires)),groupInvitations=listOf(GroupInvitationStatus("group-invite","Vrindavan",expires)))
    }
    @Test fun mainBannerOnlyShowsPendingInvitationsAndOpensTheInbox() {
        val state = mutableStateOf(inbox()); var opened = false
        compose.setContent { MangaTheme(false) { InvitationsBanner(state.value) { opened=true } } }
        compose.onNodeWithText("2 invitations").assertIsDisplayed().performClick();assertTrue(opened)
        compose.runOnIdle { state.value=CloudUiState(session=sharingSession,inboxLoaded=true) }
        compose.onNodeWithText("2 invitations").assertDoesNotExist()
        compose.onNodeWithText("Review and accept").assertDoesNotExist()
    }
    @Test fun deferredConnectionsOfferReviewWithoutInflatingIncomingInvitationCounts() {
        val issue=FriendConnectionIssue("private-user-id","local-friend","Rahul","Existing repayments keep these histories separate.")
        val state=inbox().copy(friendConnectionIssues=listOf(issue))
        var reviewed=false
        compose.setContent { MangaTheme(false) { FriendConnectionBanner(state) { reviewed=true } } }
        compose.onNodeWithText("Connection needs review").assertIsDisplayed().performClick()
        assertTrue(reviewed)
        assertEquals(2,state.incomingInvitationCount)
        compose.onNodeWithText(issue.userId).assertDoesNotExist()
        compose.onNodeWithText(issue.localPersonId).assertDoesNotExist()
    }
    @Test fun unifiedInboxAcceptsTheCorrectTargetsAndRendersBothThemes() {
        val dark = mutableStateOf(false);var friend:String?=null;var group:String?=null
        compose.setContent { MangaTheme(dark.value) { InvitationsScreen(inbox(),false,null,{}, {},{friend=it},{group=it}) } }
        compose.onNodeWithText("Alex").assertIsDisplayed();compose.onNodeWithText("Vrindavan").assertIsDisplayed()
        compose.onNodeWithText("Accept").performClick();assertEquals("friend-invite",friend)
        compose.onNodeWithText("Join group").performClick();assertEquals("group-invite",group)
        screenshot("v072-invitations-light")
        compose.runOnIdle { dark.value=true };screenshot("v072-invitations-dark")
    }
    @Test fun rowsShowDurableSharingStatesAndOnlyOfferRetryForTheRecoverableExpense() {
        val fixture=sharingFixture()
        var book=SharedBooks.queueChanges(fixture.accepted,BookActions.saveExpense(fixture.accepted,fixture.accepted.expenses.first { it.description=="Dinner" }.copy(notes="Offline")),sharingOwner)
        book=SharedBooks.queueChanges(book,BookActions.saveExpense(book,book.expenses.first { it.description=="Taxi" }.copy(notes="Needs review")),sharingOwner)
        val dinner=book.expenses.first { it.description=="Dinner" };val taxi=book.expenses.first { it.description=="Taxi" }
        val dinnerRemote=book.sharedGroups.single().entities.getValue("expense:${dinner.id}")
        val waiting=book.pendingChanges.single { it.entityId==dinnerRemote }.id
        book=book.copy(pendingChanges=book.pendingChanges.map { if(it.id!=waiting) it.copy(error="Newer edit",conflict=true) else it })
        val local=Group("local","Coffee",listOf("self","alex"),kind="Direct")
        book=book.copy(groups=book.groups+local,expenses=book.expenses+Expense("local-bill",local.id,"Coffee",20000,mapOf("self" to 20000),mapOf("self" to 10000,"alex" to 10000)))
        val cloud=CloudUiState(session=sharingSession,waitingChangeIds=setOf(waiting),retryableChangeIds=setOf(waiting))
        val dark=mutableStateOf(false);var retried:String?=null;var reviewed:String?=null
        compose.setContent { MangaTheme(dark.value) { Surface(Modifier.fillMaxSize()) { LazyColumn { expenseRows(book,book.expenses,{},cloudState=cloud,onRetry={retried=it.id},onReview={reviewed=it.id}) } } } }
        compose.onNodeWithText("Waiting for connection").assertExists();compose.onNodeWithText("Needs attention").assertExists();compose.onNodeWithText("Shared").assertExists();compose.onNodeWithText("Saved on this phone").assertExists()
        compose.onNodeWithContentDescription("Retry sharing Dinner").performScrollTo().performClick();assertEquals(dinner.id,retried)
        compose.onNodeWithContentDescription("Review sharing Taxi").performScrollTo().performClick();assertEquals(taxi.id,reviewed)
        screenshot("v072-sharing-status-light")
        compose.runOnIdle { dark.value=true };screenshot("v072-sharing-status-dark")
    }
}
