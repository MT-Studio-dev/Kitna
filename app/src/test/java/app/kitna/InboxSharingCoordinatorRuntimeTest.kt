package app.kitna

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.kitna.core.*
import app.kitna.data.*
import app.kitna.ui.*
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
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class InboxSharingCoordinatorRuntimeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    @Before fun clean() { context.deleteDatabase("kitna.db"); context.getSharedPreferences("friend_connections", Context.MODE_PRIVATE).edit().clear().commit(); context.getSharedPreferences("pending_invitations", Context.MODE_PRIVATE).edit().clear().commit() }
    private class Vault : CredentialVault {
        private val entries = mutableMapOf<String, String>()
        override fun read(name: String) = entries[name]
        override fun write(name: String, value: String?) { if (value == null) entries.remove(name) else entries[name] = value }
    }
    private data class Reply(val path: String, val body: String, val offline: Boolean = false, val whenRead: (() -> Unit)? = null)
    private class Network(vararg replies: Reply) {
        val remaining = ArrayDeque(replies.toList())
        val calls = mutableListOf<String>()
        fun open(url: URL): HttpURLConnection {
            val reply = synchronized(this) { check(remaining.isNotEmpty()) { "Unexpected request ${url.path}" }; remaining.removeFirst().also { assertEquals(it.path, url.path); calls += url.path } }
            return object : HttpURLConnection(url) {
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy() = false
                override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                override fun getResponseCode(): Int { reply.whenRead?.invoke(); if (reply.offline) throw IOException("Offline"); return 200 }
                override fun getInputStream(): InputStream = ByteArrayInputStream(reply.body.toByteArray())
            }
        }
    }
    private suspend fun cloud(store: LocalStore, scope: CoroutineScope, network: Network): CloudCoordinator {
        val http = CloudHttp("https://inbox-test.supabase.co", "sb_publishable_test", network::open)
        val auth = CloudAuth(context, http, Vault())
        auth.accept(AuthTokens("test-access", "test-refresh", System.currentTimeMillis()/1000+3600, sharingSession))
        return CloudCoordinator(context, store, scope, CloudServices(http, auth)).also { it.initialize() }
    }
    private suspend fun store(book: Book) = LocalStore(context).also { it.load(); it.replace(book) }
    private fun syncBody(snapshot: SharedSnapshot? = null) = buildJsonObject {
        put("groups", JsonArray(emptyList())); put("memberGroupIds", JsonArray(listOfNotNull(snapshot?.group?.id?.let(::JsonPrimitive))))
    }.toString()
    private fun accepted(snapshot: SharedSnapshot, change: SharedChange): SharedSnapshot = snapshot.copy(records = snapshot.records.map { if (it.id == change.entityId) it.copy(payload = SharedBooks.json.parseToJsonElement(change.payload).jsonObject, version = change.expectedVersion+1) else it }, revision = snapshot.revision+1)

    @Test fun foregroundAndManualRefreshShareOnePassAndRefreshBothInboxKinds() = runBlocking {
        val future = Instant.now().plusSeconds(3600)
        val reached = CountDownLatch(1); val release = CountDownLatch(1)
        val network = Network(
            Reply("/rest/v1/rpc/kitna_status", """{"ready":true,"schemaVersion":3}""", whenRead = { reached.countDown(); check(release.await(5,TimeUnit.SECONDS)) }),
            Reply("/rest/v1/rpc/kitna_friends", """{"friends":[],"invitations":[{"id":"friend-invite","name":"Rahul","incoming":true,"status":"pending","expiresAt":"$future"}]}"""),
            Reply("/rest/v1/rpc/kitna_group_invitations", """[{"groupId":"group-invite","name":"Vrindavan","expiresAt":"$future"}]"""),
            Reply("/rest/v1/rpc/kitna_sync", syncBody()),
            Reply("/rest/v1/rpc/kitna_status", """{"ready":true,"schemaVersion":3}"""),
            Reply("/rest/v1/rpc/kitna_friends", """{"friends":[],"invitations":[]}"""),
            Reply("/rest/v1/rpc/kitna_group_invitations", "[]"), Reply("/rest/v1/rpc/kitna_sync", syncBody()))
        val scope = CoroutineScope(SupervisorJob()+Dispatchers.Default); val store = store(Book())
        try {
            val cloud = cloud(store,scope,network)
            cloud.setForeground(true); assertTrue(reached.await(5,TimeUnit.SECONDS))
            val joined = async(start = CoroutineStart.UNDISPATCHED) { cloud.sync() }
            release.countDown(); joined.await().getOrThrow(); cloud.setForeground(false)
            assertEquals(2,cloud.state.value.incomingInvitationCount)
            assertTrue(cloud.state.value.inboxLoaded)
            assertEquals(4,network.calls.size)
            cloud.sync().getOrThrow()
            assertEquals(0,cloud.state.value.incomingInvitationCount)
            assertTrue(network.remaining.isEmpty())
        } finally { release.countDown(); scope.cancel(); store.close() }
    }

    @Test fun offlineAttemptKeepsDurableEditThenRetryAcknowledgesOnlyItsActualVersion() = runBlocking {
        val fixture = sharingFixture(); val bill = fixture.accepted.expenses.first()
        val queued = SharedBooks.queueChanges(fixture.accepted,BookActions.saveExpense(fixture.accepted,bill.copy(notes="Offline edit")),sharingOwner)
        val change = queued.pendingChanges.single(); val updated = accepted(fixture.snapshot,change)
        val duringAttempt = AtomicReference<ExpenseSharingLabel>()
        lateinit var cloud: CloudCoordinator
        val store = store(queued)
        val network = Network(
            Reply("/rest/v1/rpc/kitna_status","""{"ready":true,"schemaVersion":2}"""),
            Reply("/rest/v1/rpc/kitna_apply","{}", offline=true, whenRead={ duringAttempt.set(expenseSharingState(store.book.value!!,bill,cloud.state.value).label) }),
            Reply("/rest/v1/rpc/kitna_status","""{"ready":true,"schemaVersion":2}"""),
            Reply("/rest/v1/rpc/kitna_apply",SharedBooks.json.encodeToString(updated)), Reply("/rest/v1/rpc/kitna_sync",syncBody(updated)))
        val scope = CoroutineScope(SupervisorJob()+Dispatchers.Default)
        try {
            cloud = cloud(store,scope,network)
            assertTrue(cloud.sync().isFailure)
            assertEquals(ExpenseSharingLabel.Sharing,duringAttempt.get())
            assertEquals(ExpenseSharingState(ExpenseSharingLabel.Waiting,canRetry=true),expenseSharingState(store.book.value!!,bill,cloud.state.value))
            val reopened = LocalStore(context)
            try { reopened.load(); assertEquals(change,reopened.book.value!!.pendingChanges.single()); assertEquals("Offline edit",reopened.book.value!!.expenses.find { it.id==bill.id }!!.notes) } finally { reopened.close() }
            cloud.sync().getOrThrow()
            assertTrue(store.book.value!!.pendingChanges.isEmpty())
            assertEquals(ExpenseSharingLabel.Shared,expenseSharingState(store.book.value!!,bill,cloud.state.value).label)
            assertFalse(expenseSharingState(store.book.value!!,bill,cloud.state.value).canRetry)
        } finally { scope.cancel(); store.close() }
    }

    @Test fun explicitFriendAndGroupAcceptanceImmediatelyRemoveTheirCachedInboxRows() = runBlocking {
        val fixture = sharingFixture()
        val friendId = "22222222-2222-4222-8222-222222222222"
        val snapshot = fixture.snapshot.copy(group = fixture.snapshot.group.copy(ownerId = friendId), participants = fixture.snapshot.participants.map { if (it.id != fixture.snapshot.myParticipantId) it.copy(userId = friendId) else it })
        val peer = """{"id":"friend-invite","userId":"$friendId","name":"Alex","email":"alex@example.com","status":"accepted"}"""
        val network = Network(
            Reply("/rest/v1/rpc/kitna_status","""{"ready":true,"schemaVersion":3}"""),
            Reply("/rest/v1/rpc/kitna_friends","""{"friends":[],"invitations":[{"id":"friend-invite","name":"Alex","incoming":true,"status":"pending"}]}"""),
            Reply("/rest/v1/rpc/kitna_group_invitations","""[{"groupId":"${snapshot.group.id}","name":"Weekend"}]"""), Reply("/rest/v1/rpc/kitna_sync",syncBody()),
            Reply("/rest/v1/rpc/kitna_accept_friend_email",peer), Reply("/rest/v1/rpc/kitna_friends","""{"friends":[$peer],"invitations":[]}"""),
            Reply("/rest/v1/rpc/kitna_accept_group_email",SharedBooks.json.encodeToString(snapshot)))
        val scope = CoroutineScope(SupervisorJob()+Dispatchers.Default); val store = store(Book())
        try {
            val cloud = cloud(store,scope,network)
            cloud.sync().getOrThrow(); assertEquals(2,cloud.state.value.incomingInvitationCount)
            cloud.acceptFriendInvitation(invitationId="friend-invite").getOrThrow()
            assertEquals(1,cloud.state.value.incomingInvitationCount)
            assertTrue(cloud.state.value.incomingFriends.isEmpty())
            cloud.acceptGroupEmail(snapshot.group.id).getOrThrow()
            assertEquals(0,cloud.state.value.incomingInvitationCount)
            assertEquals(store.book.value!!.groups.single().id,cloud.state.value.openGroupId)
            assertEquals(3,store.book.value!!.expenses.size)
            assertTrue(network.remaining.isEmpty())
        } finally { scope.cancel();store.close() }
    }

    @Test fun aSaveAfterTheCapturedBatchGetsOneFollowUpPassWithoutAnotherPollingLoop() = runBlocking {
        val fixture = sharingFixture(); val firstBill = fixture.accepted.expenses.first()
        val queued = SharedBooks.queueChanges(fixture.accepted,BookActions.saveExpense(fixture.accepted,firstBill.copy(notes="First")),sharingOwner)
        val first = queued.pendingChanges.single(); val firstAccepted = accepted(fixture.snapshot,first)
        val reached = CountDownLatch(1); val release = CountDownLatch(1)
        val network = Network(
            Reply("/rest/v1/rpc/kitna_status","""{"ready":true,"schemaVersion":2}"""),
            Reply("/rest/v1/rpc/kitna_apply",SharedBooks.json.encodeToString(firstAccepted),whenRead={reached.countDown();check(release.await(5,TimeUnit.SECONDS))}),
            Reply("/rest/v1/rpc/kitna_sync",syncBody(firstAccepted)),
            Reply("/rest/v1/rpc/kitna_status","""{"ready":true,"schemaVersion":2}"""),
            Reply("/rest/v1/rpc/kitna_apply","DYNAMIC"), Reply("/rest/v1/rpc/kitna_sync",syncBody(firstAccepted)))
        val scope = CoroutineScope(SupervisorJob()+Dispatchers.Default); val store = store(queued)
        try {
            val cloud = cloud(store,scope,network)
            val running = async(start = CoroutineStart.UNDISPATCHED) { cloud.sync() }
            assertTrue(reached.await(5,TimeUnit.SECONDS))
            store.update { current -> SharedBooks.queueChanges(current,BookActions.saveExpense(current,current.expenses.first { it.id==firstBill.id }.copy(notes="Later save")),sharingOwner) }
            val later = store.book.value!!.pendingChanges.last()
            val laterAccepted = accepted(firstAccepted,later)
            synchronized(network) { val tail = network.remaining.toMutableList(); val index = tail.indexOfFirst { it.body=="DYNAMIC" }; tail[index] = tail[index].copy(body=SharedBooks.json.encodeToString(laterAccepted)); network.remaining.clear(); network.remaining.addAll(tail) }
            cloud.requestSync()
            release.countDown(); running.await().getOrThrow()
            withTimeout(5000) { while (store.book.value!!.pendingChanges.isNotEmpty()) delay(10) }
            assertEquals(2,network.calls.count { it.endsWith("kitna_apply") })
            assertEquals("Later save",store.book.value!!.expenses.first { it.id==firstBill.id }.notes)
            assertTrue(network.remaining.isEmpty())
        } finally { release.countDown();scope.cancel();store.close() }
    }

    @Test fun invitationReceivedDuringBlockedStatusStaysLiveAfterSyncAndRestart() = runBlocking {
        val token = "ab".repeat(32)
        val reached = CountDownLatch(1); val release = CountDownLatch(1)
        val network = Network(Reply("/rest/v1/rpc/kitna_status", """{"ready":true,"schemaVersion":2}""", whenRead = { reached.countDown();check(release.await(5,TimeUnit.SECONDS)) }),
            Reply("/rest/v1/rpc/kitna_sync",syncBody()))
        val scope = CoroutineScope(SupervisorJob()+Dispatchers.Default);val store = store(Book())
        try {
            val cloud = cloud(store,scope,network)
            val running = async(start = CoroutineStart.UNDISPATCHED) { cloud.sync() }
            assertTrue(reached.await(5,TimeUnit.SECONDS))
            cloud.receive(Uri.parse(InvitationLinks.url("friend",token)))
            assertEquals(token,cloud.state.value.pendingInvite)
            release.countDown();running.await().getOrThrow()
            assertEquals(token,cloud.state.value.pendingInvite)
            assertEquals("friend",cloud.state.value.pendingInviteKind)
            assertFalse(cloud.state.value.busy)
            val reopened = cloud(store,scope,Network())
            assertEquals(token,reopened.state.value.pendingInvite)
            assertEquals("friend",reopened.state.value.pendingInviteKind)
        } finally { release.countDown();scope.cancel();store.close() }
    }

    @Test fun completingAnOldAcceptanceCannotDismissANewerPendingInvitation() = runBlocking {
        val oldToken = "ab".repeat(32);val newToken = "cd".repeat(32)
        val reached = CountDownLatch(1);val release = CountDownLatch(1)
        val peer = """{"id":"old-invite","userId":"22222222-2222-4222-8222-222222222222","name":"Alex","email":"alex@example.com","status":"accepted"}"""
        val network = Network(Reply("/rest/v1/rpc/kitna_accept_friend_invite",peer,whenRead={reached.countDown();check(release.await(5,TimeUnit.SECONDS))}),
            Reply("/rest/v1/rpc/kitna_friends","""{"friends":[$peer],"invitations":[]}"""))
        val scope = CoroutineScope(SupervisorJob()+Dispatchers.Default);val store = store(Book())
        try {
            val cloud = cloud(store,scope,network)
            cloud.receive(Uri.parse(InvitationLinks.url("friend",oldToken)))
            val accepting = async(start=CoroutineStart.UNDISPATCHED) { cloud.acceptFriendInvitation(token=oldToken) }
            assertTrue(reached.await(5,TimeUnit.SECONDS))
            cloud.receive(Uri.parse(InvitationLinks.url("group",newToken)))
            release.countDown();accepting.await().getOrThrow()
            assertEquals(newToken,cloud.state.value.pendingInvite)
            assertEquals("group",cloud.state.value.pendingInviteKind)
            val reopened = cloud(store,scope,Network())
            assertEquals(newToken,reopened.state.value.pendingInvite)
            assertEquals("group",reopened.state.value.pendingInviteKind)
        } finally { release.countDown();scope.cancel();store.close() }
    }
}
