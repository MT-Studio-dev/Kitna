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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kitna.KitnaViewModel
import app.kitna.core.*
import kotlinx.coroutines.launch

@Composable internal fun GroupSettingsScreen(book: Book, group: Group, vm: KitnaViewModel, onEdit: () -> Unit, onMembers: () -> Unit, onBack: () -> Unit) {
    val cloud by vm.cloud.state.collectAsStateWithLifecycle()
    val link = book.sharedGroups.find { it.groupId == group.id }
    val balances = Accounting.balances(book, group.id)
    val availability = groupActionAvailability(book, group, cloud.session?.id)
    val scope = rememberCoroutineScope()
    var leave by remember { mutableStateOf(false) }
    var addingMembers by rememberSaveable { mutableStateOf(false) }
    if (addingMembers) { AddFriendsScreen(book, vm, group, onClose = { addingMembers = false }, onAccount = onMembers); return }
    var error by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Scaffold(topBar = { TopAppBar(title = { Text("Group settings") }, navigationIcon = { ActionIcon("back", "Back", onBack) }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) { GroupAvatar(group, 56); Column(Modifier.weight(1f)) { Text(group.name, style = MaterialTheme.typography.titleLarge); Text(group.kind, color = MaterialTheme.colorScheme.onSurfaceVariant) }; ActionIcon("edit", "Edit group", onEdit) } }
            item { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
            item { GroupInviteCard(book, group, vm, onMembers) }
            item { SectionLabel("Group members"); TextButton({ addingMembers = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Glyph("add", color = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(12.dp)); Text("Add members") } }
            items(group.members, key = { it }) { id ->
                val person = book.people.first { it.id == id }
                val net = balances[id] ?: 0
                val participant = link?.snapshot?.participants?.find { it.id == link.people[id] }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Avatar(person.name, size = 44)
                    Column(Modifier.weight(1f)) { Text(person.name + if (id == "self") " (you)" else "", style = MaterialTheme.typography.bodyLarge); Text(if (id == "self") "You" else if (participant?.active == false) "Left group" else if (participant?.userId != null) "Joined" else if (link != null && person.email.isNotBlank()) "Invited" else "No account needed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (net != 0L) Column(horizontalAlignment = Alignment.End) { Text(if (net > 0) "gets back" else "owes", style = MaterialTheme.typography.bodySmall, color = if (net > 0) Owed else Owe); Text(money(kotlin.math.abs(net)), fontWeight = FontWeight.Medium, color = if (net > 0) Owed else Owe) }
                }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.outlineVariant); TextButton(onEdit, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Edit group, budget & appearance") } }
            if (availability.showLeave) item {
                TextButton({ leave = true }, enabled = !cloud.busy && availability.leaveUnavailableReason == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Leave group", color = MaterialTheme.colorScheme.error) }
                availability.leaveUnavailableReason?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                error?.let { Text(it, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (leave) LeaveGroupConfirmation(group, link?.snapshot?.group?.ownerId == cloud.session?.id, busy = cloud.busy || !availability.showLeave || availability.leaveUnavailableReason != null, onDismiss = { leave = false }, onConfirm = { leave = false; scope.launch { vm.cloud.leaveGroup(group.id).onSuccess { onBack() }.onFailure { error = it.message } } })
}
