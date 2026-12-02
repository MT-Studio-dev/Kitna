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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class MemberManagementCoordinatorRuntimeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    @Before fun clear() {
        context.deleteDatabase("kitna.db")
        context.getSharedPreferences("friend_connections",Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("pending_invitations",Context.MODE_PRIVATE).edit().clear().commit()
    }
    private class Vault : CredentialVault {
        private val values=mutableMapOf<String,String>()
        override fun read(name:String)=values[name]
        override fun write(name:String,value:String?) { if(value==null)values.remove(name) else values[name]=value }
    }
    private class Network(private val version:Int, private val snapshot:SharedSnapshot?, private val details:String?=null) {
        val calls=mutableListOf<Pair<String,ByteArrayOutputStream>>()
        fun open(url:URL):HttpURLConnection {
            val sent=ByteArrayOutputStream();calls+=url.path to sent
            val body=when(url.path.substringAfterLast('/')) {
                "kitna_status" -> """{"ready":true,"schemaVersion":$version}"""
                "kitna_friends" -> """{"friends":[],"invitations":[]}"""
                "kitna_group_invitations" -> "[]"
                "kitna_sync" -> buildJsonObject { put("groups",JsonArray(emptyList()));put("memberGroupIds",JsonArray(listOfNotNull(snapshot?.group?.id?.let(::JsonPrimitive)))) }.toString()
                "kitna_member_details" -> requireNotNull(details)
                "kitna_invite_email" -> SharedBooks.json.encodeToString(requireNotNull(snapshot))
                else -> error("Unexpected request ${url.path}")
            }
            return object:HttpURLConnection(url) {
                override fun connect() {};override fun disconnect() {};override fun usingProxy()=false
                override fun getOutputStream():OutputStream=sent
                override fun getResponseCode()=200
                override fun getInputStream():InputStream=ByteArrayInputStream(body.toByteArray())
            }
        }
    }
    private suspend fun cloud(store:LocalStore,scope:CoroutineScope,network:Network):CloudCoordinator {
        val http=CloudHttp("https://members-test.supabase.co","sb_publishable_test",network::open)
        val auth=CloudAuth(context,http,Vault())
        auth.accept(AuthTokens("access","refresh",System.currentTimeMillis()/1000+3600,sharingSession))
        return CloudCoordinator(context,store,scope,CloudServices(http,auth)).also { it.initialize() }
    }
    private suspend fun store(book:Book)=LocalStore(context).also { it.load();it.replace(book) }

    @Test fun protocolThreeFallbackNeverInventsPrivateEmailAndExistingTargetedInviteKeepsHistory()=runBlocking {
        val fixture=sharingFixture();val network=Network(3,fixture.snapshot)
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val store=store(fixture.accepted)
        try {
            val cloud=cloud(store,scope,network);cloud.sync().getOrThrow()
            val details=cloud.groupMemberDetails("trip","alex").getOrThrow()
            assertNull(details.email);assertTrue(details.canEditEmail);assertEquals("local",details.status)
            assertEquals(sharingSession.email,cloud.groupMemberDetails("trip","self").getOrThrow().email)
            assertFalse(network.calls.any { it.first.endsWith("kitna_member_details") })
            cloud.saveGroupMemberEmail("trip","alex"," Alex@Example.com ").getOrThrow()
            val request=SharedBooks.json.parseToJsonElement(network.calls.last { it.first.endsWith("kitna_invite_email") }.second.toString("UTF-8")).jsonObject
            assertEquals(fixture.accepted.sharedGroups.single().people.getValue("alex"),request.getValue("p_participant_id").jsonPrimitive.content)
            assertEquals("alex@example.com",request.getValue("p_email").jsonPrimitive.content)
            assertEquals(fixture.accepted.expenses,store.book.value!!.expenses)
            assertEquals(fixture.accepted.sharedGroups.single().people,store.book.value!!.sharedGroups.single().people)
        } finally { scope.cancel();store.close() }
    }

    @Test fun protocolFourReadsOnlyTheOpenedMemberAndLinkedAccountsCannotBeReassigned()=runBlocking {
        val fixture=sharingFixture();val participant=fixture.snapshot.participants.single { it.userId==null }
        val snapshot=fixture.snapshot.copy(participants=fixture.snapshot.participants.map { if(it.id==participant.id)it.copy(userId="22222222-2222-4222-8222-222222222222") else it })
        val accepted=SharedBooks.applySnapshot(fixture.accepted,snapshot,sharingOwner)
        val details="""{"participantId":"${participant.id}","email":null,"emailSource":null,"canEditEmail":false,"status":"joined"}"""
        val network=Network(4,snapshot,details);val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val store=store(accepted)
        try {
            val cloud=cloud(store,scope,network);cloud.sync().getOrThrow()
            assertTrue(cloud.state.value.memberDetailsReady);assertTrue(cloud.state.value.inactiveParticipantsReady)
            assertEquals("joined",cloud.memberDetails("trip","alex").getOrThrow().status)
            assertEquals(1,network.calls.count { it.first.endsWith("kitna_member_details") })
            assertTrue(cloud.saveGroupMemberEmail("trip","alex","other@example.com").isFailure)
            assertFalse(network.calls.any { it.first.endsWith("kitna_invite_email") })
            assertEquals(accepted.expenses,store.book.value!!.expenses)
        } finally { scope.cancel();store.close() }
    }

    @Test fun legacyBackendCannotReactivateRemovedHistoryFromNewOrAlreadyQueuedShares()=runBlocking {
        val fixture=sharingFixture();val local=fixture.local.copy(groups=fixture.local.groups.map { it.copy(inactiveMembers=setOf("alex")) })
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val store=store(local);val network=Network(3,null)
        try {
            val cloud=cloud(store,scope,network)
            assertTrue(cloud.shareGroup("trip").isFailure)
            assertTrue(network.calls.isEmpty());assertEquals(local,store.book.value)
            val queued=SharedBooks.prepareShare(local,"trip",sharingOwner)
            store.replace(queued)
            assertTrue(cloud.sync().isFailure)
            assertFalse(network.calls.any { it.first.endsWith("kitna_share_group") })
            assertEquals(queued.pendingChanges,store.book.value!!.pendingChanges)
            assertEquals(setOf("alex"),store.book.value!!.groups.single().inactiveMembers)
            assertEquals(local.expenses,store.book.value!!.expenses)
        } finally { scope.cancel();store.close() }
    }
}
