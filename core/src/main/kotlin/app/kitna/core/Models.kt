package app.kitna.core

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()
@Serializable data class Person(val id: String = newId(), val name: String, val email: String = "", val phone: String = "", val accountId: String = "", val hiddenFromFriends: Boolean = false)
@Serializable data class Group(
    val id: String = newId(), val name: String, val members: List<String>,
    val archived: Boolean = false, val kind: String = "Group", val simplifyDebts: Boolean = true,
    val icon: String = "group", val color: String = "teal", val budget: Long? = null,
    val inactiveMembers: Set<String> = emptySet(), val deleted: Boolean = false
)
@Serializable data class ReceiptPhoto(
    val id: String = newId(), val name: String, val mimeType: String = "image/jpeg",
    val sizeBytes: Long = 0, val sha256: String = ""
)
@Serializable data class Expense(
    val id: String = newId(), val groupId: String, val description: String,
    val amount: Long, val payers: Map<String, Long>, val shares: Map<String, Long>,
    val category: String = "General", val date: String = LocalDate.now().toString(),
    val deleted: Boolean = false, val notes: String = "", val splitMode: String = "Exact amounts", val splitWeights: Map<String, Long> = emptyMap(),
    val receipts: List<ReceiptPhoto> = emptyList()
)
@Serializable data class Settlement(
    val id: String = newId(), val groupId: String, val from: String, val to: String,
    val amount: Long, val method: String = "Cash", val date: String = LocalDate.now().toString(), val deleted: Boolean = false, val reference: String = ""
)
val newestActivityFirst = compareByDescending<Activity> { it.time }.thenBy { it.id }

@Serializable data class Activity(val id: String = newId(), val groupId: String, val message: String, val time: Long = System.currentTimeMillis(), val expenseId: String? = null, val settlementId: String? = null)
@Serializable data class Comment(val id: String = newId(), val expenseId: String, val text: String, val time: Long = System.currentTimeMillis(), val authorId: String = "self")
@Serializable data class ExpenseRevision(val id: String = newId(), val expense: Expense, val reason: String, val time: Long = System.currentTimeMillis())
@Serializable data class Book(
    val schemaVersion: Int = 1,
    val people: List<Person> = listOf(Person("self", "You")),
    val groups: List<Group> = emptyList(), val expenses: List<Expense> = emptyList(),
    val settlements: List<Settlement> = emptyList(), val activity: List<Activity> = emptyList(),
    val comments: List<Comment> = emptyList(), val revisions: List<ExpenseRevision> = emptyList(),
    val sharedGroups: List<SharedGroupLink> = emptyList(), val pendingChanges: List<SharedChange> = emptyList()
)
data class Transfer(val from: String, val to: String, val amount: Long)

/** Hidden ledgers retain the established accounting/backup format without creating visible groups. */
val Group.isNonGroup: Boolean get() = kind == "Direct" || kind == "Non-group"

/** Keep ledger identities available for old expenses and repayments. */
fun Book.inactiveMemberIds(group: Group): Set<String> {
    val link = sharedGroups.find { it.groupId == group.id }
    val remoteInactive = link?.snapshot?.participants.orEmpty().filterNot { it.active }.map { it.id }.toSet()
    return group.inactiveMembers + link?.people.orEmpty().filterValues { it in remoteInactive }.keys
}

fun Book.activeMemberIds(group: Group): List<String> = group.members - inactiveMemberIds(group)

/** Removed friends keep their identities in records. New debt makes them visible again. */
fun Book.isFriendVisible(id: String): Boolean {
    val person = people.find { it.id == id && it.id != "self" } ?: return false
    return !person.hiddenFromFriends || FriendSettlements.basis(this, id).any { it.owedToSelf != 0L }
}

fun Book.visibleFriends(): List<Person> = people.filter { isFriendVisible(it.id) }

/** Retained deleted records are excluded from live selectors, but remain in portable backups. */
fun Book.activeGroups(): List<Group> = groups.filterNot { it.deleted }
fun Book.activeExpenses(): List<Expense> {
    val active = activeGroups().map { it.id }.toSet()
    return expenses.filter { !it.deleted && it.groupId in active }
}
fun Book.activeSettlements(): List<Settlement> {
    val active = activeGroups().map { it.id }.toSet()
    return settlements.filter { !it.deleted && it.groupId in active }
}
