package app.kitna

import app.kitna.core.Person
import app.kitna.core.SharedBooks
import app.kitna.ui.confirmMemberEmailInvitations
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class GroupMemberInvitationRetryTest {
    @Test fun retrySkipsEveryAcknowledgedInvitationAfterALaterFailureAndStateReload() = runBlocking {
        val people = listOf(Person("first", "First", "first@example.com"), Person("second", "Second", "second@example.com"))
        val calls = mutableListOf<String>()
        var receipts = emptyMap<String, String>()
        val failed = runCatching {
            confirmMemberEmailInvitations(people, receipts, send = { person ->
                calls += person.id
                if (person.id == "second") Result.failure(IllegalStateException("offline")) else Result.success(Unit)
            }, onCompleted = { id, email -> receipts = receipts + (id to email) })
        }
        assertTrue(failed.isFailure)
        assertEquals(mapOf("first" to "first@example.com"), receipts)
        val restored = SharedBooks.json.decodeFromString<Map<String, String>>(SharedBooks.json.encodeToString(receipts))
        confirmMemberEmailInvitations(people, restored, send = { calls += it.id; Result.success(Unit) }, onCompleted = { id, email -> receipts = receipts + (id to email) })
        assertEquals(listOf("first", "second", "second"), calls)
        assertEquals(2, receipts.size)
    }

    @Test fun changedEmailIsANewInvitationAndDuplicateSelectionIsSentOnce() = runBlocking {
        val person = Person("first", "First", " NEW@Example.com ")
        val calls = mutableListOf<String>()
        val receipts = mutableMapOf("first" to "old@example.com")
        confirmMemberEmailInvitations(listOf(person, person), receipts, send = { calls += it.email; Result.success(Unit) }, onCompleted = { id, email -> receipts[id] = email })
        assertEquals(listOf("new@example.com"), calls)
        assertEquals("new@example.com", receipts[person.id])
    }
}
