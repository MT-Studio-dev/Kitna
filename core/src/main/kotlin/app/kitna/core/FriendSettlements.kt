package app.kitna.core

import kotlinx.serialization.Serializable
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Financial/permission inputs visible when the payment was reviewed, never an account-directory lookup. */
@Serializable data class FriendLedgerPosition(
    val groupId: String, val owedToSelf: Long, val archived: Boolean,
    val revoked: Boolean, val pendingFailure: Boolean
)

@Serializable data class FriendSettlementPlan(
    val payment: Settlement, val friendId: String,
    val basis: List<FriendLedgerPosition>, val records: List<Settlement>
)

/**
 * A payment across balances is still only the money that really changed hands.
 * It reduces matching debt edges; opposite-direction debts are never written as fictitious cash.
 * Each group's portion travels through the existing authorized, retryable shared-record protocol.
 */
object FriendSettlements {
    private fun directMarker(friendId: String) = "friend:$friendId"
    private fun sum(values: Iterable<Long>) = values.fold(0L, Math::addExact)
    fun basis(book: Book, friendId: String): List<FriendLedgerPosition> {
        require(friendId != "self" && book.people.any { it.id == friendId }) { "Choose a friend." }
        return book.groups.filter { !it.deleted && "self" in it.members && friendId in it.members }.sortedBy { it.id }.map { group ->
            val amount = sum(Accounting.transfers(book, group.id).mapNotNull { transfer ->
                when { transfer.from == friendId && transfer.to == "self" -> transfer.amount; transfer.from == "self" && transfer.to == friendId -> Math.negateExact(transfer.amount); else -> null }
            })
            FriendLedgerPosition(group.id, amount, group.archived, book.sharedGroups.any { it.groupId == group.id && it.revoked }, book.pendingChanges.any { it.groupId == group.id && it.error != null })
        }
    }
    /** Same sign/convention as Accounting.friendBalances: positive means the friend owes you. */
    fun net(positions: List<FriendLedgerPosition>): Long = sum(positions.map { it.owedToSelf })
    fun suggestedAmount(book: Book, friendId: String, from: String, to: String): Long {
        val net = net(basis(book, friendId))
        return when { from == friendId && to == "self" && net > 0 -> net; from == "self" && to == friendId && net < 0 -> Math.negateExact(net); else -> 0L }
    }
    private fun writable(book: Book, groupId: String) {
        val group = requireNotNull(book.groups.find { it.id == groupId }) { "A payment group no longer exists. Review the updated balances." }
        val shared = book.sharedGroups.find { it.groupId == groupId }
        require(!group.deleted) { "Restore ${group.name} before recording a payment." }
        require(!group.archived || (group.kind == "Direct" && shared == null)) { "Restore ${group.name} before recording its part of this payment." }
        require(shared?.revoked != true) { "${group.name} is read-only. Its balance cannot be changed by this payment." }
        require(book.pendingChanges.none { it.groupId == groupId && it.error != null }) { "Resolve the pending change in ${group.name} before recording this payment." }
    }
    fun plan(book: Book, payment: Settlement, friendId: String): FriendSettlementPlan {
        val positions = basis(book, friendId)
        require(setOf(payment.from, payment.to) == setOf("self", friendId)) { "Choose yourself and this friend for a payment across balances." }
        require(!payment.deleted) { "A deleted payment cannot be recorded again." }
        BookValidation.settlement(payment, Group(id = directMarker(friendId), name = "Friend payment", members = listOf("self", friendId), kind = "Direct"))
        val amounts = linkedMapOf<String, Long>()
        var remaining = payment.amount
        for (position in positions) {
            val matching = if (payment.from == friendId) position.owedToSelf else Math.negateExact(position.owedToSelf)
            if (matching <= 0 || remaining == 0L) continue
            writable(book, position.groupId)
            val portion = minOf(remaining, matching)
            amounts[position.groupId] = portion
            remaining = Math.subtractExact(remaining, portion)
        }
        if (remaining > 0) {
            val direct = book.groups.filter { !it.deleted && it.kind == "Direct" && it.members.toSet() == setOf("self", friendId) }.minByOrNull { it.id }
            if (direct != null) writable(book, direct.id)
            val target = direct?.id ?: directMarker(friendId)
            amounts[target] = Math.addExact(amounts[target] ?: 0L, remaining)
        }
        val reference = if (amounts.size > 1) {
            // Group collaborators may see this portion, but must not learn amounts from other groups.
            "Allocated portion of one payment." + payment.reference.trim().takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty()
        } else payment.reference.trim()
        require(reference.length <= 1000) { "Shorten the payment note so its allocation details fit within 1,000 characters." }
        val records = amounts.entries.mapIndexed { index, (groupId, amount) ->
            val recordId = if (index == 0) payment.id else UUID.nameUUIDFromBytes("kitna:payment:${payment.id}:$groupId".toByteArray(StandardCharsets.UTF_8)).toString()
            payment.copy(id = recordId, groupId = groupId, amount = amount, reference = reference)
        }
        check(sum(records.map { it.amount }) == payment.amount)
        return FriendSettlementPlan(payment.copy(reference = payment.reference.trim()), friendId, positions, records)
    }
    private fun sameSavedRecord(book: Book, expected: Settlement, saved: Settlement, friendId: String): Boolean {
        val target = if (expected.groupId == directMarker(friendId)) book.groups.firstOrNull { !it.deleted && it.id == saved.groupId && it.kind == "Direct" && it.members.toSet() == setOf("self", friendId) }?.id ?: return false else expected.groupId
        return expected.copy(groupId = target) == saved
    }
    /** All portions and all outbox commands are subsequently persisted by one ViewModel mutation. */
    fun save(book: Book, plan: FriendSettlementPlan): Book {
        val existing = plan.records.map { expected -> book.settlements.find { it.id == expected.id } }
        if (existing.any { it != null }) {
            require(existing.indices.all { index -> existing[index]?.let { sameSavedRecord(book, plan.records[index], it, plan.friendId) } == true }) { "This payment is already saved or changed. Review its history before recording it again." }
            return book
        }
        require(book.settlements.none { it.id == plan.payment.id }) { "This payment is already saved. Open it from history to edit it." }
        require(basis(book, plan.friendId) == plan.basis) { "These balances changed. Refresh the allocation before saving; your amount and note are kept." }
        require(FriendSettlements.plan(book, plan.payment, plan.friendId) == plan) { "The payment allocation changed. Review it before saving." }
        var updated = book
        for (record in plan.records) {
            val groupId = if (record.groupId == directMarker(plan.friendId)) {
                val (withDirect, id) = BookActions.directGroup(updated, plan.friendId); updated = withDirect; id
            } else record.groupId
            val group = requireNotNull(updated.groups.find { it.id == groupId })
            if (group.archived && group.kind == "Direct" && updated.sharedGroups.none { it.groupId == group.id }) updated = BookActions.saveGroup(updated, group.copy(archived = false))
            updated = BookActions.saveSettlement(updated, record.copy(groupId = groupId))
        }
        return updated
    }
}
