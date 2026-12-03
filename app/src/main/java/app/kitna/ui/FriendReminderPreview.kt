package app.kitna.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kitna.core.*

internal data class FriendReminderDraft(
    val personId: String,
    val recipient: String,
    val amount: Long,
    val owedToYou: Long,
    val owedByYou: Long,
    val message: String
) {
    val hasOpposingBalances: Boolean get() = owedByYou > 0
}

/** Only the user's own pairwise balances are included; group names and other members stay private. */
internal fun friendReminderDraft(book: Book, personId: String): FriendReminderDraft? {
    val friend = book.people.firstOrNull { it.id == personId && it.id != "self" } ?: return null
    val basis = FriendSettlements.basis(book, personId)
    val net = FriendSettlements.net(basis)
    if (net <= 0) return null
    val owedToYou = basis.filter { it.owedToSelf > 0 }.fold(0L) { total, position -> Math.addExact(total, position.owedToSelf) }
    val owedByYou = basis.filter { it.owedToSelf < 0 }.fold(0L) { total, position -> Math.addExact(total, Math.negateExact(position.owedToSelf)) }
    val message = if (owedByYou > 0) {
        "Hi ${friend.name}, Kitna shows ${money(owedToYou)} you owe me and ${money(owedByYou)} I owe you in separate groups or direct expenses. The net balance is ${money(net)} owed to me. Please review those separate balances with me before settling up. Thanks!"
    } else {
        "Hi ${friend.name}, a reminder from Kitna: you owe me ${money(net)} for our shared expenses. Please check the balance when you can. Thanks!"
    }
    return FriendReminderDraft(friend.id, friend.name, net, owedToYou, owedByYou, message)
}

/** No recipient or messaging app is preselected. The user reviews and sends outside Kitna. */
internal fun friendReminderShareIntent(draft: FriendReminderDraft): Intent = Intent.createChooser(
    Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, draft.message) },
    "Share reminder for ${draft.recipient}"
)

@Composable internal fun FriendReminderPreview(book: Book, personId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val draft = friendReminderDraft(book, personId)
    var notice by remember(draft) { mutableStateOf<String?>(null) }
    var error by remember(draft) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (draft == null) "No reminder needed" else "Review reminder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (draft == null) Text("There is no net amount owed to you by this person.")
                else {
                    Text("Recipient: ${draft.recipient}", fontWeight = FontWeight.SemiBold)
                    Text("${if (draft.hasOpposingBalances) "Net amount" else "Amount"} owed to you: ${money(draft.amount)}", style = MaterialTheme.typography.titleMedium)
                    if (draft.hasOpposingBalances) Text("They owe you ${money(draft.owedToYou)} and you owe them ${money(draft.owedByYou)} in separate ledgers. Sharing this reminder does not settle or cancel those balances.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider()
                    Text(draft.message)
                    Text("Review the message, then copy it or choose an app. Select ${draft.recipient} as the recipient before sending.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = {
                        runCatching {
                            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Kitna reminder", draft.message))
                        }.onSuccess { notice = "Reminder copied"; error = null }.onFailure { error = "Could not copy the reminder. Try sharing it instead." }
                    }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Copy reminder") }
                }
                notice?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.primary) }
                error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (draft != null) TextButton(onClick = {
                runCatching { context.startActivity(friendReminderShareIntent(draft)) }.onSuccess { error = null }.onFailure { error = "No sharing app is available. You can copy the reminder instead." }
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Share reminder") }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close") } }
    )
}
