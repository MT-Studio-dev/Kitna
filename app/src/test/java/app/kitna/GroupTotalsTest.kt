package app.kitna

import app.kitna.core.*
import app.kitna.ui.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class GroupTotalsTest {
    private val group = Group("trip", "Trip", listOf("self", "alex"))
    private fun bill(id: String, date: String, amount: Long = 10000, share: Long = 2500, deleted: Boolean = false) = Expense(id, group.id, id, amount, mapOf("self" to amount), mapOf("self" to share, "alex" to amount - share), date = date, deleted = deleted)
    private fun book(vararg expenses: Expense) = Book(people = listOf(Person("self", "You"), Person("alex", "Alex")), groups = listOf(group), expenses = expenses.toList())
    @Test fun personalShareAndPercentUseAllocationsAndExcludeRepaymentsFromSpending() {
        val source = book(bill("one", "2026-12-01", 101, 34), bill("deleted", "2026-12-02", deleted = true)).copy(settlements = listOf(
            Settlement("sent", group.id, "self", "alex", 5000), Settlement("received", group.id, "alex", "self", 7000), Settlement("deleted", group.id, "alex", "self", 9000, deleted = true)))
        val totals = groupTotals(source, group.id, GroupTotalsPeriod.ALL_TIME)
        assertEquals(101L, totals.spending); assertEquals(34L, totals.yourShare); assertEquals("33.7%", totals.yourSharePercent)
        assertEquals(101L, totals.paidByYou); assertEquals(1, totals.expenseCount)
        assertEquals(5000L, totals.repaymentsSent); assertEquals(7000L, totals.repaymentsReceived)
        assertEquals(34L, totals.categories.single().yourShare); assertEquals("0%", GroupTotals().yourSharePercent)
    }
    @Test fun monthsUseInclusiveCalendarBoundariesAndJanuaryRollsBackAYear() {
        val source = book(bill("dec-start", "2025-12-01"), bill("dec-end", "2025-12-31"), bill("jan-start", "2026-01-01"), bill("jan-end", "2026-01-31"), bill("feb", "2026-02-01"))
        val today = LocalDate.of(2026, 1, 15)
        assertEquals(2, groupTotals(source, group.id, GroupTotalsPeriod.THIS_MONTH, today).expenseCount)
        assertEquals(2, groupTotals(source, group.id, GroupTotalsPeriod.LAST_MONTH, today).expenseCount)
        assertEquals(LocalDate.of(2025, 12, 1) to LocalDate.of(2025, 12, 31), GroupTotalsPeriod.LAST_MONTH.dates(today))
    }
    @Test fun yearsIncludeLeapDayAndExcludeOtherAndDeletedGroups() {
        val source = book(bill("last-start", "2024-01-01"), bill("leap", "2024-02-29"), bill("last-end", "2024-12-31"), bill("this", "2025-01-01"), bill("other", "2024-01-01").copy(groupId = "other"))
        assertEquals(3, groupTotals(source, group.id, GroupTotalsPeriod.LAST_YEAR, LocalDate.of(2025, 2, 15)).expenseCount)
        assertEquals(1, groupTotals(source, group.id, GroupTotalsPeriod.THIS_YEAR, LocalDate.of(2025, 2, 15)).expenseCount)
        assertEquals(GroupTotals(), groupTotals(source.copy(groups = listOf(group.copy(deleted = true))), group.id, GroupTotalsPeriod.ALL_TIME))
    }
}
