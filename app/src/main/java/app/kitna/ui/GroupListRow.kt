package app.kitna.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kitna.core.*

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun GroupListRow(book: Book, group: Group, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val net = Accounting.balances(book, group.id)["self"] ?: 0
    val transfers = Accounting.transfers(book, group.id)
    val transfer = transfers.firstOrNull { it.from == "self" || it.to == "self" }
    val summary = when {
        group.archived -> "Archived"
        net > 0 -> "you are owed ${money(net)}"
        net < 0 -> "you owe ${money(-net)}"
        transfers.isNotEmpty() -> if (transfer == null) "Other balances open" else "Open balances"
        book.expenses.none { it.groupId == group.id && !it.deleted } -> "no expenses"
        else -> "settled up"
    }
    Row(Modifier.fillMaxWidth().combinedClickable(onClickLabel = "Open ${group.name}", onClick = onClick, onLongClickLabel = "Group actions for ${group.name}", onLongClick = onLongClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        GroupAvatar(group, 76)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(group.name, style = MaterialTheme.typography.titleMedium)
            Text(summary, color = if (net > 0) Owed else if (net < 0) Owe else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, fontWeight = if (net != 0L) FontWeight.Medium else FontWeight.Normal)
            if (transfer != null) Text(if (transfer.to == "self") "${book.personName(transfer.from)} owes you ${money(transfer.amount)}" else "You owe ${book.personName(transfer.to)} ${money(transfer.amount)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onLongClick != null) IconButton(onLongClick, Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "More actions for ${group.name}" }) {
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Canvas(Modifier.size(24.dp)) { listOf(.25f, .5f, .75f).forEach { y -> drawCircle(color, radius = size.width / 12f, center = Offset(size.width / 2f, size.height * y)) } }
        }
    }
}
