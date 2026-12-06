package app.kitna

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.kitna.core.*
import app.kitna.data.AppUpdates
import app.kitna.data.AppAnnouncements
import app.kitna.data.ReceiptStore
import app.kitna.data.LocalStore
import app.kitna.data.CloudCoordinator
import app.kitna.data.KitnaRuntime
import app.kitna.data.DiagnosticLog
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class KitnaViewModel(application: Application) : AndroidViewModel(application) {
    private val runtime = KitnaRuntime.get(application)
    internal val appUpdates by lazy { AppUpdates(getApplication(), viewModelScope).also { it.initialize() } }
    internal val announcements by lazy { AppAnnouncements(getApplication(), viewModelScope) }
    val store = runtime.store
    val cloud = runtime.cloud
    val book = store.book
    val error = MutableStateFlow<String?>(null)
    private val mutableSaving = MutableStateFlow(false)
    val saving = mutableSaving.asStateFlow()
    private val mutableFileTransferBusy = MutableStateFlow(false)
    val fileTransferBusy = mutableFileTransferBusy.asStateFlow()
    private val commandMutex = Mutex()
    init { retryLoad() }
    fun retryLoad() { viewModelScope.launch {
        try { runtime.load(); error.value = null }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { DiagnosticLog.failure("load_records", failure); error.value = "Could not load your records. Your stored data has been kept. ${failure.message.orEmpty()}" }
    } }
    private suspend fun mutate(
        captureQueued: ((Book) -> Unit)? = null,
        draftId: String? = null,
        newPhotos: List<ReceiptPhoto> = emptyList(),
        transform: (Book) -> Book
    ): Result<Unit> = commandMutex.withLock {
        mutableSaving.value = true
        try {
            val commit: suspend () -> Unit = {
                store.update { current -> SharedBooks.queueChanges(current, transform(current), cloud.state.value.session?.id).also { captureQueued?.invoke(it) } }
            }
            if (draftId == null) commit() else ReceiptStore(getApplication()).saveDraft(draftId, newPhotos, commit)
            cloud.requestSync()
            Result.success(Unit)
        }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { DiagnosticLog.failure("save_records", failure); Result.failure(failure) }
        finally { mutableSaving.value = false }
    }
    suspend fun addPerson(name: String) = mutate { BookActions.addPerson(it, name) }
    suspend fun savePerson(person: Person) = mutate {
        require(person.id=="self" || it.sharedGroups.none { link -> person.id in link.people } || it.people.find { p -> p.id==person.id }?.name==person.name) { "Shared member names come from their account. Rename local-only friends here." }
        BookActions.savePerson(it, person)
    }
    suspend fun renamePerson(id: String, name: String) = mutate { BookActions.renamePerson(it, id, name) }
    suspend fun deletePerson(id: String) = mutate { BookActions.deletePerson(it, id) }
    suspend fun restorePerson(id: String) = mutate { BookActions.restorePerson(it, id) }
    suspend fun renameSelf(name: String) = renamePerson("self", name)
    suspend fun saveGroup(group: Group, original: Group? = null) = mutate {
        require(original == null || it.groups.find { g -> g.id == group.id } == original) { "This group changed while you were editing. Reopen its settings before saving." }
        BookActions.saveGroup(it, group)
    }
    suspend fun addGroup(name: String, members: Set<String>) = saveGroup(Group(name = name, members = members.sorted()))
    suspend fun archive(group: Group) = mutate { BookActions.archive(it, group) }
    suspend fun deleteGroup(id: String): Result<Unit> {
        if (book.value?.sharedGroups?.any { it.groupId == id } == true) return cloud.setGroupDeleted(id, true)
        return mutate { BookActions.deleteGroup(it, id) }
    }
    suspend fun restoreGroup(id: String): Result<Unit> {
        if (book.value?.sharedGroups?.any { it.groupId == id } == true) return cloud.setGroupDeleted(id, false)
        return mutate { BookActions.restoreGroup(it, id) }
    }
    suspend fun saveExpense(expense: Expense, original: Expense? = null, draftId: String? = null, nonGroupMembers: Set<String>? = null) =
        mutate(draftId = draftId, newPhotos = expense.receipts - original?.receipts.orEmpty().toSet()) {
        require(original==null || it.sharedGroups.none { link -> link.groupId==expense.groupId } || it.expenses.find { e -> e.id==expense.id }==original) { "This expense changed on another phone. Your draft is kept; reopen the latest expense before saving." }
        if (nonGroupMembers == null) BookActions.saveExpense(it, expense) else BookActions.saveNonGroupExpense(it, expense, nonGroupMembers)
    }
    suspend fun deleteExpense(expense: Expense): Result<ExpenseDeletionToken> {
        var deletedOriginal: Expense? = null
        var token: ExpenseDeletionToken? = null
        return mutate(captureQueued = { queued -> token = DeletionUndo.captureExpense(queued, requireNotNull(deletedOriginal)) }) {
            val current = requireNotNull(it.expenses.find { value -> value.id == expense.id }) { "Expense no longer exists." }
            require(it.sharedGroups.none { link -> link.groupId == current.groupId } || current == expense) { "This expense changed on another phone. Review it before deleting." }
            deletedOriginal = current
            BookActions.deleteExpense(it, expense.id)
        }.map { requireNotNull(token) }
    }
    suspend fun restoreExpense(id: String) = mutate { BookActions.restoreExpense(it, id) }
    suspend fun undoExpenseDeletion(token: ExpenseDeletionToken) = mutate { DeletionUndo.expense(it, token) }
    suspend fun undoSettlementDeletion(token: SettlementDeletionToken) = mutate { DeletionUndo.settlements(it, token) }
    suspend fun saveSettlement(settlement: Settlement, original: Settlement? = null) = mutate {
        require(original==null || it.sharedGroups.none { link -> link.groupId==settlement.groupId } || it.settlements.find { s -> s.id==settlement.id }==original) { "This repayment changed on another phone. Reopen the latest repayment before saving." }
        BookActions.saveSettlement(it, settlement)
    }
    suspend fun saveDirectSettlement(settlement: Settlement, friendId: String) = mutate { BookActions.saveDirectSettlement(it, settlement, friendId) }
    suspend fun saveFriendSettlement(plan: FriendSettlementPlan) = mutate { FriendSettlements.save(it, plan) }
    suspend fun deleteSettlement(id: String, original: Settlement? = null): Result<SettlementDeletionToken> {
        var deletedOriginal: Settlement? = null
        var token: SettlementDeletionToken? = null
        return mutate(captureQueued = { queued -> token = DeletionUndo.captureSettlements(queued, listOf(requireNotNull(deletedOriginal))) }) {
            val current = requireNotNull(it.settlements.find { value -> value.id == id }) { "Repayment no longer exists." }
            require(original == null || it.sharedGroups.none { link -> link.groupId == current.groupId } || current == original) { "This repayment changed on another phone. Review the latest version before deleting it." }
            deletedOriginal = current
            BookActions.deleteSettlement(it, id)
        }.map { requireNotNull(token) }
    }
    suspend fun comment(expense: Expense, text: String, authorId: String = "self") = mutate { BookActions.comment(it, expense.id, text, authorId) }
    suspend fun saveComment(comment: Comment) = mutate { BookActions.saveComment(it, comment) }
    suspend fun ensureDirectGroup(personId: String): Result<String> {
        var resultId = ""
        return mutate { current -> BookActions.directGroup(current, personId).let { resultId = it.second; it.first } }.map { resultId }
    }
    suspend fun ensureNonGroupLedger(participantIds: Set<String>): Result<String> {
        var resultId = ""
        return mutate { current -> BookActions.nonGroupLedger(current, participantIds).let { resultId = it.second; it.first } }.map { resultId }
    }
    suspend fun saveNonGroupExpense(expense: Expense, participantIds: Set<String>) = saveExpense(expense, nonGroupMembers = participantIds)
    suspend fun addGroupMembers(groupId: String, personIds: Set<String>): Result<Unit> {
        if (book.value?.sharedGroups?.any { it.groupId == groupId } == true) return cloud.addMembers(groupId, personIds)
        return mutate { BookActions.addLocalGroupMembers(it, groupId, personIds) }
    }
    suspend fun removeGroupMember(groupId: String, personId: String): Result<Unit> {
        if (book.value?.sharedGroups?.any { it.groupId == groupId } == true) return cloud.removeMember(groupId, personId)
        return mutate { BookActions.removeLocalGroupMember(it, groupId, personId) }
    }
    suspend fun saveGroupMemberEmail(groupId: String, personId: String, email: String): Result<Unit> {
        if (book.value?.sharedGroups?.any { it.groupId == groupId } == true) return cloud.saveGroupMemberEmail(groupId, personId, email)
        return mutate { BookActions.saveLocalGroupMemberEmail(it, groupId, personId, email) }
    }
    suspend fun resetBook(): Result<Unit> = commandMutex.withLock {
        mutableSaving.value = true
        try { cloud.exclusive { require(cloud.state.value.session==null) { "Log out from Account before erasing this device. Shared groups are kept on the server." }; store.reset() }; error.value = null; Result.success(Unit) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { Result.failure(failure) }
        finally { mutableSaving.value = false }
    }
    suspend fun fileTransfer(action: suspend () -> Unit): Result<Unit> = commandMutex.withLock {
        mutableFileTransferBusy.value = true
        try { cloud.exclusive { action() }; error.value = null; Result.success(Unit) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { Result.failure(failure) }
        finally { mutableFileTransferBusy.value = false }
    }
    fun receiveCloudIntent(uri: Uri) {
        if (app.kitna.data.InvitationLinks.parse(uri) != null) cloud.receive(uri)
        else viewModelScope.launch { book.filterNotNull().first(); cloud.receive(uri) }
    }
    // The process runtime also serves Android's scheduled sync jobs.
}
