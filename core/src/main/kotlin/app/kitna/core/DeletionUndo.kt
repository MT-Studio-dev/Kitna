package app.kitna.core

import kotlinx.serialization.Serializable

@Serializable data class DeletionQueuedVersion(val commandId: String, val expectedVersion: Long)
@Serializable data class DeletionGeneration(
    val groupId: String, val kind: String, val recordId: String,
    val accountId: String? = null, val remoteGroupId: String? = null,
    val remoteRecordId: String? = null, val effectiveVersion: Long? = null,
    val localRevisionId: String? = null, val localActivityId: String? = null,
    val acknowledgedVersion: Long? = null, val queuedVersions: List<DeletionQueuedVersion> = emptyList()
)
@Serializable data class ExpenseDeletionToken(val original: Expense, val generation: DeletionGeneration)
@Serializable data class SettlementDeletionToken(val originals: List<Settlement>, val generations: List<DeletionGeneration>)

/** Undo is tied to the exact deletion generation, including identical-payload restore/delete cycles. */
object DeletionUndo {
    private fun generation(book: Book, groupId: String, kind: String, recordId: String): DeletionGeneration {
        val link = book.sharedGroups.find { it.groupId == groupId }
        if (link != null) {
            // Capture after queueChanges has installed both the entity mapping and deletion command.
            val remoteId = requireNotNull(link.entities["$kind:$recordId"]) { "The shared deletion is not queued yet." }
            val acknowledged = link.versions["$kind:$remoteId"] ?: 0L
            val commands = book.pendingChanges.filter { it.groupId == groupId && it.accountId == link.accountId && it.kind == kind && it.entityId == remoteId }
                .map { DeletionQueuedVersion(it.id, it.expectedVersion) }
            val queued = commands.maxOfOrNull { Math.addExact(it.expectedVersion, 1L) } ?: 0L
            return DeletionGeneration(groupId, kind, recordId, link.accountId, link.remoteId, remoteId, maxOf(acknowledged, queued), acknowledgedVersion = acknowledged, queuedVersions = commands)
        }
        return when (kind) {
            "expense" -> DeletionGeneration(groupId, kind, recordId, localRevisionId = requireNotNull(book.revisions.lastOrNull { it.expense.id == recordId && it.expense.groupId == groupId }?.id) { "Expense deletion history is missing." })
            "settlement" -> DeletionGeneration(groupId, kind, recordId, localActivityId = requireNotNull(book.activity.lastOrNull { it.groupId == groupId }?.id) { "Repayment deletion history is missing." })
            else -> error("Unsupported deletion kind.")
        }
    }

    private fun sameGeneration(expected: DeletionGeneration, current: DeletionGeneration): Boolean {
        if (expected.accountId == null) return expected == current
        if (expected.groupId != current.groupId || expected.kind != current.kind || expected.recordId != current.recordId || expected.accountId != current.accountId || expected.remoteGroupId != current.remoteGroupId || expected.remoteRecordId != current.remoteRecordId || expected.effectiveVersion != current.effectiveVersion) return false
        val acknowledged = expected.acknowledgedVersion ?: return false
        if (expected.queuedVersions.withIndex().any { (index, queued) -> queued.expectedVersion != Math.addExact(acknowledged, index.toLong()) }) return false
        val removed = expected.queuedVersions.size - current.queuedVersions.size
        if (removed < 0 || current.queuedVersions != expected.queuedVersions.drop(removed)) return false
        // Only our own acknowledged command prefix may advance the record's version.
        return current.acknowledgedVersion == Math.addExact(acknowledged, removed.toLong())
    }

    fun captureExpense(book: Book, original: Expense): ExpenseDeletionToken {
        require(!original.deleted && book.expenses.find { it.id == original.id } == original.copy(deleted = true)) { "The expense deletion could not be captured." }
        return ExpenseDeletionToken(original, generation(book, original.groupId, "expense", original.id))
    }

    fun captureSettlements(book: Book, originals: List<Settlement>): SettlementDeletionToken {
        require(originals.isNotEmpty() && originals.map { it.id }.distinct().size == originals.size) { "No repayment to restore." }
        require(originals.all { !it.deleted && book.settlements.find { value -> value.id == it.id } == it.copy(deleted = true) }) { "The repayment deletion could not be captured." }
        return SettlementDeletionToken(originals, originals.map { generation(book, it.groupId, "settlement", it.id) })
    }

    fun expense(book: Book, token: ExpenseDeletionToken): Book {
        val original = token.original
        require(!original.deleted && book.expenses.find { it.id == original.id } == original.copy(deleted = true) && sameGeneration(token.generation, generation(book, original.groupId, "expense", original.id))) {
            "This expense changed after deletion. Review its latest history before restoring it."
        }
        return BookActions.restoreExpense(book, original.id)
    }

    fun settlements(book: Book, token: SettlementDeletionToken): Book {
        val originals = token.originals
        require(originals.isNotEmpty() && originals.map { it.id }.distinct().size == originals.size && token.generations.size == originals.size) { "No repayment to restore." }
        // Validate all tombstones and generations before restoring any allocated portion.
        require(originals.indices.all { index ->
            val original = originals[index]
            !original.deleted && book.settlements.find { it.id == original.id } == original.copy(deleted = true) && sameGeneration(token.generations[index], generation(book, original.groupId, "settlement", original.id))
        }) { "This repayment changed after deletion. Review its latest history before restoring it." }
        return originals.fold(book) { current, original -> BookActions.saveSettlement(current, original) }
    }
}
