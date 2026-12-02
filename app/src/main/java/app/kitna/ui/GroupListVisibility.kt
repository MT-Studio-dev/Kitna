package app.kitna.ui

import app.kitna.core.*

internal data class GroupListSelection(val groups: List<Group>, val settledCount: Int)

/** A zero personal balance can still leave debts between other members or a pairwise cycle. */
internal fun groupListSelection(book: Book, showArchived: Boolean, showSettled: Boolean, query: String = ""): GroupListSelection {
    val candidates = book.groups.filter { !it.deleted && !it.isNonGroup && (showArchived || !it.archived) && it.name.contains(query, ignoreCase = true) }.sortedBy { it.name.lowercase() }
    val history = book.expenses.asSequence().filterNot { it.deleted }.map { it.groupId }.toSet() + book.settlements.asSequence().filterNot { it.deleted }.map { it.groupId }.toSet()
    val settledIds = candidates.filter { !it.archived && it.id in history && Accounting.transfers(book, it.id).isEmpty() }.map { it.id }.toSet()
    return GroupListSelection(candidates.filter { showSettled || query.isNotBlank() || it.id !in settledIds }, settledIds.size)
}
