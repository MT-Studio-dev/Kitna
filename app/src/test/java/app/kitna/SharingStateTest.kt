package app.kitna

import app.kitna.core.*
import app.kitna.data.*
import app.kitna.ui.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

internal val sharingOwner = "11111111-1111-4111-8111-111111111111"
internal val sharingSession = CloudSession(sharingOwner, "owner@example.com", "You")
internal data class SharingFixture(val local: Book, val accepted: Book, val snapshot: SharedSnapshot)
internal fun sharingFixture(): SharingFixture {
    val people = listOf(Person("self", "You"), Person("alex", "Alex"))
    val group = Group("trip", "Weekend", people.map { it.id })
    val expenses = listOf("Dinner", "Taxi", "Hotel").mapIndexed { index, name -> Expense("bill$index", group.id, name, 10000, mapOf("self" to 10000), mapOf("self" to 5000, "alex" to 5000)) }
    val local = Book(people = people, groups = listOf(group), expenses = expenses)
    val prepared = SharedBooks.prepareShare(local, group.id, sharingOwner)
    val change = prepared.pendingChanges.single()
    val payload = SharedBooks.json.parseToJsonElement(change.payload).jsonObject
    val link = prepared.sharedGroups.single()
    val snapshot = SharedSnapshot(SharedBooks.json.decodeFromJsonElement<RemoteGroup>(payload.getValue("p_group")).copy(ownerId = sharingOwner),
        people.map { RemoteParticipant(link.people.getValue(it.id), it.name, if (it.id == "self") sharingOwner else null) },
        payload.getValue("p_records").jsonArray.map { item -> val row = item.jsonObject; RemoteRecord(row.getValue("kind").jsonPrimitive.content, row.getValue("id").jsonPrimitive.content, row.getValue("payload").jsonObject, 1) },
        myParticipantId = link.myParticipantId, revision = 1)
    return SharingFixture(local, SharedBooks.applySnapshot(prepared, snapshot, sharingOwner, change.id), snapshot)
}

class SharingStateTest {
    @Test fun groupLinkAndGenericBusyNeverPretendANewEditHasBeenShared() {
        val fixture = sharingFixture()
        val bill = fixture.accepted.expenses.first()
        val queued = SharedBooks.queueChanges(fixture.accepted, BookActions.saveExpense(fixture.accepted, bill.copy(notes = "New edit")), sharingOwner)
        val cloud = CloudUiState(session = sharingSession, busy = true)
        assertEquals(ExpenseSharingLabel.OnPhone, expenseSharingState(queued, bill, cloud).label)
        assertEquals(ExpenseSharingLabel.Shared, expenseSharingState(queued, queued.expenses.first { it.id != bill.id }, cloud).label)
        val pending = queued.pendingChanges.single()
        assertEquals(ExpenseSharingLabel.Sharing, expenseSharingState(queued, bill, cloud.copy(activeChangeIds = setOf(pending.id))).label)
        assertEquals("Saved on this phone", expenseSavedMessage(fixture.local, bill.id, cloud))
        assertEquals("Expense shared", expenseSavedMessage(fixture.accepted, bill.id, cloud))
    }

    @Test fun retryIsOnlyOfferedForRecoverableAttemptFailuresAndNeverForConflicts() {
        val fixture = sharingFixture()
        val bill = fixture.accepted.expenses.first()
        val queued = SharedBooks.queueChanges(fixture.accepted, BookActions.saveExpense(fixture.accepted, bill.copy(notes = "Offline")), sharingOwner)
        val id = queued.pendingChanges.single().id
        val cloud = CloudUiState(session = sharingSession, waitingChangeIds = setOf(id), retryableChangeIds = setOf(id))
        assertEquals(ExpenseSharingState(ExpenseSharingLabel.Waiting, canRetry = true), expenseSharingState(queued, bill, cloud))
        val conflict = queued.copy(pendingChanges = queued.pendingChanges.map { it.copy(error = "Newer edit", conflict = true) })
        assertEquals(ExpenseSharingState(ExpenseSharingLabel.Attention, needsReview = true), expenseSharingState(conflict, bill, cloud))
        val revoked = queued.copy(sharedGroups = queued.sharedGroups.map { it.copy(revoked = true) })
        assertFalse(expenseSharingState(revoked, bill, cloud).canRetry)
        assertEquals(ExpenseSharingLabel.OnPhone, expenseSharingState(fixture.local, bill, cloud).label)
    }

    @Test fun onlyIncomingUnexpiredInvitationsCountAndMalformedExpiryIsNotTrusted() {
        val future = Instant.now().plusSeconds(3600).toString()
        val past = Instant.now().minusSeconds(3600).toString()
        val state = CloudUiState(session = sharingSession, friendInvitations = listOf(
            FriendInvitationStatus("in", "Rahul", "", true, "pending", future),
            FriendInvitationStatus("out", "Sam", "", false, "pending", future),
            FriendInvitationStatus("expired", "Alex", "", true, "pending", past),
            FriendInvitationStatus("bad", "Bad date", "", true, "pending", "invalid")),
            groupInvitations = listOf(GroupInvitationStatus("group", "Vrindavan", future), GroupInvitationStatus("old", "Old", past)))
        assertEquals(2, state.incomingInvitationCount)
        assertEquals(listOf("in"), state.incomingFriends.map { it.id })
        assertEquals(listOf("group"), state.incomingGroups.map { it.groupId })
    }
}
