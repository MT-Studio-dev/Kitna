@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kitna.core.Book
import app.kitna.core.Group
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.math.BigDecimal
import java.math.RoundingMode

internal enum class GroupTotalsPeriod(val label: String) {
    ALL_TIME("All time"), THIS_MONTH("This month"), LAST_MONTH("Last month"), THIS_YEAR("This year"), LAST_YEAR("Last year");

    fun dates(today: LocalDate): Pair<LocalDate, LocalDate>? = when (this) {
        ALL_TIME -> null
        THIS_MONTH -> today.withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
        LAST_MONTH -> today.minusMonths(1).withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
        THIS_YEAR -> today.withDayOfYear(1).let { it to it.plusYears(1).minusDays(1) }
        LAST_YEAR -> today.minusYears(1).withDayOfYear(1).let { it to it.plusYears(1).minusDays(1) }
    }
}

internal data class GroupTotalsCategory(val name: String, val spending: Long, val yourShare: Long)
internal data class GroupTotals(
    val spending: Long = 0, val yourShare: Long = 0, val paidByYou: Long = 0, val expenseCount: Int = 0,
    val repaymentsSent: Long = 0, val repaymentsReceived: Long = 0,
    val categories: List<GroupTotalsCategory> = emptyList()
) {
    val yourSharePercent: String get() = if (spending == 0L) "0%" else BigDecimal.valueOf(yourShare).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(spending), 1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%"
}

/** Calendar periods use recorded expense/payment dates. Repayments never increase spending. */
internal fun groupTotals(book: Book, groupId: String, period: GroupTotalsPeriod, today: LocalDate = LocalDate.now()): GroupTotals {
    if (book.groups.none { it.id == groupId && !it.deleted }) return GroupTotals()
    val dates = period.dates(today)
    fun included(value: String): Boolean {
        if (dates == null) return true
        val date = runCatching { LocalDate.parse(value) }.getOrNull() ?: return false
        return !date.isBefore(dates.first) && !date.isAfter(dates.second)
    }
    fun sum(values: Iterable<Long>): Long = values.fold(0L, Math::addExact)
    val expenses = book.expenses.filter { it.groupId == groupId && !it.deleted && included(it.date) }
    val payments = book.settlements.filter { it.groupId == groupId && !it.deleted && included(it.date) }
    return GroupTotals(
        spending = sum(expenses.map { it.amount }),
        yourShare = sum(expenses.map { it.shares["self"] ?: 0L }),
        paidByYou = sum(expenses.map { it.payers["self"] ?: 0L }),
        expenseCount = expenses.size,
        repaymentsSent = sum(payments.filter { it.from == "self" }.map { it.amount }),
        repaymentsReceived = sum(payments.filter { it.to == "self" }.map { it.amount }),
        categories = expenses.groupBy { it.category }.map { (name, rows) -> GroupTotalsCategory(name, sum(rows.map { it.amount }), sum(rows.map { it.shares["self"] ?: 0L })) }
            .sortedWith(compareByDescending<GroupTotalsCategory> { it.spending }.thenBy { it.name })
    )
}

@Composable internal fun GroupTotalsScreen(book: Book, group: Group, onBack: () -> Unit) {
    var periodName by rememberSaveable(group.id) { mutableStateOf(GroupTotalsPeriod.ALL_TIME.name) }
    var expanded by remember { mutableStateOf(false) }
    val period = GroupTotalsPeriod.valueOf(periodName)
    val today = LocalDate.now()
    val totals = remember(book, group.id, period, today) { groupTotals(book, group.id, period, today) }
    val dateLabel = period.dates(today)?.let { (first, last) ->
        val format = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("en-IN"))
        "${first.format(format)} – ${last.format(format)}"
    } ?: "All recorded dates"
    BackHandler(onBack = onBack)
    Scaffold(topBar = { TopAppBar(title = { Text("Totals") }, navigationIcon = { ActionIcon("back", "Back", onBack) }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text(group.name, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                Box {
                    OutlinedButton({ expanded = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Glyph("calendar", color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp)); Text("Period: ${period.label}", Modifier.weight(1f)); Glyph("expand", color = MaterialTheme.colorScheme.primary)
                    }
                    DropdownMenu(expanded, { expanded = false }) {
                        GroupTotalsPeriod.entries.forEach { choice -> DropdownMenuItem(text = { Text(choice.label) }, trailingIcon = { if (period == choice) Glyph("check", color = MaterialTheme.colorScheme.primary) }, onClick = { periodName = choice.name; expanded = false }) }
                    }
                }
                Text(dateLabel, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                MangaPanel {
                    Text("Group spending", style = MaterialTheme.typography.titleMedium)
                    Text(money(totals.spending), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    Text("${totals.expenseCount} ${if (totals.expenseCount == 1) "expense" else "expenses"}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    TotalsAmount("Your share of expenses", totals.yourShare, prominent = true)
                    Text("${totals.yourSharePercent} of group spending", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TotalsAmount("Paid by you", totals.paidByYou)
                }
            }
            item { Text("Your share is the part of these expenses allocated to you, whoever paid. Recorded repayments are shown separately and do not add to spending.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            item {
                MangaPanel {
                    Text("Your recorded repayments", style = MaterialTheme.typography.titleMedium)
                    TotalsAmount("You sent", totals.repaymentsSent)
                    TotalsAmount("You received", totals.repaymentsReceived)
                }
            }
            if (totals.categories.isNotEmpty()) {
                item { Text("Spending by category", style = MaterialTheme.typography.titleMedium) }
                items(totals.categories, key = { it.name }) { category ->
                    ListItem(leadingContent = { CategoryIcon(category.name, size = 32) }, headlineContent = { Text(category.name) }, supportingContent = { Text("Your share: ${money(category.yourShare)}") }, trailingContent = { Text(money(category.spending), fontWeight = FontWeight.Medium) })
                }
            } else item { Text("No expenses in this period.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable private fun TotalsAmount(label: String, amount: Long, prominent: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(money(amount), style = if (prominent) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}
