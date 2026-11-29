package app.kitna

import app.kitna.core.*
import app.kitna.ui.groupListSelection
import org.junit.Assert.*
import org.junit.Test

class GroupListVisibilityTest {
    private val people = listOf(Person("self", "You"), Person("alex", "Alex"), Person("sam", "Sam"))
    private fun group(id: String, archived: Boolean = false, simplify: Boolean = true, kind: String = "Group") = Group(id, id, people.map { it.id }, archived = archived, simplifyDebts = simplify, kind = kind)
    private fun bill(id: String, group: String, payer: String, share: String) = Expense(id, group, id, 10000, mapOf(payer to 10000), mapOf(share to 10000))
    private fun fixture(): Book = Book(
        people = people,
        groups = listOf(group("empty"), group("active"), group("settled"), group("archived", archived = true), group("other-members"), group("cycle", simplify = false), group("deleted-history"), group("repayments-only"), group("hidden-ledger", kind = "Non-group")),
        expenses = listOf(
            bill("active-bill", "active", "self", "alex"),
            bill("settled-bill", "settled", "self", "alex"),
            bill("archived-bill", "archived", "self", "self"),
            bill("others-bill", "other-members", "alex", "sam"),
            bill("cycle-one", "cycle", "self", "alex"), bill("cycle-two", "cycle", "alex", "sam"), bill("cycle-three", "cycle", "sam", "self"),
            bill("deleted-bill", "deleted-history", "self", "self").copy(deleted = true),
            bill("direct-bill", "hidden-ledger", "self", "alex")
        ),
        settlements = listOf(
            Settlement("settled-payment", "settled", "alex", "self", 10000),
            Settlement("repayment-one", "repayments-only", "alex", "self", 10000), Settlement("repayment-two", "repayments-only", "self", "alex", 10000),
            Settlement("deleted-payment", "deleted-history", "self", "alex", 10000, deleted = true)
        )
    )

    @Test fun defaultKeepsNewGroupsAndOutstandingDebtsAndHidesOnlySettledHistory() {
        val book = fixture()
        val selected = groupListSelection(book, showArchived = false, showSettled = false)
        assertEquals(setOf("empty", "active", "other-members", "cycle", "deleted-history"), selected.groups.map { it.id }.toSet())
        assertEquals(2, selected.settledCount)
    }

    @Test fun zeroPersonalBalanceAndZeroNetCyclesAreNotEnoughToHideAGroup() {
        val book = fixture()
        assertEquals(0L, Accounting.balances(book, "other-members").getValue("self"))
        assertTrue(Accounting.balances(book, "cycle").values.all { it == 0L })
        assertTrue(Accounting.transfers(book, "cycle").isNotEmpty())
        val ids = groupListSelection(book, false, false).groups.map { it.id }
        assertTrue("other-members" in ids)
        assertTrue("cycle" in ids)
    }

    @Test fun showSettledRevealsHistoryWithoutIncludingArchivedOrHiddenLedgers() {
        val selected = groupListSelection(fixture(), showArchived = false, showSettled = true)
        assertTrue(selected.groups.any { it.id == "settled" })
        assertTrue(selected.groups.any { it.id == "repayments-only" })
        assertFalse(selected.groups.any { it.id == "archived" || it.id == "hidden-ledger" })
        assertEquals(2, selected.settledCount)
    }

    @Test fun archivedDisclosureIncludesArchivedSettledGroupsIndependently() {
        val selected = groupListSelection(fixture(), showArchived = true, showSettled = false)
        assertTrue(selected.groups.any { it.id == "archived" })
        assertFalse(selected.groups.any { it.id == "settled" })
        assertEquals(2, selected.settledCount)
    }

    @Test fun settledGroupsRemainSearchableWithoutExpandingTheDisclosure() {
        val selected = groupListSelection(fixture(), showArchived = false, showSettled = false, query = "SETTLED")
        assertEquals(listOf("settled"), selected.groups.map { it.id })
        assertEquals(1, selected.settledCount)
    }
}
