package app.kitna.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.kitna.core.Book
import app.kitna.core.Expense
import app.kitna.data.CloudUiState

internal enum class ExpenseSharingLabel(val text: String) {
    OnPhone("Saved on this phone"), Waiting("Waiting for connection"), Sharing("Sharing…"), Shared("Shared"), Attention("Needs attention")
}
internal data class ExpenseSharingState(val label: ExpenseSharingLabel, val canRetry: Boolean = false, val needsReview: Boolean = false)

/** A group link alone does not prove this expense (or its newest edit) has reached other people. */
internal fun expenseSharingState(book: Book, expense: Expense, cloud: CloudUiState): ExpenseSharingState {
    val link = book.sharedGroups.find { it.groupId == expense.groupId } ?: return ExpenseSharingState(ExpenseSharingLabel.OnPhone)
    if (link.revoked || link.accountId != cloud.session?.id) return ExpenseSharingState(ExpenseSharingLabel.Attention, needsReview = true)
    val remoteId = link.entities["expense:${expense.id}"]
    val changes = book.pendingChanges.filter { it.groupId == link.groupId && it.accountId == link.accountId && (it.kind == "share" || it.kind == "expense" && it.entityId == remoteId) }
    if (changes.any { it.error != null || it.conflict }) return ExpenseSharingState(ExpenseSharingLabel.Attention, needsReview = true)
    if (changes.any { it.id in cloud.activeChangeIds }) return ExpenseSharingState(ExpenseSharingLabel.Sharing)
    if (changes.isNotEmpty()) {
        val waiting = changes.any { it.id in cloud.waitingChangeIds }
        return ExpenseSharingState(if (waiting) ExpenseSharingLabel.Waiting else ExpenseSharingLabel.OnPhone,
            canRetry = !cloud.busy && changes.any { it.id in cloud.retryableChangeIds })
    }
    val accepted = remoteId != null && link.snapshot?.records?.any { it.kind == "expense" && it.id == remoteId } == true
    return if (accepted) ExpenseSharingState(ExpenseSharingLabel.Shared) else ExpenseSharingState(ExpenseSharingLabel.Attention, needsReview = true)
}

internal fun expenseSavedMessage(book: Book, expenseId: String, cloud: CloudUiState): String {
    val expense = book.expenses.find { it.id == expenseId } ?: return "Saved on this phone"
    return when (expenseSharingState(book, expense, cloud).label) {
        ExpenseSharingLabel.Shared -> "Expense shared"
        ExpenseSharingLabel.Sharing -> "Saved on this phone · sharing…"
        ExpenseSharingLabel.Waiting -> "Saved on this phone · waiting for connection"
        ExpenseSharingLabel.Attention -> "Saved on this phone · needs attention"
        ExpenseSharingLabel.OnPhone -> "Saved on this phone"
    }
}

@Composable internal fun ExpenseSharingStatus(
    book: Book, expense: Expense, cloud: CloudUiState, modifier: Modifier = Modifier,
    onRetry: ((Expense) -> Unit)? = null, onReview: ((Expense) -> Unit)? = null
) {
    val status = expenseSharingState(book, expense, cloud)
    Row(modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (status.label == ExpenseSharingLabel.Sharing) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        Text(status.label.text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = if (status.needsReview) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        if (status.canRetry && onRetry != null) TextButton(onClick = { onRetry(expense) }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Retry sharing ${expense.description}" }) { Text("Retry") }
        if (status.needsReview && onReview != null) TextButton(onClick = { onReview(expense) }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Review sharing ${expense.description}" }) { Text("Review") }
    }
}
