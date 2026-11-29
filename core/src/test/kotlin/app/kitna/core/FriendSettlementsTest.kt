package app.kitna.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class FriendSettlementsTest {
    private val people = listOf(Person("self", "You"), Person("alex", "Alex"), Person("sam", "Sam"))
    private fun group(id: String, direct: Boolean = false, simplify: Boolean = false) = Group(id, "Private $id", if (direct) listOf("self", "alex") else people.map { it.id }, kind = if (direct) "Direct" else "Group", simplifyDebts = simplify)
    private fun bill(id: String, group: Group, from: String, to: String, amount: Long) = Expense(id, group.id, "Bill", amount, mapOf(to to amount), mapOf(from to amount))
    private fun sample(mixed: Boolean = false): Book {
        val first = group("a"); val second = group("b"); val direct = group("d", direct = true)
        return Book(people = people, groups = listOf(first, second, direct), expenses = listOf(
            bill("first", first, "self", "alex", 50000),
            bill("second", second, if (mixed) "alex" else "self", if (mixed) "self" else "alex", if (mixed) 25000 else 30000),
            bill("direct", direct, "self", "alex", if (mixed) 0L else 20000)
        ).filter { it.amount > 0 })
    }
    private fun payment(amount: Long, from: String = "self", to: String = "alex") = Settlement("11111111-1111-4111-8111-111111111111", "friend:alex", from, to, amount, method = "UPI", reference = "Paid already")

    @Test fun sameDirectionDebtsArePaidAcrossGroupsAndDirectWithoutExtraCash() {
        val book = sample()
        assertEquals(-100000L, Accounting.friendBalances(book).getValue("alex"))
        val plan = FriendSettlements.plan(book, payment(100000), "alex")
        assertEquals(listOf("a", "b", "d"), plan.records.map { it.groupId })
        assertEquals(listOf(50000L, 30000L, 20000L), plan.records.map { it.amount })
        assertEquals(100000L, plan.records.sumOf { it.amount })
        assertTrue(plan.records.all { it.reference.startsWith("Allocated portion of one payment.") })
        assertTrue(plan.records.none { it.reference.contains("Private") || it.reference.contains("1000.00") })
        val saved = FriendSettlements.save(book, plan)
        BookValidation.validate(saved)
        assertEquals(0L, Accounting.friendBalances(saved).getValue("alex"))
        assertEquals(3, saved.settlements.size)
    }

    @Test fun oppositeDebtsStayInTheirGroupsWhileActualNetPaymentSettlesFriendBalance() {
        val book = sample(mixed = true)
        assertEquals(-25000L, FriendSettlements.net(FriendSettlements.basis(book, "alex")))
        assertEquals(25000L, FriendSettlements.suggestedAmount(book, "alex", "self", "alex"))
        val plan = FriendSettlements.plan(book, payment(25000), "alex")
        assertEquals(listOf(25000L), plan.records.map { it.amount })
        assertEquals("a", plan.records.single().groupId)
        val saved = FriendSettlements.save(book, plan)
        assertEquals(0L, Accounting.friendBalances(saved).getValue("alex"))
        assertEquals(25000L, Accounting.transfers(saved, "a").single().amount)
        assertEquals(25000L, Accounting.transfers(saved, "b").single().amount)
        assertEquals(25000L, saved.settlements.sumOf { it.amount })
        assertTrue(saved.settlements.none { it.from == "alex" })
    }

    @Test fun partialAndExcessPaymentsRemainTheActualAmount() {
        val book = sample(mixed = true)
        val partial = FriendSettlements.save(book, FriendSettlements.plan(book, payment(10000), "alex"))
        assertEquals(-15000L, Accounting.friendBalances(partial).getValue("alex"))
        val overpaid = FriendSettlements.plan(book, payment(60000), "alex")
        assertEquals(60000L, overpaid.records.sumOf { it.amount })
        assertEquals(10000L, overpaid.records.single { it.groupId == "d" }.amount)
        assertEquals(35000L, Accounting.friendBalances(FriendSettlements.save(book, overpaid)).getValue("alex"))
    }

    @Test fun simplifiedThreePersonGroupReducesRequestedFriendEdgeExactly() {
        val group = group("simple", simplify = true)
        val book = Book(people = people, groups = listOf(group), expenses = listOf(
            Expense("dinner", group.id, "Dinner", 10000, mapOf("alex" to 10000), mapOf("self" to 6000, "sam" to 4000))
        ))
        val before = Accounting.friendBalances(book)
        val plan = FriendSettlements.plan(book, payment(2501), "alex")
        val saved = FriendSettlements.save(book, plan)
        assertEquals(Math.addExact(before.getValue("alex"), 2501), Accounting.friendBalances(saved).getValue("alex"))
        assertEquals(before.getValue("sam"), Accounting.friendBalances(saved).getValue("sam"))
        assertEquals(0L, Accounting.balances(saved, group.id).values.sum())
    }

    @Test fun randomizedSimplifiedPaymentsPreserveEveryOtherFriendBalance() {
        val random = Random(72026)
        val members = listOf("self", "alex", "bela", "casey", "drew")
        val group = Group("property", "Shared trip", members, simplifyDebts = true)
        var checked = 0
        repeat(1000) {
            val starting = members.dropLast(1).associateWith { random.nextLong(-10000, 10001) }
            val balances = starting + (members.last() to -starting.values.sum())
            val payers = balances.filterValues { it > 0 }
            val shares = balances.filterValues { it < 0 }.mapValues { -it.value }
            val total = payers.values.sum()
            if (total == 0L) return@repeat
            val bill = Expense("random", group.id, "Group balance", total, payers, shares)
            val book = Book(people = members.map { Person(it, it) }, groups = listOf(group), expenses = listOf(bill))
            val edge = Accounting.transfers(book, group.id).firstOrNull { (it.from == "self" && it.to == "alex") || (it.from == "alex" && it.to == "self") } ?: return@repeat
            val amount = random.nextLong(1, edge.amount + 1)
            val before = Accounting.friendBalances(book)
            val draft = payment(amount, edge.from, edge.to)
            val saved = FriendSettlements.save(book, FriendSettlements.plan(book, draft, "alex"))
            val after = Accounting.friendBalances(saved)
            assertEquals(Math.addExact(before.getValue("alex"), if (edge.from == "self") amount else -amount), after.getValue("alex"))
            members.filter { it != "self" && it != "alex" }.forEach { other -> assertEquals("Payment changed $other's balance", before.getValue(other), after.getValue(other)) }
            assertEquals(amount, saved.settlements.sumOf { it.amount })
            checked++
        }
        assertTrue("Too few randomized matching edges: $checked", checked >= 100)
    }

    @Test fun allocationOrderIdsAndRetriesAreStableWithoutOverwritingExistingRecords() {
        val book = sample()
        val draft = payment(100000)
        val plan = FriendSettlements.plan(book, draft, "alex")
        assertEquals(plan, FriendSettlements.plan(book.copy(groups = book.groups.asReversed()), draft, "alex"))
        assertEquals(draft.id, plan.records.first().id)
        val saved = FriendSettlements.save(book, plan)
        assertEquals(saved, FriendSettlements.save(saved, plan))
        val reallocated = FriendSettlements.plan(saved, draft, "alex")
        assertTrue(runCatching { FriendSettlements.save(saved, reallocated) }.isFailure)
        val changedRecord = saved.copy(settlements = saved.settlements.mapIndexed { index, value -> if (index == 0) value.copy(amount = value.amount - 1) else value })
        assertTrue(runCatching { FriendSettlements.save(changedRecord, plan) }.isFailure)
    }

    @Test fun staleObligationsAndPartialExistingPaymentsAreRejectedBeforeAnyNewPortion() {
        val book = sample()
        val plan = FriendSettlements.plan(book, payment(100000), "alex")
        val changed = BookActions.saveSettlement(book, Settlement("other", "a", "self", "alex", 100))
        val stale = runCatching { FriendSettlements.save(changed, plan) }.exceptionOrNull()
        assertTrue(stale?.message.orEmpty().contains("balances changed"))
        assertEquals(1, changed.settlements.size)
        val partial = BookActions.saveSettlement(book, plan.records.first())
        assertTrue(runCatching { FriendSettlements.save(partial, plan) }.isFailure)
        assertEquals(1, partial.settlements.size)
    }

    @Test fun newDirectBalanceIsCreatedAtomicallyAndAnInterruptedSaveCanRetry() {
        val book = Book(people = people)
        val plan = FriendSettlements.plan(book, payment(1234), "alex")
        assertTrue(book.groups.isEmpty())
        val saved = FriendSettlements.save(book, plan)
        assertEquals("Direct", saved.groups.single().kind)
        assertEquals(1234L, saved.settlements.single().amount)
        assertEquals(saved, FriendSettlements.save(saved, plan))
    }

    @Test fun legacyDuplicateDirectLedgersChooseTheSameExcessTargetAfterReordering() {
        val book = Book(people = people, groups = listOf(group("z", direct = true), group("a", direct = true)))
        val plan = FriendSettlements.plan(book, payment(1234), "alex")
        assertEquals("a", plan.records.single().groupId)
        assertEquals(plan, FriendSettlements.plan(book.copy(groups = book.groups.asReversed()), payment(1234), "alex"))
        assertEquals(2, FriendSettlements.save(book, plan).groups.size)
    }

    @Test fun sharedPortionsQueueWithExistingAuthorizationAndExpectedVersions() {
        val book = sample()
        val account = "22222222-2222-4222-8222-222222222222"
        val shared = SharedBooks.prepareShare(book, "b", account)
        val plan = FriendSettlements.plan(shared, payment(100000), "alex")
        val changed = FriendSettlements.save(shared, plan)
        val queued = SharedBooks.queueChanges(shared, changed, account)
        val command = queued.pendingChanges.single { it.kind == "settlement" }
        assertEquals("b", command.groupId); assertEquals(0L, command.expectedVersion)
        assertEquals(3, queued.settlements.size)
        assertTrue(command.payload.contains("Allocated portion of one payment."))
        assertFalse(command.payload.contains("Private a"))
        assertTrue(runCatching { SharedBooks.queueChanges(shared, changed, null) }.isFailure)
        assertTrue(shared.settlements.isEmpty())
    }

    @Test fun invalidOrReadOnlyPaymentsDoNotProduceAPlan() {
        val book = sample()
        assertTrue(runCatching { FriendSettlements.plan(book, payment(0), "alex") }.isFailure)
        assertTrue(runCatching { FriendSettlements.plan(book, payment(-1), "alex") }.isFailure)
        assertTrue(runCatching { FriendSettlements.plan(book, payment(Accounting.MAX_AMOUNT + 1), "alex") }.isFailure)
        assertTrue(runCatching { FriendSettlements.plan(book, payment(100000).copy(reference = "x".repeat(1000)), "alex") }.isFailure)
        val archived = book.copy(groups = book.groups.map { if (it.id == "a") it.copy(archived = true) else it })
        assertTrue(runCatching { FriendSettlements.plan(archived, payment(100000), "alex") }.isFailure)
    }
}
