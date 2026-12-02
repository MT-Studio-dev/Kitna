package app.kitna.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ListRemovalTest {
    private val group = Group("trip", "Trip", listOf("self", "alex"))
    private val bill = Expense("bill", group.id, "Dinner", 1000, mapOf("self" to 1000), mapOf("self" to 500, "alex" to 500))
    private fun fixture() = Book(people = listOf(Person("self", "You"), Person("alex", "Alex")), groups = listOf(group), expenses = listOf(bill),
        settlements = listOf(Settlement("payment", group.id, "alex", "self", 500)),
        comments = listOf(Comment("comment", bill.id, "Thanks", authorId = "alex")), revisions = listOf(ExpenseRevision("revision", bill.copy(notes = "Earlier"), "Before edit")))
    private fun checked(book: Book) = book.also(BookValidation::validate)
    private fun rejected(block: () -> Unit) { assertTrue(runCatching(block).exceptionOrNull() is IllegalArgumentException) }

    @Test fun removingSettledFriendPreservesAllHistoricalIdentitiesAndCanBeRestored() {
        val before = checked(fixture())
        val removed = checked(BookActions.deletePerson(before, "alex"))
        assertTrue(removed.people.last().hiddenFromFriends)
        assertTrue(removed.visibleFriends().isEmpty())
        assertEquals(before.groups, removed.groups); assertEquals(before.expenses, removed.expenses)
        assertEquals(before.settlements, removed.settlements); assertEquals(before.comments, removed.comments); assertEquals(before.revisions, removed.revisions)
        assertEquals(before.people, checked(BookActions.restorePerson(removed, "alex")).people)
        assertEquals(removed, BookActions.deletePerson(removed, "alex"))
        assertEquals(removed, checked(Json.decodeFromString<Book>(Json.encodeToString(removed))))
    }

    @Test fun opposingGroupDebtsCannotDisguiseUnsettledFriendshipAndNewDebtReappears() {
        val other = group.copy(id = "other", name = "Other")
        val opposite = bill.copy(id = "opposite", groupId = other.id, payers = mapOf("alex" to 1000))
        val opposing = fixture().copy(groups = listOf(group, other), expenses = listOf(bill, opposite), settlements = emptyList())
        assertEquals(0L, Accounting.friendBalances(opposing).getValue("alex"))
        assertNotNull(BookActions.friendRemovalProblem(opposing, "alex")); rejected { BookActions.deletePerson(opposing, "alex") }
        val removed = BookActions.deletePerson(fixture(), "alex")
        val reopened = checked(BookActions.deleteSettlement(removed, "payment"))
        assertTrue(reopened.people.last().hiddenFromFriends)
        assertEquals(listOf("alex"), reopened.visibleFriends().map { it.id })
        assertNotNull(BookActions.friendRemovalProblem(reopened, "alex"))
        rejected { BookActions.deletePerson(fixture(), "self") }
    }

    @Test fun friendWithOnlyThirdPartyObligationsCanBeRemovedWithoutChangingTheirGroup() {
        val people = fixture().people + Person("sam", "Sam")
        val thirdParty = group.copy(members = listOf("self", "alex", "sam"), simplifyDebts = false)
        val before = Book(people = people, groups = listOf(thirdParty), expenses = listOf(bill.copy(payers = mapOf("sam" to 1000), shares = mapOf("alex" to 1000))))
        assertNull(BookActions.friendRemovalProblem(before, "alex"))
        val after = checked(BookActions.deletePerson(before, "alex"))
        assertEquals(Accounting.transfers(before, group.id), Accounting.transfers(after, group.id))
    }

    @Test fun groupDeletionRetainsAllRecordsAndDebtButExcludesItFromActiveTotalsUntilRestored() {
        val before = fixture().copy(settlements = emptyList())
        val deleted = checked(BookActions.deleteGroup(before, group.id))
        assertTrue(deleted.groups.single().deleted)
        assertEquals(before.expenses, deleted.expenses); assertEquals(before.revisions, deleted.revisions); assertEquals(before.comments, deleted.comments)
        assertEquals(0L, Accounting.friendBalances(deleted).getValue("alex"))
        assertTrue(FriendSettlements.basis(deleted, "alex").isEmpty())
        assertTrue(deleted.activeGroups().isEmpty()); assertTrue(deleted.activeExpenses().isEmpty())
        assertEquals(Accounting.balances(before, group.id), Accounting.balances(deleted, group.id))
        assertFalse(BookSearch.group(deleted, deleted.groups.single(), "Trip")); assertFalse(BookSearch.expense(deleted, bill, "Dinner"))
        assertTrue(BookExport.csv(deleted).contains("deleted group"))
        rejected { BookActions.saveExpense(deleted, bill.copy(description = "Changed")) }
        rejected { BookActions.saveSettlement(deleted, Settlement(groupId = group.id, from = "alex", to = "self", amount = 500)) }
        rejected { BookActions.archive(deleted, deleted.groups.single()) }; rejected { TripReports.budget(deleted, group.id) }
        val restored = checked(BookActions.restoreGroup(deleted, group.id))
        assertEquals(before.groups, restored.groups); assertEquals(Accounting.friendBalances(before), Accounting.friendBalances(restored))
        assertEquals(deleted, checked(Json.decodeFromString<Book>(Json.encodeToString(deleted))))
    }

    @Test fun legacyDefaultsAndMergesPreserveUserRemovalChoice() {
        val legacy = Json.decodeFromString<Book>("""{"people":[{"id":"self","name":"You"},{"id":"alex","name":"Alex"}],"groups":[{"id":"trip","name":"Trip","members":["self","alex"]}]}""")
        assertFalse(legacy.people.last().hiddenFromFriends); assertFalse(legacy.groups.single().deleted)
        val hidden = legacy.copy(people = legacy.people.map { if (it.id == "alex") it.copy(hiddenFromFriends = true) else it } + Person("alias", "Alias", hiddenFromFriends = true))
        assertTrue(BookActions.mergePeople(hidden, "alex", "alias").people.last().hiddenFromFriends)
        assertFalse(BookActions.mergePeople(hidden.copy(people = hidden.people.map { if (it.id == "alias") it.copy(hiddenFromFriends = false) else it }), "alex", "alias").people.last().hiddenFromFriends)
    }

    @Test fun sharedSnapshotCarriesGroupDeletionAndKeepsHiddenFriendFlagWithoutQueuedOverwrite() {
        val owner = newId(); val friend = newId()
        val prepared = SharedBooks.prepareShare(fixture(), group.id, owner)
        val link = prepared.sharedGroups.single()
        val initial = SharedSnapshot(RemoteGroup(link.remoteId, group.name, ownerId = owner), listOf(RemoteParticipant(link.myParticipantId, "You", owner), RemoteParticipant(link.people.getValue("alex"), "Alex", friend)), myParticipantId = link.myParticipantId)
        val accepted = SharedBooks.applySnapshot(prepared, initial, owner, prepared.pendingChanges.single().id)
        val hidden = BookActions.deletePerson(accepted, "alex")
        val deleted = checked(SharedBooks.applySnapshot(hidden, initial.copy(group = initial.group.copy(deleted = true)), owner))
        assertTrue(deleted.groups.single().deleted); assertTrue(deleted.people.last().hiddenFromFriends)
        val restored = SharedBooks.applySnapshot(deleted, initial, owner)
        assertFalse(restored.groups.single().deleted); assertTrue(restored.people.last().hiddenFromFriends)
        rejected { BookActions.deleteGroup(accepted, group.id) }
        rejected { SharedBooks.queueChanges(accepted, accepted.copy(groups = accepted.groups.map { it.copy(deleted = true) }), owner) }
        val raw = SharedBooks.json.encodeToJsonElement(initial.group.copy(deleted = true)).jsonObject
        assertTrue(raw.getValue("deleted").jsonPrimitive.boolean)
    }
}
