@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.kitna.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kitna.KitnaViewModel
import app.kitna.core.*
import kotlinx.coroutines.launch

@Composable internal fun GroupSettingsScreen(book: Book, group: Group, vm: KitnaViewModel, onEdit: () -> Unit, onMembers: () -> Unit, onBack: () -> Unit, onDeleted: (() -> Unit)? = null) {
    val cloud by vm.cloud.state.collectAsStateWithLifecycle()
    val link = book.sharedGroups.find { it.groupId == group.id }
    val balances = Accounting.balances(book, group.id)
    val availability = groupActionAvailability(book, group, cloud.session?.id)
    val canDelete = link == null || (!link.revoked && cloud.session != null && link.accountId == cloud.session?.id && link.snapshot?.group?.ownerId == cloud.session?.id)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var leave by remember { mutableStateOf(false) }
    var delete by rememberSaveable(group.id) { mutableStateOf(false) }
    var splitDefault by rememberSaveable(group.id) { mutableStateOf(false) }
    var localBusy by remember { mutableStateOf(false) }
    val saving by vm.saving.collectAsStateWithLifecycle()
    val busy = localBusy || saving || cloud.busy
    val canManage = !group.archived && !group.deleted && (link == null || (canDelete && cloud.ready == true && !link.needsRefresh && book.pendingChanges.none { it.groupId == group.id }))
    var addingMembers by rememberSaveable { mutableStateOf(false) }
    var selectedMemberId by rememberSaveable(group.id) { mutableStateOf<String?>(null) }
    if (addingMembers) { AddFriendsScreen(book, vm, group, onClose = { addingMembers = false }, onAccount = onMembers); return }
    var error by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = { TopAppBar(title = { Text("Group settings") }, navigationIcon = { ActionIcon("back", "Back", onBack) }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) { GroupAvatar(group, 56); Column(Modifier.weight(1f)) { Text(group.name, style = MaterialTheme.typography.titleLarge); Text(group.kind, color = MaterialTheme.colorScheme.onSurfaceVariant) }; ActionIcon("edit", "Edit group", onEdit) } }
            item { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
            item { SectionLabel("Group members") }
            item { ListItem(headlineContent = { Text("Add members") }, supportingContent = { Text(if (link != null && !canDelete) "Only the group owner can add members" else "${book.activeMemberIds(group).size} included in new expenses") }, leadingContent = { Glyph("add", color = MaterialTheme.colorScheme.primary) }, trailingContent = { Glyph("chevron") }, modifier = Modifier.clickable(enabled = canManage && !busy) { addingMembers = true }.heightIn(min = 64.dp)) }
            item { ListItem(headlineContent = { Text("Sharing and sync") },
                supportingContent = { Text(if (link == null) "Share this group with friends" else "Manage access and review pending changes") },
                leadingContent = { Glyph("groups") }, trailingContent = { Glyph("chevron") },
                modifier = Modifier.clickable(onClick = onMembers).heightIn(min = 64.dp)) }
            item { GroupInviteCard(book, group, vm, onMembers, compact = true) }
            items(group.members, key = { it }) { id ->
                val person = book.people.first { it.id == id }
                val net = balances[id] ?: 0
                val participant = link?.snapshot?.participants?.find { it.id == link.people[id] }
                val inactive = id in book.inactiveMemberIds(group)
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClickLabel = "View ${person.name}'s member details") { selectedMemberId = id }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Avatar(person.name, size = 44)
                    Column(Modifier.weight(1f)) { Text(person.name + if (id == "self") " (you)" else "", style = MaterialTheme.typography.bodyLarge); Text(if (inactive) "Left group" else if (id == "self") "You" else if (participant?.userId != null) "Joined" else if (link != null) "Not joined yet" else "No account needed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (net != 0L) Column(horizontalAlignment = Alignment.End) { Text(if (net > 0) "gets back" else "owes", style = MaterialTheme.typography.bodySmall, color = if (net > 0) Owed else Owe); Text(money(kotlin.math.abs(net)), fontWeight = FontWeight.Medium, color = if (net > 0) Owed else Owe) }
                    Glyph("chevron", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant); SectionLabel("Advanced settings") }
            item { TextButton({ splitDefault = true }, enabled = !busy && !group.deleted, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Your default split") }; Text("Personal to this account and group on this phone.", Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            item {
                ListItem(headlineContent = { Text("Simplify debts") }, supportingContent = { Text("Suggest fewer repayments while keeping everyone's total balance the same. Who pays whom may change.") },
                    trailingContent = { Switch(group.simplifyDebts, onCheckedChange = { enabled ->
                        if (canManage && !busy) scope.launch { localBusy = true; error = null
                            vm.saveGroup(group.copy(simplifyDebts = enabled), original = group).onSuccess { snackbar.showSnackbar("Debt simplification ${if (enabled) "on" else "off"}") }.onFailure { error = it.message }
                            localBusy = false
                        }
                    }, enabled = canManage && !busy, modifier = Modifier.semantics { contentDescription = "Simplify group debts" }) })
                if (link != null) Text(if (canDelete) "This setting affects everyone in this group. Sync pending changes before editing it." else "The group owner manages this setting for everyone.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { ListItem(headlineContent = { Text("Group details") }, supportingContent = { Text("Name, type, budget & appearance") }, trailingContent = { Glyph("chevron") }, modifier = Modifier.clickable(enabled = canManage && !busy, onClick = onEdit).heightIn(min = 64.dp)) }
            if (availability.showLeave) item {
                TextButton({ leave = true }, enabled = !cloud.busy && availability.leaveUnavailableReason == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Leave group", color = MaterialTheme.colorScheme.error) }
                availability.leaveUnavailableReason?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                TextButton({ delete = true }, enabled = !busy && canDelete, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Delete group", color = MaterialTheme.colorScheme.error) }
                if (link != null && !canDelete) Text("Only the signed-in group owner can delete this shared group for everyone.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (link != null && canDelete && !cloud.groupDeletionReady) Text("Deleting this shared group for everyone needs a Kitna service update. Leaving and archiving remain available.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (leave) LeaveGroupConfirmation(group, link?.snapshot?.group?.ownerId == cloud.session?.id, busy = cloud.busy || !availability.showLeave || availability.leaveUnavailableReason != null, onDismiss = { leave = false }, onConfirm = { leave = false; scope.launch { vm.cloud.leaveGroup(group.id).onSuccess { onBack() }.onFailure { error = it.message } } })
    if (delete) AlertDialog(onDismissRequest = { if (!busy) delete = false }, title = { Text("Delete ${group.name}?") }, text = {
        Text((if (link != null) "This will delete the shared group for everyone, not just remove your access. " else "") + "The group will leave the groups list and its balances will no longer count in totals. This does not record any repayments." + (if (Accounting.transfers(book, group.id).isNotEmpty()) " This group still has unpaid balances. Deleting it hides those debts without settling them." else "") + " Its expenses, repayments and members are retained. " + (if (link != null) "The owner can restore the group from Settings → Recently deleted." else "Restore the group from Settings → Recently deleted to bring them back."))
    }, confirmButton = {
        TextButton({
            if (!busy) scope.launch { localBusy = true; error = null; vm.deleteGroup(group.id).onSuccess { delete = false; (onDeleted ?: onBack)() }.onFailure { error = it.message; delete = false }; localBusy = false }
        }, enabled = !busy && canDelete) { Text(if (localBusy) "Deleting…" else "Delete group", color = MaterialTheme.colorScheme.error) }
    }, dismissButton = { TextButton({ delete = false }, enabled = !busy) { Text("Cancel") } })
    if (splitDefault) GroupSplitDefaultEditor(book, group, cloud.session?.id, onDismiss = { splitDefault = false }, onSaved = { splitDefault = false; scope.launch { snackbar.showSnackbar("Default split saved") } })
    selectedMemberId?.takeIf { it in group.members }?.let { id -> GroupMemberDetailsSheet(book, group, id, vm, onRemoved = { selectedMemberId = null; scope.launch { snackbar.showSnackbar("Member removed; their history is kept") } }) { selectedMemberId = null } }
}
