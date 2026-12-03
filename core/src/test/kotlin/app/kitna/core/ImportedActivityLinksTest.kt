package app.kitna.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ImportedActivityLinksTest {
    private val owner = "11111111-1111-4111-8111-111111111111"
    private val group = Group("trip", "Trip", listOf("self", "guest"))
    private val bill = Expense("bill", group.id, "Dinner", 1000, mapOf("self" to 1000), mapOf("self" to 500, "guest" to 500))
    private val payment = Settlement("payment", group.id, "guest", "self", 200)
    private val expenseEvent = Activity("expense-event", group.id, "Added Dinner", 100, expenseId = bill.id)
    private val paymentEvent = Activity("payment-event", group.id, "Recorded repayment", 101, settlementId = payment.id)
    private fun prepared(events: List<Activity> = listOf(expenseEvent, paymentEvent)): Book = SharedBooks.prepareShare(
        Book(people = listOf(Person("self", "You"), Person("guest", "Guest")), groups = listOf(group), expenses = listOf(bill), settlements = listOf(payment), activity = events), group.id, owner)

    /** The legacy share endpoint imports event identity/text/time but omits links. */
    private fun legacySnapshot(book: Book): SharedSnapshot {
        val payload = SharedBooks.json.parseToJsonElement(book.pendingChanges.single().payload).jsonObject
        val records = payload.getValue("p_records").jsonArray.map { it.jsonObject }
        val link = book.sharedGroups.single()
        return SharedSnapshot(
            group = SharedBooks.json.decodeFromJsonElement<RemoteGroup>(payload.getValue("p_group")).copy(ownerId = owner),
            participants = group.members.map { id -> RemoteParticipant(link.people.getValue(id), book.people.first { it.id == id }.name, if (id == "self") owner else null) },
            records = records.filter { it.getValue("kind").jsonPrimitive.content in setOf("expense", "settlement") }.map { record ->
                RemoteRecord(record.getValue("kind").jsonPrimitive.content, record.getValue("id").jsonPrimitive.content, record.getValue("payload").jsonObject, 1)
            },
            activity = records.filter { it.getValue("kind").jsonPrimitive.content == "activity" }.map { record ->
                val activity = SharedBooks.json.decodeFromJsonElement<Activity>(record.getValue("payload"))
                RemoteActivity(activity.id, activity.message, activity.time)
            },
            myParticipantId = link.myParticipantId, revision = 1)
    }

    @Test fun importedLinksSurviveFirstShareRepeatedSyncAndProcessReload() {
        val prepared = prepared()
        val snapshot = legacySnapshot(prepared)
        val accepted = SharedBooks.applySnapshot(prepared, snapshot, owner, prepared.pendingChanges.single().id)
        assertEquals(listOf(expenseEvent, paymentEvent), accepted.activity)
        val reloaded = SharedBooks.json.decodeFromString<Book>(SharedBooks.json.encodeToString(accepted))
        assertEquals(accepted.activity, SharedBooks.applySnapshot(reloaded, snapshot, owner).activity)
        assertEquals(prepared.expenses, accepted.expenses)
        assertEquals(prepared.settlements, accepted.settlements)
    }

    @Test fun explicitServerTargetOverridesTheHistoricalLocalTarget() {
        val prepared = prepared()
        val original = legacySnapshot(prepared)
        val remotePayment = original.records.single { it.kind == "settlement" }.id
        val updated = original.copy(activity = original.activity.map { if (it.message == expenseEvent.message) it.copy(settlementId = remotePayment) else it })
        val result = SharedBooks.applySnapshot(prepared, updated, owner, prepared.pendingChanges.single().id)
        assertNull(result.activity.first { it.id == expenseEvent.id }.expenseId)
        assertEquals(payment.id, result.activity.first { it.id == expenseEvent.id }.settlementId)
    }

    @Test fun changedOrUnrelatedEventsDoNotInheritAHistoricalLink() {
        val prepared = prepared()
        val original = legacySnapshot(prepared)
        for (snapshot in listOf(
            original.copy(activity = original.activity.map { it.copy(message = "Different event") }),
            original.copy(activity = original.activity.map { it.copy(time = it.time + 1) }),
            original.copy(activity = original.activity.map { it.copy(id = "33333333-3333-4333-8333-333333333333") }.take(1))
        )) {
            val result = SharedBooks.applySnapshot(prepared, snapshot, owner, prepared.pendingChanges.single().id)
            assertTrue(result.activity.all { it.expenseId == null && it.settlementId == null })
        }
    }

    @Test fun missingProjectedTargetsAndFreshDevicesRemainUnlinked() {
        val prepared = prepared()
        val snapshot = legacySnapshot(prepared)
        val withoutRecords = snapshot.copy(records = emptyList())
        val projected = SharedBooks.applySnapshot(prepared, withoutRecords, owner, prepared.pendingChanges.single().id)
        assertTrue(projected.activity.all { it.expenseId == null && it.settlementId == null })
        val freshDevice = SharedBooks.applySnapshot(Book(), snapshot, owner)
        assertTrue(freshDevice.activity.all { it.expenseId == null && it.settlementId == null })
    }
}
