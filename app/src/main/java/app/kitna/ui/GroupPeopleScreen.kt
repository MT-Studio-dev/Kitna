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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kitna.KitnaViewModel
import app.kitna.core.*
import kotlinx.coroutines.launch

@Composable internal fun GroupPeopleScreen(book: Book, group: Group, vm: KitnaViewModel, onAdd: () -> Unit, onBack: () -> Unit) {
    var selected by rememberSaveable(group.id) { mutableStateOf<String?>(null) }
    val cloud by vm.cloud.state.collectAsStateWithLifecycle()
    val link = book.sharedGroups.find { it.groupId == group.id }
    val canAdd = !group.archived && (link == null || (!link.revoked && cloud.session != null && link.snapshot?.group?.ownerId == cloud.session?.id))
    val balances = remember(book, group.id) { Accounting.balances(book, group.id) }
    val inactive = book.inactiveMemberIds(group)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        TopAppBar(title = { Text("People") }, navigationIcon = { ActionIcon("back", "Back", onBack) },
            actions = { TextButton(onAdd, enabled = canAdd) { Text("Add members") } })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { ListItem(leadingContent = { GroupAvatar(group, 48) }, headlineContent = { Text(group.name, style = MaterialTheme.typography.titleLarge) }, supportingContent = { Text("${book.activeMemberIds(group).size} people · tap a name for email and member options") }) }
            items(group.members, key = { it }) { id ->
                val person = book.people.find { it.id == id } ?: return@items
                ListItem(modifier = Modifier.clickable(onClickLabel = "View ${person.name}'s member details") { selected = id }.heightIn(min = 80.dp),
                    leadingContent = { Avatar(person.name, size = 44) }, headlineContent = { Text(if(id=="self" && person.name=="You") "You" else person.name + if (id == "self") " (you)" else "") },
                    supportingContent = { Text(when { id in inactive -> "Left group · history kept"; id == "self" -> "Your balance"; link==null -> person.email.ifBlank { "Add email" }; link.snapshot?.participants?.find { it.id==link.people[id] }?.userId != null -> "Joined"; else -> "Not joined yet" }) },
                    trailingContent = { Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val net = balances[id] ?: 0L
                        if(net != 0L) Column(horizontalAlignment = androidx.compose.ui.Alignment.End) { Text(if(net > 0) "gets back" else "owes",style=MaterialTheme.typography.bodySmall,color=if(net > 0) Owed else Owe); Text(money(kotlin.math.abs(net)),style=MaterialTheme.typography.titleMedium,color=if(net > 0) Owed else Owe) }
                        Glyph("chevron") } })
                HorizontalDivider(Modifier.padding(start = 76.dp), thickness = 0.5.dp)
            }
        }
    }
    selected?.takeIf { it in group.members }?.let { id ->
        GroupMemberDetailsSheet(book, group, id, vm, onRemoved = { selected = null; scope.launch { snackbar.showSnackbar("Member removed; their history is kept") } }) { selected = null }
    }
}
