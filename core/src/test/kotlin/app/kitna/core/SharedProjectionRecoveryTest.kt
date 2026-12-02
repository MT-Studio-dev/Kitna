package app.kitna.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SharedProjectionRecoveryTest {
    private val owner = "11111111-1111-4111-8111-111111111111"
    private val friend = "22222222-2222-4222-8222-222222222222"
    private val joinedSlot = "33333333-3333-4333-8333-333333333333"
    private val unknownSlot = "44444444-4444-4444-8444-444444444444"
    private val json = SharedBooks.json
    private data class Fixture(val local: Book, val snapshot: SharedSnapshot)

    private fun fixture(): Fixture {
        val group = Group("trip", "Trip", listOf("self", "rahul"))
        val expense = Expense("bill", group.id, "Dinner", 10001, mapOf("self" to 10001), mapOf("self" to 5000, "rahul" to 5001), splitMode = "Equal")
        val local = Book(people = listOf(Person("self", "You"), Person("rahul", "Rahul", accountId = friend)), groups = listOf(group), expenses = listOf(expense),
            settlements = listOf(Settlement("paid", group.id, "rahul", "self", 1000)), comments = listOf(Comment("comment", expense.id, "Thanks", time = 10, authorId = "rahul")),
            revisions = listOf(ExpenseRevision("before", expense.copy(description = "Earlier dinner"), "Before edit", time = 5)))
        val prepared = SharedBooks.prepareShare(local, group.id, owner)
        val payload = json.parseToJsonElement(prepared.pendingChanges.single().payload).jsonObject
        val rows = payload.getValue("p_records").jsonArray.map { it.jsonObject }
        val snapshot = SharedSnapshot(
            group = json.decodeFromJsonElement<RemoteGroup>(payload.getValue("p_group")).copy(ownerId = owner),
            participants = payload.getValue("p_participants").jsonArray.map { item -> val row = item.jsonObject; RemoteParticipant(row.getValue("id").jsonPrimitive.content, row.getValue("name").jsonPrimitive.content, if (row["isSelf"]?.jsonPrimitive?.boolean == true) owner else null) },
            records = rows.filter { it.getValue("kind").jsonPrimitive.content != "revision" }.map { RemoteRecord(it.getValue("kind").jsonPrimitive.content, it.getValue("id").jsonPrimitive.content, it.getValue("payload").jsonObject, 1) },
            revisions = rows.filter { it.getValue("kind").jsonPrimitive.content == "revision" }.map { row -> val revision = json.decodeFromJsonElement<ExpenseRevision>(row.getValue("payload")); RemoteRevision(revision.id, revision.expense, revision.reason, revision.time) },
            myParticipantId = prepared.sharedGroups.single().myParticipantId, revision = 1)
        return Fixture(SharedBooks.applySnapshot(prepared, snapshot, owner, prepared.pendingChanges.single().id), snapshot)
    }

    @Test fun aJoinedAccountCannotOverwriteItsSeparateHistoricalParticipantMapping() {
        val (local, original) = fixture()
        val draft = BookActions.saveExpense(local, local.expenses.single().copy(notes = "Keep my offline draft"))
        val queued = SharedBooks.queueChanges(local, draft, owner)
        val historical = original.participants.single { it.id != original.myParticipantId }
        // The same verified friend joins a general invite instead of claiming the old slot.
        val updated = original.copy(participants = listOf(RemoteParticipant(joinedSlot, "Rahul", friend)) + original.participants, revision = 2)
        val projected = SharedBooks.applySnapshot(queued, updated, owner)
        val link = projected.sharedGroups.single()
        assertEquals(historical.id, link.people["rahul"])
        val joinedLocal = link.people.entries.single { it.value == joinedSlot }.key
        assertNotEquals("rahul", joinedLocal)
        assertEquals(friend, link.userIds[joinedLocal])
        assertEquals(1, projected.people.count { it.accountId == friend })
        assertEquals(queued.expenses.single(), projected.expenses.single())
        assertEquals(queued.settlements.single(), projected.settlements.single())
        assertEquals("rahul", projected.comments.single().authorId)
        // The server supplies authoritative revision history; the unaccepted offline edit is
        // retained in its original queued payload rather than asserted as another server revision.
        assertEquals(local.revisions.single(), projected.revisions.single())
        assertEquals(queued.pendingChanges, projected.pendingChanges)
        assertEquals(Accounting.friendBalances(queued).getValue("rahul"), Accounting.friendBalances(projected).getValue("rahul"))
        BookValidation.validate(projected)
        val reordered = SharedBooks.applySnapshot(queued, updated.copy(participants = updated.participants.asReversed()), owner)
        assertEquals(link.people, reordered.sharedGroups.single().people)
    }

    @Test fun freshProjectionKeepsInactiveAndJoinedSlotsSeparateEvenForOneAccount() {
        val (local, original) = fixture()
        val historical = original.participants.single { it.id != original.myParticipantId }
        val remote = original.copy(participants = original.participants.map { if (it.id == historical.id) it.copy(active = false, userId = friend) else it } + RemoteParticipant(joinedSlot, "Rahul", friend))
        val fresh = SharedBooks.applySnapshot(Book(people = local.people), remote, owner)
        val link = fresh.sharedGroups.single()
        val joinedLocal = link.people.entries.single { it.value == joinedSlot }.key
        val historicalLocal = link.people.entries.single { it.value == historical.id }.key
        assertEquals("rahul", joinedLocal)
        assertNotEquals(joinedLocal, historicalLocal)
        assertEquals(setOf(historicalLocal), fresh.groups.single().inactiveMembers)
        assertEquals(1, fresh.people.count { it.accountId == friend })
        assertEquals(setOf(joinedSlot, historical.id, original.myParticipantId), link.people.values.toSet())
        BookValidation.validate(fresh)
        val portable = SharedBooks.portable(fresh)
        assertEquals(fresh.groups.single().inactiveMembers, portable.groups.single().inactiveMembers)
    }

    @Test fun anUnknownServerParticipantFailsWithARecoverableMessageWithoutChangingCachedDrafts() {
        val (local, snapshot) = fixture()
        val queued = SharedBooks.queueChanges(local, BookActions.saveExpense(local, local.expenses.single().copy(notes = "Draft survives")), owner)
        val record = snapshot.records.single { it.kind == "expense" }
        val brokenExpense = json.decodeFromJsonElement<Expense>(record.payload).copy(payers = mapOf(unknownSlot to 10001))
        val broken = snapshot.copy(records = snapshot.records.map { if (it.id == record.id) it.copy(payload = json.encodeToJsonElement(brokenExpense).jsonObject) else it })
        val failure = runCatching { SharedBooks.applySnapshot(queued, broken, owner, queued.pendingChanges.single().id) }.exceptionOrNull()
        assertTrue(failure is SharedMappingFailure)
        assertTrue(failure!!.message.orEmpty().contains("pending changes are kept"))
        assertFalse(failure.message.orEmpty().contains(unknownSlot))
        assertEquals("Draft survives", queued.expenses.single().notes)
        assertEquals(1, queued.pendingChanges.size)
        assertEquals(1L, queued.pendingChanges.single().expectedVersion)
    }

    @Test fun anUnprojectablePendingParticipantIsRetainedRatherThanDiscardedOrAcknowledged() {
        val (local, snapshot) = fixture()
        val queued = SharedBooks.queueChanges(local, BookActions.saveExpense(local, local.expenses.single().copy(notes = "Original draft")), owner)
        val command = queued.pendingChanges.single()
        val raw = json.decodeFromString<Expense>(command.payload)
        val unsupported = command.copy(payload = json.encodeToString(raw.copy(shares = mapOf(unknownSlot to raw.amount))))
        val before = queued.copy(pendingChanges = listOf(unsupported))
        assertTrue(runCatching { SharedBooks.applySnapshot(before, snapshot, owner) }.exceptionOrNull() is SharedMappingFailure)
        assertEquals(listOf(unsupported), before.pendingChanges)
        assertEquals("Original draft", before.expenses.single().notes)
    }

    @Test fun staleUnreferencedRosterMetadataIsRebuiltFromTheAuthorizedSnapshot() {
        val (local, snapshot) = fixture()
        val extra = Person("old-local", "Old member")
        val stale = local.copy(people = local.people + extra, groups = local.groups.map { it.copy(members = it.members + extra.id) },
            sharedGroups = local.sharedGroups.map { it.copy(people = it.people + (extra.id to unknownSlot), userIds = it.userIds + (extra.id to friend), needsRefresh = true) })
        BookValidation.validate(stale)
        val repaired = SharedBooks.applySnapshot(stale, snapshot, owner)
        assertFalse(repaired.sharedGroups.single().needsRefresh)
        assertFalse(repaired.sharedGroups.single().people.containsKey(extra.id))
        assertEquals(local.expenses, repaired.expenses)
        assertEquals(local.settlements, repaired.settlements)
        assertEquals(local.groups.single().members, repaired.groups.single().members)
        BookValidation.validate(repaired)
    }
}
