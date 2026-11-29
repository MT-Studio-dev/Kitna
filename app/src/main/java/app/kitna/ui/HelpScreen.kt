package app.kitna.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Intentionally accepts no book, account, session, error body or identifiers. */
internal fun supportDiagnostics(version: String, sdk: Int, shared: Boolean): String = buildString {
    appendLine("Kitna support details")
    appendLine("App version: $version")
    appendLine("Android API: $sdk")
    appendLine("Record mode: ${if (shared) "Shared groups enabled" else "Local records"}")
    appendLine()
    appendLine("What were you trying to do?")
    appendLine()
    appendLine("What happened instead?")
    appendLine()
    append("No expenses, names, receipt photos, email addresses or sign-in tokens are included automatically. Review this message before sending it.")
}

internal const val KITNA_PRIVACY_URL = "https://mt-studio-dev.github.io/privacy/"
internal const val KITNA_DELETE_ACCOUNT_URL = "https://mt-studio-dev.github.io/delete-account/"
internal fun accountDeletionEmailIntent(): Intent = Intent(Intent.ACTION_SENDTO, Uri.parse(
    "mailto:official.mtstudio.dev@gmail.com?subject=" + Uri.encode("Kitna account deletion request") + "&body=" +
        Uri.encode("Please delete my Kitna account and associated personal data.\n\nI will send this request from the email address I use for Google sign-in to Kitna. Please verify my request and explain any shared-record handling before proceeding.\n\nNo records, receipts, account identifiers or sign-in tokens are attached automatically.")))

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun HelpScreen(onBack: () -> Unit, syncStatus: String = "Local records", onShowOnboarding: () -> Unit = {}) {
    val context = LocalContext.current
    var actionError by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    fun openLink(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { actionError = "No browser could open this link. Try again after enabling a browser." }
    }
    Scaffold(topBar = { TopAppBar(title = { Text("Help & support") }, navigationIcon = { ActionIcon("back", "Back", onBack) }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("A clear record. A happier crew.", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
            Text(syncStatus, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HelpPanel("Privacy & account deletion") {
                Text("Use Kitna locally without an account, or sign in with Google when you choose to share. Read how your information is used and request deletion of your Kitna account and associated personal data.")
                OutlinedButton(onClick = { openLink(KITNA_PRIVACY_URL) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Privacy policy") }
                OutlinedButton(onClick = { openLink(KITNA_DELETE_ACCOUNT_URL) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Request account deletion") }
                Text("Deletion requests are handled by MT Studio after verifying your identity. Opening the page or an email draft does not delete anything. Erase all local data in Settings only clears this device; it does not delete your cloud account.")
                TextButton(onClick = {
                    runCatching { context.startActivity(accountDeletionEmailIntent()) }
                        .onFailure { actionError = "No email app is available. Open Request account deletion, or write to official.mtstudio.dev@gmail.com from your email service." }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Compose deletion request email") }
                Text("Send from the email address used for Google sign-in. Review the draft yourself. No records or sign-in details are attached.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HelpPanel("Add an expense") {
                Text("From a group, enter a description and amount, then tap the checkmark to save. You pay, everyone splits equally, and the date is today by default. From Friends or the main Add expense action, choose friends or a group; no permanent group is required.")
                Text("Tap you or equally to change the payer or split. Use the bottom toolbar for a group, date, receipt or note. Category selection is optional. Multiple payers must add up exactly to the bill.")
                Text("Duplicate expense makes a new bill with today's date. It copies the amount and split so you can adjust them; photos stay with the original expense.")
            }
            HelpPanel("Friends and invitations") {
                Text("Add a friend using only their name, or choose one contact from the Android picker. Select several saved friends together inside a group's Add members screen. An email address or Google account is not required for local tracking.")
                Text("Share an invitation link through your usual messaging app. The recipient opens Kitna, signs in if needed, and explicitly accepts. Incoming invitations appear in Invitations. A group code remains a fallback. Sending an email invitation saves an invitation for that verified address; Kitna does not send an email or SMS automatically.")
                Text("A forwarded link does not prove who owns a historical participant. Kitna may ask you to confirm an accepted friend's account before connecting their existing records.")
            }
            HelpPanel("Choose a split") {
                Text("Equal divides the total between selected people. Exact amounts assigns each person's amount. Percentages must total 100%. Shares use whole-number weights, and Adjustments add or subtract an amount before splitting the remainder equally.")
                Text("Amounts are calculated in paise. A one-paise difference between people can be normal when a bill cannot be divided evenly.")
            }
            HelpPanel("Understand balances and settle up") {
                Text("Paid for expenses is what someone contributed. Their share is what they consumed. A balance combines those figures with repayments already recorded.")
                Text("Settle up records cash, UPI or another payment you made outside Kitna. It does not send money or verify a bank transfer. Review the payer, recipient and amount before saving.")
                Text("Debt simplification can reduce the number of repayments inside a group while keeping each person's net balance unchanged.")
            }
            HelpPanel("Budget and expense colours") {
                Text("Trip budgets compare the whole group's active expenses with its spending limit. Repayments are separate and do not add to trip spending.")
                Text("Budget labels describe progress from on track to over budget. Both themes use readable status colours. Larger expenses use stronger visual emphasis; that does not mean the expense is a debt or an error.")
            }
            HelpPanel("Shared groups and offline records") {
                Text("Google sign-in identifies your account. Joining a shared group requires an invitation; a friend's name by itself does not connect their account.")
                Text("Shared records and receipt photos are available to the group's authorised members. Offline records may be older than the server. Pending changes still need server acceptance; review a conflict instead of assuming it has synced.")
            }
            HelpPanel("Your records and backups") {
                Text("Kitna is created by MT Studio. For privacy questions or account-data requests, contact official.mtstudio.dev@gmail.com.")
                Text("Kitna stores the names, expenses, allocations, repayments, comments, history and receipt photos you enter. Local records stay in the app's private storage. Sharing a group sends that group's records and photos to Supabase for its members to access.")
                Text("Google sign-in supplies basic account information for authentication. It does not give Kitna access to Gmail, Google Contacts, Drive or your bank account. Add from contacts reads only the contact you choose using Android's picker.")
                Text("Complete ZIP backups contain personal records and photos. Keep them somewhere private. Uninstalling or clearing app storage removes local records; erasing local data does not automatically remove records retained by other members of a shared group.")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { openLink("https://policies.google.com/privacy") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Google privacy") }
                    TextButton(onClick = { openLink("https://supabase.com/privacy") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Supabase privacy") }
                }
            }
            HelpPanel("Report a problem") {
                Text("MT Studio · official.mtstudio.dev@gmail.com")
                Text("Share a short description of what you tried and what happened. The message includes the app version, Android API and record mode. Your book, photos, names and sign-in details are not attached.")
                OutlinedButton(onClick = {
                    val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "Unknown"
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Kitna support")
                        putExtra(Intent.EXTRA_TEXT, supportDiagnostics(version, Build.VERSION.SDK_INT, syncStatus != "Local records"))
                    }
                    runCatching { context.startActivity(Intent.createChooser(send, "Share Kitna support details")) }
                        .onFailure { actionError = "Could not open sharing. Try again after enabling a sharing app." }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(4.dp)) { Text("Share support details") }
                Text("Choose a recipient yourself and review the message before sending it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:official.mtstudio.dev@gmail.com")).putExtra(Intent.EXTRA_SUBJECT, "Kitna support")) }
                        .onFailure { actionError = "No email app is available. You can write to official.mtstudio.dev@gmail.com from your email service." }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Contact MT Studio") }
                TextButton(onClick = { openLink("https://github.com/MT-Studio-dev") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("MT Studio on GitHub") }
            }
            actionError?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error) }
            OutlinedButton(onClick = onShowOnboarding, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(4.dp)) { Text("Show setup guide") }
        }
    }
}

@Composable private fun HelpPanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(4.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}
