package app.kitna

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.kitna.core.*
import app.kitna.data.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** A refused identity merge is a per-friend review case, never an excuse to skip secure ledger sync. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class FriendConnectionIsolationRuntimeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val friend = "22222222-2222-4222-8222-222222222222"
    private val healthyFriend = "33333333-3333-4333-8333-333333333333"
    @Before fun clean() { context.deleteDatabase("kitna.db"); context.getSharedPreferences("friend_connections", Context.MODE_PRIVATE).edit().clear().commit() }
    private class Vault : CredentialVault {
        private val values = mutableMapOf<String, String>()
        override fun read(name: String) = values[name]
        override fun write(name: String, value: String?) { if (value == null) values.remove(name) else values[name] = value }
    }
    private data class Reply(val path: String, val body: String, val status: Int = 200)
    private class Network(vararg replies: Reply) {
        val remaining = ArrayDeque(replies.toList())
        val calls = mutableListOf<String>()
        fun open(url: URL): HttpURLConnection {
            check(remaining.isNotEmpty()) { "Unexpected request ${url.path}" }
            val reply = remaining.removeFirst(); assertEquals(reply.path,url.path);calls+=url.path
            return object : HttpURLConnection(url) {
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy() = false
                override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                override fun getResponseCode() = reply.status
                override fun getInputStream(): InputStream = ByteArrayInputStream(reply.body.toByteArray())
                override fun getErrorStream(): InputStream = inputStream
            }
        }
    }
    private suspend fun cloud(store: LocalStore,scope: CoroutineScope,network: Network): CloudCoordinator {
        val http=CloudHttp("https://identity-isolation-test.supabase.co","sb_publishable_test",network::open)
        val auth=CloudAuth(context,http,Vault())
        auth.accept(AuthTokens("user-access","user-refresh",System.currentTimeMillis()/1000+3600,sharingSession))
        return CloudCoordinator(context,store,scope,CloudServices(http,auth)).also { it.initialize() }
    }
    private data class Fixture(val book: Book,val accepted: SharedSnapshot,val change: SharedChange,val history: Expense)
    private fun fixture(sharedSlots: Boolean): Fixture {
        val base=sharingFixture()
        val historyGroup=Group("history","Earlier trip",listOf("self","historical","registered"))
        val history=Expense("history-bill",historyGroup.id,"Dinner together",10001,mapOf("registered" to 10001),mapOf("self" to 3333,"historical" to 3334,"registered" to 3334))
        var book=base.accepted.copy(people=base.accepted.people+listOf(Person("historical","Rahul","friend@example.com"),Person("registered","Rahul account",accountId=friend),Person("sam","Sam","sam@example.com")),
            groups=base.accepted.groups+historyGroup,expenses=base.accepted.expenses+history,
            settlements=listOf(Settlement("history-payment",historyGroup.id,if(sharedSlots)"self" else "historical","registered",100)),
            revisions=listOf(ExpenseRevision("history-revision",history.copy(notes="Original note"),"Before edit")),
            comments=listOf(Comment("history-comment",history.id,"Keep both historical people",authorId="registered")))
        if(sharedSlots) {
            fun id(value:String)=UUID.nameUUIDFromBytes(value.toByteArray()).toString()
            val people=historyGroup.members.associateWith { id("history:$it") }
            val snapshot=SharedSnapshot(RemoteGroup(id("history-group"),historyGroup.name,ownerId=sharingOwner),
                historyGroup.members.map { RemoteParticipant(people.getValue(it),book.people.first { person->person.id==it }.name,when(it){"self"->sharingOwner;"registered"->friend;else->null}) },
                myParticipantId=people.getValue("self"),revision=1)
            book=book.copy(sharedGroups=book.sharedGroups+SharedGroupLink(historyGroup.id,snapshot.group.id,sharingOwner,snapshot.myParticipantId,people,userIds=mapOf("registered" to friend),snapshot=snapshot))
        }
        val bill=book.expenses.first { it.groupId=="trip" }
        book=SharedBooks.queueChanges(book,BookActions.saveExpense(book,bill.copy(notes="Upload this unrelated bill")),sharingOwner)
        val change=book.pendingChanges.single()
        val accepted=base.snapshot.copy(records=base.snapshot.records.map { if(it.id==change.entityId) it.copy(payload=SharedBooks.json.parseToJsonElement(change.payload).jsonObject,version=change.expectedVersion+1) else it },revision=2)
        return Fixture(book,accepted,change,history)
    }
    private fun peers(includeConflict: Boolean = true) = """{"friends":[${if(includeConflict) """{"id":"conflicting-invite","userId":"$friend","name":"Rahul account","email":"friend@example.com","status":"accepted"},""" else ""}{"id":"healthy-invite","userId":"$healthyFriend","name":"Sam","email":"sam@example.com","status":"accepted"}],"invitations":[]}"""
    private fun syncBody(book:Book,snapshot:SharedSnapshot,include:Boolean=true)=buildJsonObject {
        put("groups",JsonArray(if(include)listOf(SharedBooks.json.encodeToJsonElement(snapshot))else emptyList()))
        put("memberGroupIds",JsonArray(book.sharedGroups.map { JsonPrimitive(it.remoteId) }))
    }.toString()

    private suspend fun verifyIsolation(sharedSlots: Boolean) {
        val fixture=fixture(sharedSlots)
        val updated=fixture.accepted.copy(group=fixture.accepted.group.copy(name="Weekend synced"),revision=3)
        val network=Network(
            Reply("/rest/v1/rpc/kitna_status","""{"ready":true,"schemaVersion":3}"""),Reply("/rest/v1/rpc/kitna_friends",peers()),Reply("/rest/v1/rpc/kitna_group_invitations","[]"),
            Reply("/rest/v1/rpc/kitna_apply",SharedBooks.json.encodeToString(fixture.accepted)),Reply("/rest/v1/rpc/kitna_sync",syncBody(fixture.book,updated)),
            Reply("/rest/v1/rpc/kitna_status","""{"ready":true,"schemaVersion":3}"""),Reply("/rest/v1/rpc/kitna_friends",peers()),Reply("/rest/v1/rpc/kitna_group_invitations","[]"),Reply("/rest/v1/rpc/kitna_sync",syncBody(fixture.book,updated,false)),
            Reply("/rest/v1/rpc/kitna_status","""{"ready":true,"schemaVersion":3}"""),Reply("/rest/v1/rpc/kitna_friends",peers(false)),Reply("/rest/v1/rpc/kitna_group_invitations","[]"),Reply("/rest/v1/rpc/kitna_sync",syncBody(fixture.book,updated,false)))
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val store=LocalStore(context);store.load();store.replace(fixture.book)
        try {
            val cloud=cloud(store,scope,network)
            cloud.sync().getOrThrow()
            val saved=store.book.value!!
            assertTrue(saved.pendingChanges.isEmpty())
            assertEquals("Weekend synced",saved.groups.first { it.id=="trip" }.name)
            val queuedBillId=fixture.book.expenses.first { it.notes=="Upload this unrelated bill" }.id
            assertEquals("Upload this unrelated bill",saved.expenses.first { it.id==queuedBillId }.notes)
            assertEquals(fixture.history,saved.expenses.first { it.id==fixture.history.id })
            assertEquals(fixture.book.settlements,saved.settlements)
            assertEquals(fixture.book.revisions.filter { it.expense.groupId=="history" },saved.revisions.filter { it.expense.groupId=="history" })
            assertEquals(fixture.book.comments,saved.comments)
            assertEquals(fixture.book.groups.first { it.id=="history" }.members,saved.groups.first { it.id=="history" }.members)
            assertEquals(fixture.book.people.size,saved.people.size)
            assertEquals("",saved.people.first { it.id=="historical" }.accountId)
            assertEquals(friend,saved.people.first { it.id=="registered" }.accountId)
            assertEquals(healthyFriend,saved.people.first { it.id=="sam" }.accountId)
            assertEquals("historical",cloud.state.value.friendConnectionIssues.single().localPersonId)
            assertEquals("conflicting-invite",cloud.state.value.friendConnectionIssues.single().invitationId)
            assertTrue(cloud.state.value.friendClaims.isEmpty())
            cloud.sync().getOrThrow()
            assertEquals(1,cloud.state.value.friendConnectionIssues.size)
            assertEquals(1,network.calls.count { it.endsWith("kitna_apply") })
            cloud.sync().getOrThrow()
            assertTrue(cloud.state.value.friendConnectionIssues.isEmpty())
            assertTrue(network.remaining.isEmpty())
        } finally { scope.cancel();store.close() }
    }
    @Test fun ambiguousSharedSlotsStaySeparateWhileUnrelatedExpensesAndSnapshotsSynchronize() = runBlocking { verifyIsolation(true) }
    @Test fun repaymentsBetweenAliasesStayIntactWhileUnrelatedExpensesSynchronize() = runBlocking { verifyIsolation(false) }

    @Test fun networkFailuresAreStillReportedAndDoNotAcknowledgePendingExpenses() = runBlocking {
        val fixture=fixture(false)
        val network=Network(Reply("/rest/v1/rpc/kitna_status","""{"ready":true,"schemaVersion":3}"""),Reply("/rest/v1/rpc/kitna_friends","""{"code":"server_failure","message":"Service unavailable"}""",503))
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default);val store=LocalStore(context);store.load();store.replace(fixture.book)
        try {
            val cloud=cloud(store,scope,network)
            assertTrue(cloud.sync().isFailure)
            assertEquals(fixture.book,store.book.value)
            assertEquals(fixture.change,store.book.value!!.pendingChanges.single())
            assertTrue(cloud.state.value.message!!.contains("Service unavailable"))
            assertTrue(network.remaining.isEmpty())
        } finally { scope.cancel();store.close() }
    }
    @Test fun establishedAccountMismatchStillFailsWithoutMergingOrAcknowledgingRecords() = runBlocking {
        val fixture=fixture(false)
        val before=fixture.book.copy(people=fixture.book.people.map { if(it.id=="historical") it.copy(accountId="44444444-4444-4444-8444-444444444444") else it })
        context.getSharedPreferences("friend_connections",Context.MODE_PRIVATE).edit().putString("$sharingOwner:conflicting-invite","historical").commit()
        val network=Network(Reply("/rest/v1/rpc/kitna_status","""{"ready":true,"schemaVersion":3}"""),Reply("/rest/v1/rpc/kitna_friends",peers()))
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default);val store=LocalStore(context);store.load();store.replace(before)
        try {
            val cloud=cloud(store,scope,network)
            val result=cloud.sync()
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()!!.message!!.contains("another verified account"))
            assertEquals(before,store.book.value)
            assertTrue(cloud.state.value.friendConnectionIssues.isEmpty())
            assertTrue(network.remaining.isEmpty())
        } finally { scope.cancel();store.close() }
    }
}
