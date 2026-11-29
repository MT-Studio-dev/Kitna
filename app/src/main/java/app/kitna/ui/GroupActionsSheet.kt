@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.kitna.core.*

/** These hints mirror existing rules; the view model and server remain authoritative. */
internal data class GroupActionAvailability(
    val canAddExpense: Boolean,
    val canAddMembers: Boolean,
    val archiveUnavailableReason: String?,
    val showLeave: Boolean,
    val leaveUnavailableReason: String?
)

internal fun groupActionAvailability(book: Book, group: Group, accountId: String?): GroupActionAvailability {
    val link = book.sharedGroups.find { it.groupId == group.id }
    val membership = link?.snapshot?.participants?.find { it.id == link.myParticipantId }
    val accessIssue = when {
        link == null -> null
        link.revoked || membership?.active == false -> "Your access to this group has ended."
        link.accountId != accountId -> "Sign in with this group's Google account to make changes."
        book.pendingChanges.any { it.groupId == group.id && it.error != null } -> "Review this group's unsent changes in Group settings first."
        else -> null
    }
    val owner = link?.snapshot?.group?.ownerId == accountId && accountId != null
    val manageIssue = accessIssue ?: when {
        link != null && link.snapshot == null -> "Finish sharing this group before changing its settings."
        link != null && !owner -> "Only the group owner can change these settings."
        else -> null
    }
    val archiveIssue = manageIssue ?: if (!group.archived && Accounting.transfers(book, group.id).isNotEmpty()) "Settle this group's balances before archiving." else null
    val showLeave = link != null && link.accountId == accountId && !link.revoked && membership?.active == true
    val leaveIssue = when {
        !showLeave -> null
        book.pendingChanges.any { it.groupId == group.id } -> "Send this group's saved changes before leaving."
        owner && link?.snapshot?.participants?.none { it.active && it.userId != null && it.userId != accountId } == true -> "Another friend must join before the owner can leave."
        else -> null
    }
    return GroupActionAvailability(!group.archived && accessIssue == null, !group.archived && manageIssue == null, archiveIssue, showLeave, leaveIssue)
}

@Composable internal fun GroupActionsSheet(
    group: Group,
    availability: GroupActionAvailability,
    busy: Boolean,
    onDismiss: () -> Unit,
    onAddExpense: () -> Unit,
    onAddMembers: () -> Unit,
    onSettings: () -> Unit,
    onArchive: () -> Unit,
    onLeave: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(group.name, Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.titleLarge)
            if (availability.canAddExpense) GroupQuickAction("Add expense", !busy, onAddExpense)
            if (availability.canAddMembers) GroupQuickAction("Add members", !busy, onAddMembers)
            GroupQuickAction("Group settings", !busy, onSettings)
            GroupQuickAction(if (group.archived) "Restore group" else "Archive group", !busy && availability.archiveUnavailableReason == null, onArchive)
            availability.archiveUnavailableReason?.let { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (availability.showLeave) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                GroupQuickAction("Leave group", !busy && availability.leaveUnavailableReason == null, onLeave, destructive = true)
                availability.leaveUnavailableReason?.let { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable private fun GroupQuickAction(label: String, enabled: Boolean, onClick: () -> Unit, destructive: Boolean = false) {
    TextButton(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp), colors = if (destructive) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.textButtonColors()) {
        Row(Modifier.fillMaxWidth()) { Text(label, style = MaterialTheme.typography.bodyLarge) }
    }
}

@Composable internal fun LeaveGroupConfirmation(group: Group, owner: Boolean, busy: Boolean = false, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Leave ${group.name}?") }, text = {
        Text("The group's expense and repayment history stays with its members. Its records will be removed from this phone, and you will lose access." + if (owner) " Ownership will transfer to another friend who has joined." else "")
    }, confirmButton = { TextButton(onConfirm, enabled = !busy) { Text("Leave group", color = MaterialTheme.colorScheme.error) } }, dismissButton = { TextButton(onDismiss) { Text("Stay in group") } })
}
