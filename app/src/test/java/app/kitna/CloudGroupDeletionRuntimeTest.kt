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
@Config(sdk=[28])
@LooperMode(LooperMode.Mode.PAUSED)
class CloudGroupDeletionRuntimeTest {
    private val context:Context get()=ApplicationProvider.getApplicationContext()
    @Before fun clear(){context.deleteDatabase("kitna.db");context.getSharedPreferences("friend_connections",Context.MODE_PRIVATE).edit().clear().commit()}
    private class Vault:CredentialVault {
        val values=mutableMapOf<String,String>()
        override fun read(name:String)=values[name]
        override fun write(name:String,value:String?){if(value==null)values.remove(name)else values[name]=value}
    }
    private class Network(val fixture:SharingFixture,val enabled:Boolean=true) {
        var snapshot=fixture.snapshot
        val mutations=mutableListOf<JsonObject>()
        fun open(url:URL):HttpURLConnection {
            val output=ByteArrayOutputStream()
            return object:HttpURLConnection(url) {
                override fun connect(){};override fun disconnect(){};override fun usingProxy()=false
                override fun getOutputStream():OutputStream=output
                override fun getResponseCode()=200
                override fun getInputStream():InputStream {
                    val body=when(url.path.substringAfterLast('/')) {
                        "kitna_status" -> """{"ready":true,"schemaVersion":3,"groupDeletionReady":$enabled}"""
                        "kitna_friends" -> """{"friends":[],"invitations":[]}"""
                        "kitna_group_invitations" -> "[]"
                        "kitna_sync" -> buildJsonObject{put("groups",JsonArray(emptyList()));put("memberGroupIds",JsonArray(listOf(JsonPrimitive(snapshot.group.id))))}.toString()
                        "kitna_set_group_deleted" -> {
                            val sent=Json.parseToJsonElement(output.toString("UTF-8")).jsonObject;mutations+=sent
                            snapshot=snapshot.copy(group=snapshot.group.copy(deleted=sent.getValue("p_deleted").jsonPrimitive.boolean,version=snapshot.group.version+1),revision=snapshot.revision+1)
                            SharedBooks.json.encodeToString(snapshot)
                        }
                        else -> error("Unexpected request ${url.path}")
                    }
                    return ByteArrayInputStream(body.toByteArray())
                }
            }
        }
    }
    private suspend fun coordinator(store:LocalStore,scope:CoroutineScope,network:Network):CloudCoordinator {
        val http=CloudHttp("https://deletion-test.supabase.co","sb_publishable_test",network::open)
        val auth=CloudAuth(context,http,Vault());auth.accept(AuthTokens("access","refresh",System.currentTimeMillis()/1000+3600,sharingSession))
        return CloudCoordinator(context,store,scope,CloudServices(http,auth)).also{it.initialize();it.sync().getOrThrow()}
    }
    @Test fun deleteAndRestoreUseCanonicalGroupAndVersionAndOnlyApplyAcknowledgedSnapshot()=runBlocking {
        val f=sharingFixture();val network=Network(f);val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val store=LocalStore(context)
        try{store.load();store.replace(f.accepted);val cloud=coordinator(store,scope,network)
            cloud.setGroupDeleted("trip",true).getOrThrow()
            assertTrue(store.book.value!!.groups.single().deleted)
            assertEquals(f.accepted.expenses,store.book.value!!.expenses)
            val sent=network.mutations.single()
            assertEquals(f.snapshot.group.id,sent.getValue("p_group_id").jsonPrimitive.content)
            assertEquals(f.snapshot.group.version,sent.getValue("p_expected_version").jsonPrimitive.long)
            assertEquals(f.snapshot.revision,sent.getValue("p_expected_revision").jsonPrimitive.long)
            cloud.setGroupDeleted("trip",false).getOrThrow()
            assertFalse(store.book.value!!.groups.single().deleted)
            assertEquals(f.accepted.expenses,store.book.value!!.expenses)
            assertEquals(f.snapshot.group.version+1,network.mutations.last().getValue("p_expected_version").jsonPrimitive.long)
            assertEquals(f.snapshot.revision+1,network.mutations.last().getValue("p_expected_revision").jsonPrimitive.long)
        }finally{scope.cancel();store.close()}
    }
    @Test fun unavailableServiceNeverPretendsToDeleteLocally()=runBlocking {
        val f=sharingFixture();val network=Network(f,false);val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val store=LocalStore(context)
        try{store.load();store.replace(f.accepted);val cloud=coordinator(store,scope,network)
            assertTrue(cloud.setGroupDeleted("trip",true).exceptionOrNull()!!.message!!.contains("service update"))
            assertTrue(network.mutations.isEmpty());assertEquals(f.accepted.groups,store.book.value!!.groups)
        }finally{scope.cancel();store.close()}
    }
    @Test fun pendingFinancialChangesBlockDeletionWithoutCallingTheServer()=runBlocking {
        val f=sharingFixture();val network=Network(f);val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val store=LocalStore(context)
        try{store.load();store.replace(f.accepted);val cloud=coordinator(store,scope,network)
            val draft=SharedBooks.queueChanges(f.accepted,BookActions.saveExpense(f.accepted,f.accepted.expenses.first().copy(notes="Unsent")),sharingOwner)
            store.replace(draft)
            assertTrue(cloud.setGroupDeleted("trip",true).isFailure);assertTrue(network.mutations.isEmpty())
            assertEquals(draft,store.book.value)
        }finally{scope.cancel();store.close()}
    }
}
