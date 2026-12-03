@file:OptIn(ExperimentalMaterial3Api::class)
package app.kitna.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.kitna.KitnaViewModel
import app.kitna.core.*

@Composable internal fun NavigationScreen(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    footer: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(title = { Text(title) }, navigationIcon = { ActionIcon("back", "Back", onBack) }, actions = actions)
    }, bottomBar = footer) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) { content() }
    }
}

@Composable internal fun FriendSettingsScreen(book: Book, friend: Person, vm: KitnaViewModel, onEdit: () -> Unit,
    onGroup: (Group) -> Unit, onRemoved: () -> Unit, onBack: () -> Unit) {
    NavigationScreen("Friend settings", onBack) {
        ListItem(leadingContent = { Avatar(friend.name) }, headlineContent = { Text(friend.name) },
            supportingContent = { if (friend.email.isNotBlank()) Text(friend.email) })
        TextButton(onEdit, Modifier.padding(horizontal = 16.dp)) { Text("Edit information") }
        HorizontalDivider()
        SectionLabel("Shared groups")
        val groups = book.activeGroups().filter { !it.isNonGroup && friend.id in book.activeMemberIds(it) }
        if (groups.isEmpty()) Text("No shared groups", Modifier.padding(horizontal = 20.dp))
        groups.forEach { group ->
            ListItem(modifier = Modifier.clickable { onGroup(group) }, leadingContent = { GroupAvatar(group) },
                headlineContent = { Text(group.name) }, trailingContent = { Glyph("chevron") })
        }
        HorizontalDivider(Modifier.padding(top = 16.dp))
        SectionLabel("Manage relationship")
        FriendRelationshipActions(book, friend, vm, onRemoved, onBack)
    }
}

@Composable internal fun PaymentDetails(book: Book, payment: Settlement?, onEdit: () -> Unit,
    onRestore: () -> Unit, onDelete: (Settlement) -> Unit, onBack: () -> Unit) {
    var reviewed by remember { mutableStateOf<Settlement?>(null) }
    var menu by remember { mutableStateOf(false) }
    val editable = payment != null && book.groups.any { it.id == payment.groupId && !it.deleted && !it.archived }
    NavigationScreen("Payment details", onBack, actions = {
        if (editable && !payment.deleted) Box {
            ActionIcon("more", "Payment actions") { menu = true }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Delete payment") }, onClick = { menu = false; reviewed = payment })
            }
        }
        if (editable) TextButton(if (payment.deleted) onRestore else onEdit) {
            Text(if (payment.deleted) "Restore" else "Edit")
        }
    }) {
        if (payment == null) Text("This payment is unavailable.", Modifier.padding(20.dp))
        else Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${book.personName(payment.from)} paid ${book.personName(payment.to)}", style = MaterialTheme.typography.titleLarge)
            Text(money(payment.amount), style = MaterialTheme.typography.headlineLarge)
            Text("${book.groupName(payment.groupId)} · ${payment.date}")
            val link = book.sharedGroups.find { it.groupId == payment.groupId }
            val remoteId = link?.entities?.get("settlement:${payment.id}")
            val record = link?.snapshot?.records?.find { it.kind == "settlement" && it.id == remoteId }
            val lastEditor = record?.takeUnless { it.imported }?.actorId?.let { actor ->
                link?.snapshot?.participants?.find { it.userId == actor }?.name
            }
            if (lastEditor != null) Text("Last updated by $lastEditor")
            Text(payment.method)
            if (payment.reference.isNotBlank()) Text(payment.reference)
            if (payment.deleted) Text("Deleted payment", color = MaterialTheme.colorScheme.error)
            HorizontalDivider()
            Text("This records a payment made outside Kitna.")
        }
    }
    reviewed?.let { original ->
        AlertDialog(onDismissRequest = { reviewed = null },
            title = { Text("Delete payment?") },
            text = { Text("Deleting this payment of ${money(original.amount)} will update the balance.") },
            confirmButton = { TextButton({ reviewed = null; onDelete(original) }) { Text("Delete") } },
            dismissButton = { TextButton({ reviewed = null }) { Text("Cancel") } })
    }
}

@Composable internal fun SelectBalanceScreen(book: Book, group: Group, onPair: (String, String) -> Unit, onBack: () -> Unit) {
    val debts = Accounting.transfers(book, group.id)
    var manual by rememberSaveable(group.id) { mutableStateOf(false) }
    var payer by rememberSaveable(group.id) { mutableStateOf<String?>(null) }
    val choosingPeople = manual || debts.isEmpty()
    val back = {
        when {
            payer != null -> payer = null
            manual && debts.isNotEmpty() -> manual = false
            else -> onBack()
        }
    }
    val title = if (!choosingPeople) "Select a balance to settle" else if (payer == null) "Select payer" else "Select recipient"
    NavigationScreen(title, back) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GroupAvatar(group, 48)
            Column(Modifier.weight(1f)) {
                Text(group.name, style = MaterialTheme.typography.titleLarge)
                Text(if (choosingPeople) "Choose who ${if (payer == null) "made" else "received"} the payment"
                    else "${debts.size} outstanding ${if (debts.size == 1) "balance" else "balances"}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (!choosingPeople) {
            debts.forEach { debt ->
                OutlinedCard(onClick = { onPair(debt.from, debt.to) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
                    Row(Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Avatar(book.personName(debt.from), size = 40)
                        Column(Modifier.weight(1f)) {
                            Text("${book.personName(debt.from)} owes ${book.personName(debt.to)}",
                                style = MaterialTheme.typography.bodyMedium)
                            Text(money(debt.amount), style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.primary)
                        }
                        Glyph("chevron")
                    }
                }
            }
            TextButton({ manual = true }, Modifier.padding(horizontal = 16.dp)) { Text("Choose another payment") }
        } else {
            val members = book.activeMemberIds(group)
            if (members.size < 2) Text("Add another member to record a payment.", Modifier.padding(20.dp))
            else members.filter { it != payer }.forEach { id ->
                ListItem(modifier = Modifier.clickable {
                    val from = payer
                    if (from == null) payer = id else onPair(from, id)
                }, headlineContent = { Text(book.personName(id)) }, leadingContent = { Avatar(book.personName(id)) })
            }
        }
    }
}
