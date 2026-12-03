package app.kitna.ui

import app.kitna.core.*

internal enum class BalanceFilter(val label: String) {
    All("All groups"), Outstanding("Outstanding balances"), Owe("Groups you owe"), Owed("Groups that owe you")
}
internal data class GroupListSelection(val groups: List<Group>, val settledCount: Int)

/** A zero personal balance can still leave debts between other members or a pairwise cycle. */
internal fun groupListSelection(book: Book, showArchived: Boolean, showSettled: Boolean, query: String = "", filter: BalanceFilter = BalanceFilter.All): GroupListSelection {
    val candidates = book.groups.filter { !it.deleted && !it.isNonGroup && (showArchived || !it.archived) && it.name.contains(query, ignoreCase = true) }.sortedBy { it.name.lowercase() }
    val history = book.expenses.asSequence().filterNot { it.deleted }.map { it.groupId }.toSet() + book.settlements.asSequence().filterNot { it.deleted }.map { it.groupId }.toSet()
    if (filter != BalanceFilter.All) {
        val matching = candidates.filter { group ->
            val transfers = Accounting.transfers(book, group.id)
            when (filter) {
                BalanceFilter.Outstanding -> transfers.isNotEmpty()
                BalanceFilter.Owe -> transfers.any { it.from == "self" }
                BalanceFilter.Owed -> transfers.any { it.to == "self" }
                BalanceFilter.All -> true
            }
        }
        return GroupListSelection(matching, 0)
    }
    val settledIds = candidates.filter { !it.archived && it.id in history && Accounting.transfers(book, it.id).isEmpty() }.map { it.id }.toSet()
    return GroupListSelection(candidates.filter { showSettled || query.isNotBlank() || it.id !in settledIds }, settledIds.size)
}
