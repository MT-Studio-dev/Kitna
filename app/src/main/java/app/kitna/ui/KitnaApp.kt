package app.kitna.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import app.kitna.KitnaViewModel
import app.kitna.core.*
import app.kitna.data.BookBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun KitnaApp(theme:String,onTheme:(String)->Unit,vm:KitnaViewModel=viewModel(),onReportBug:()->Unit={},bugReportSettings:@Composable ()->Unit={}) {
    val book by vm.book.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val fileTransferBusy by vm.fileTransferBusy.collectAsStateWithLifecycle()
    val cloud by vm.cloud.state.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    var tab by rememberSaveable{mutableStateOf("Groups")}
    var route by rememberSaveable{mutableStateOf("main")}
    var returnRoute by rememberSaveable{mutableStateOf("main")}
    var detailReturn by rememberSaveable{mutableStateOf("main")}
    var groupId by rememberSaveable{mutableStateOf<String?>(null)}
    var personId by rememberSaveable{mutableStateOf<String?>(null)}
    var expenseId by rememberSaveable{mutableStateOf<String?>(null)}
    var settlementId by rememberSaveable{mutableStateOf<String?>(null)}
    var query by rememberSaveable{mutableStateOf("")}
    var search by rememberSaveable{mutableStateOf(false)}
    var archived by rememberSaveable{mutableStateOf(false)}
    var showSettled by rememberSaveable{mutableStateOf(false)}
    var filters by rememberSaveable{mutableStateOf(false)}
    var filter by rememberSaveable(stateSaver=ExpenseFilter.Saver){mutableStateOf(ExpenseFilter())}
    var balanceSheet by rememberSaveable{mutableStateOf(false)}
    var restoreUri by rememberSaveable{mutableStateOf<String?>(null)}
    var erase by remember{mutableStateOf(false)}
    var logout by remember{mutableStateOf(false)}
    var duplicateExpense by rememberSaveable{mutableStateOf(false)}
    var createdGroupOptions by rememberSaveable{mutableStateOf(false)}
    var groupActionsId by rememberSaveable{mutableStateOf<String?>(null)}
    var leavingGroupId by rememberSaveable{mutableStateOf<String?>(null)}
    var groupSettingsReturn by rememberSaveable{mutableStateOf("group")}
    val scope=rememberCoroutineScope();val context=LocalContext.current;val snackbar=remember{SnackbarHostState()}
    val appUpdates=vm.appUpdates
    val listStateHolder=rememberSaveableStateHolder()
    LaunchedEffect(route){app.kitna.data.DiagnosticLog.event("screen_"+route.replace(Regex("([A-Z])"),"_$1").lowercase())}
    val onboardingPreferences=remember(context){context.getSharedPreferences("onboarding",android.content.Context.MODE_PRIVATE)}
    var onboarding by rememberSaveable{mutableStateOf(!onboardingPreferences.getBoolean("complete",false))}
    var onboardingError by rememberSaveable{mutableStateOf<String?>(null)}
    var onboardingBusy by remember{mutableStateOf(false)}
    LaunchedEffect(book,route){if(route in setOf("group","groupSettings","groupPeople","tripSummary")&&book?.groups?.any{it.id==groupId&&it.deleted}==true){groupId=null;tab="Groups";route="main"}}
    fun finishOnboarding(){onboardingPreferences.edit().putBoolean("complete",true).apply();onboarding=false}
    LaunchedEffect(book){val loaded=book;if(loaded!=null&&(loaded.people.size>1||loaded.groups.isNotEmpty()||loaded.people.firstOrNull{it.id=="self"}?.name!="You"))finishOnboarding()}
    LaunchedEffect(cloud.pendingInvite,route){if(cloud.pendingInvite!=null&&route !in setOf("expenseEdit","groupEdit","friendEdit","settlementEdit","invitation")){finishOnboarding();returnRoute="main";groupId=null;route="invitation"}}
    val editing = route in setOf("expenseEdit", "groupEdit", "friendEdit", "settlementEdit", "addFriends", "addMembers")
    val requestedGroup = cloud.openGroupId
    var deferredGroup by rememberSaveable(requestedGroup) { mutableStateOf<String?>(null) }
    if (editing && requestedGroup != null && deferredGroup != requestedGroup) {
        AlertDialog(
            onDismissRequest = { vm.cloud.clearGroupNavigation() },
            title = { Text("Open group notification?") },
            text = { Text("Finish editing this screen first. You can save or discard your changes before opening the group.") },
            confirmButton = { TextButton(onClick = { deferredGroup = requestedGroup }) { Text("Open after editing") } },
            dismissButton = { TextButton(onClick = { vm.cloud.clearGroupNavigation() }) { Text("Stay here") } }
        )
    }
    LaunchedEffect(requestedGroup, book != null, editing) {
        val loaded = book ?: return@LaunchedEffect
        if (requestedGroup == null || editing) return@LaunchedEffect
        val opened = loaded.groups.find { it.id == requestedGroup && !it.deleted }
        if (opened != null) {
            finishOnboarding()
            groupId = opened.id
            if (opened.kind == "Direct") {
                personId = opened.members.firstOrNull { it != "self" }
                tab = "Friends"
                route = "friend"
            } else {
                tab = "Groups"
                route = "group"
            }
            query = ""
            search = false
        }
        vm.cloud.clearGroupNavigation()
    }
    val backups=remember(vm.store){BookBackup(context.applicationContext,vm.store)}
    val searchFocus=remember{FocusRequester()}
    val keyboard=LocalSoftwareKeyboardController.current
    LaunchedEffect(search,route,book!=null){if(book!=null&&search&&route in listOf("main","group","friend"))searchFocus.requestFocus()}
    fun edit(target: String, back: String = route) {
        snackbar.currentSnackbarData?.dismiss()
        duplicateExpense = false
        returnRoute = back
        route = target
    }
    fun clearNavigation(){tab="Groups";route="main";returnRoute="main";detailReturn="main";groupId=null;personId=null;expenseId=null;settlementId=null;query="";search=false;filter=ExpenseFilter();archived=false;showSettled=false;groupActionsId=null;leavingGroupId=null;groupSettingsReturn="group"}
    var reminderPersonId by rememberSaveable { mutableStateOf<String?>(null) }
    var chosenPayer by rememberSaveable { mutableStateOf<String?>(null) }
    var chosenRecipient by rememberSaveable { mutableStateOf<String?>(null) }
    var groupsFilter by rememberSaveable { mutableStateOf(BalanceFilter.All) }
    var filterMenu by remember { mutableStateOf(false) }
    var expandedHistoryKey by rememberSaveable { mutableStateOf<String?>(null) }
    var groupBack by rememberSaveable { mutableStateOf("main") }
    fun paymentDetail(payment: Settlement) {
        settlementId = payment.id
        detailReturn = route
        route = "paymentDetail"
    }
    fun detail(e:Expense){expenseId=e.id;detailReturn=route;route="expenseDetail"}
    fun notify(result:Result<Unit>,message:String){scope.launch{snackbar.showSnackbar(result.fold({message},{it.message?:"Could not complete that"}))}}
    fun offerUndo(message:String,restore:suspend ()->Result<Unit>){scope.launch{
        snackbar.currentSnackbarData?.dismiss()
        if(snackbar.showSnackbar(message,actionLabel="Undo",withDismissAction=true,duration=SnackbarDuration.Short)==SnackbarResult.ActionPerformed){
            restore().onFailure{snackbar.showSnackbar(it.message?:"Could not restore this record. Open Recently deleted to review it.")}
        }
    }}
    fun reportFailure(failure:Throwable,fallback:String) {
        val message=failure.message ?: fallback
        if(vm.book.value==null) vm.error.value=message
        else scope.launch { snackbar.showSnackbar(message) }
    }
    val exportBackup=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")){uri->
        val snapshot=book
        if(uri!=null&&snapshot!=null)scope.launch{
            notify(vm.fileTransfer{withContext(Dispatchers.IO){checkNotNull(context.contentResolver.openOutputStream(uri)).use{backups.exportZip(snapshot,it)}}},"Complete backup saved")
        }
    }
    val exportCsv=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")){uri->val snapshot=book;if(uri!=null&&snapshot!=null)scope.launch{notify(vm.fileTransfer{withContext(Dispatchers.IO){checkNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use{it.write(BookExport.csv(snapshot))}}},"CSV exported")}}
    val importBackup=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){
            runCatching{context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}
            restoreUri=uri.toString()
        }
    }
    fun restore(){importBackup.launch(arrayOf("application/zip","application/x-zip-compressed","application/json","text/plain","application/octet-stream"))}
    val b=book
    Box(Modifier.fillMaxSize()){
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
        if(b==null)Column(Modifier.fillMaxSize().safeDrawingPadding(),horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
            if(error==null){CircularProgressIndicator();Text("Opening your records…",Modifier.padding(20.dp))}
            else{Text("Your records could not be opened",style=MaterialTheme.typography.titleLarge);Text(error!!,Modifier.padding(24.dp));OutlinedButton({vm.retryLoad()}){Text("Retry opening records")};OutlinedButton({restore()}){Text("Restore a backup")}}
        }else if(onboarding)OnboardingScreen(onComplete={name->if(!onboardingBusy){onboardingBusy=true;scope.launch{try{vm.renameSelf(name).onSuccess{finishOnboarding()}.onFailure{onboardingError=it.message}}finally{onboardingBusy=false}}}},onSignIn={if(!onboardingBusy){onboardingBusy=true;scope.launch{try{vm.cloud.beginSignIn().onSuccess{url->runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}.onSuccess{finishOnboarding()}.onFailure{onboardingError="Enable a browser to continue with Google."}}.onFailure{onboardingError=it.message}}finally{onboardingBusy=false}}}},busy=onboardingBusy,error=onboardingError)
        else when(route){
            "invitation"->InvitationScreen(vm,onClose={route="main"},onFriendAccepted={tab="Friends";route="main"})
            "invitations"->InvitationsPanel(vm){route=returnRoute}
            "addFriends"->AddFriendsScreen(b,vm,onClose={route=returnRoute},onAccount={edit("shared","addFriends")})
            "addMembers"->AddFriendsScreen(b,vm,group=b.groups.find{it.id==groupId},onClose={route=returnRoute},onAccount={edit("shared","addMembers")})
            "shared","joinGroup"->SharedAccountScreen(b,vm,groupId,joining=route=="joinGroup"){route=if(returnRoute=="group"&&vm.book.value?.groups?.none{it.id==groupId}==true)"main" else returnRoute}
            "groupSettings"->{ val selected=b.groups.find{it.id==groupId&&!it.deleted}; if(selected!=null)GroupSettingsScreen(b,selected,vm,onEdit={edit("groupEdit","groupSettings")},onMembers={edit("shared","groupSettings")},onDeleted={groupId=null;tab="Groups";route="main";scope.launch{snackbar.showSnackbar("Group deleted · restore it in Recently deleted")}},onBack={route=if(vm.book.value?.groups?.any{it.id==groupId&&!it.deleted}==true)groupSettingsReturn else "main"}) else LaunchedEffect(Unit){route="main"} }
            "settings"->SettingsScreen(theme,onTheme,onCsv={exportCsv.launch("kitna-expenses-${LocalDate.now()}.csv")},onBackup={exportBackup.launch("kitna-backup-${LocalDate.now()}.zip")},onRestore={restore()},onTrash={edit("trash")},onClear={erase=true},onBack={route="main"},onNotifications={route="notifications"},onUpdates={route="updates"},onReportBug=onReportBug,bugReportSettings=bugReportSettings)
            "updates"->AppUpdatesScreen(appUpdates){route="settings"}
            "groupPeople"->{val selected=b.groups.find{it.id==groupId};if(selected!=null)GroupPeopleScreen(b,selected,vm,onAdd={edit("addMembers","groupPeople")},onBack={route="group"})else LaunchedEffect(Unit){route="main"}}
            "notifications"->NotificationSettingsScreen { route="settings" }
            "about"->AboutScreen(onBack={route=returnRoute})
            "help"->HelpScreen(onBack={route=returnRoute},syncStatus=if(cloud.session==null)"Local records" else "Google account connected · ${b.pendingChanges.size} pending changes",onShowOnboarding={onboarding=true})
            "expenseEdit"->ExpenseEditor(b,b.expenses.find{it.id==expenseId},groupId,vm,duplicate=duplicateExpense,onSaved={id->scope.launch{vm.book.value?.let{saved->snackbar.showSnackbar(expenseSavedMessage(saved,id,vm.cloud.state.value))}}}){route=returnRoute}
            "groupEdit"->GroupEditor(b,b.groups.find{it.id==groupId},vm,onCreated={id,share->groupId=id;tab="Groups";route="group";query="";filter=ExpenseFilter();createdGroupOptions=true}){route=if(returnRoute=="group"&&vm.book.value?.groups?.none{it.id==groupId}!=false)"main" else returnRoute}
            "friendEdit" -> PersonEditor(b, b.people.find { it.id == personId }, vm) { route = returnRoute }
            "friendSettings" -> {
                val friend = b.people.find { it.id == personId }
                if (friend == null) LaunchedEffect(Unit) { route = "main" }
                else FriendSettingsScreen(b, friend, vm, onEdit = { edit("friendEdit") },
                    onGroup = { groupId = it.id; groupBack = "friendSettings"; route = "group" },
                    onRemoved = {
                        personId = null; tab = "Friends"; route = "main"
                        scope.launch { snackbar.showSnackbar("Removed from friends · history kept") }
                    }, onBack = { route = "friend" })
            }
            "paymentDetail" -> {
                val payment = b.settlements.find { it.id == settlementId }
                PaymentDetails(b, payment, onEdit = { edit("settlementEdit") },
                    onRestore = { if (payment != null) scope.launch {
                        notify(vm.saveSettlement(payment.copy(deleted = false), original = payment), "Payment restored")
                    } }, onDelete = { reviewed -> scope.launch {
                        vm.deleteSettlement(reviewed.id, reviewed).onSuccess { token ->
                            offerUndo("Repayment deleted") { vm.undoSettlementDeletion(token) }
                        }.onFailure { reportFailure(it, "Could not delete payment") }
                    } }, onBack = { route = detailReturn })
            }
            "selectBalance" -> {
                val group = b.activeGroups().find { it.id == groupId && !it.archived }
                if (group == null) LaunchedEffect(Unit) { route = "main" }
                else SelectBalanceScreen(b, group, onPair = { from, to ->
                    chosenPayer = from; chosenRecipient = to
                    settlementId = null; edit("settlementEdit", "selectBalance")
                }, onBack = { route = "group" })
            }
            "settlementEdit" -> {
                val pickedPair = returnRoute in setOf("selectBalance", "groupTransfer", "friendTransfer")
                val previous = when (returnRoute) {
                    "groupTransfer" -> "group"
                    "friendTransfer" -> "friend"
                    else -> returnRoute
                }
                val original = b.settlements.find { it.id == settlementId }
                if (settlementId != null && original == null) LaunchedEffect(Unit) { route = previous }
                else SettlementEditor(
                    b, original, groupId,
                    initialFrom = if (pickedPair) chosenPayer else null,
                    initialTo = if (pickedPair) chosenRecipient else null,
                    vm = vm,
                    onDeleted = { token -> offerUndo("Repayment deleted") { vm.undoSettlementDeletion(token) } },
                    onRecorded = { route = if (previous == "selectBalance") "group" else previous },
                    onClose = { route = previous }
                )
            }
            "expenseDetail"->ExpenseDetails(b,expenseId.orEmpty(),vm,onEdit={expenseId=it.id;groupId=it.groupId;edit("expenseEdit","expenseDetail")},onDuplicate={expenseId=it.id;groupId=it.groupId;edit("expenseEdit","expenseDetail");duplicateExpense=true},onDeleted={original->offerUndo("Expense deleted"){vm.undoExpenseDeletion(original)}}){route=detailReturn}
            "groupTotals" -> {
                val group = b.activeGroups().find { it.id == groupId }
                if (group != null) GroupTotalsScreen(b, group) { route = "group" }
                else LaunchedEffect(Unit) { route = "main" }
            }
            "tripSummary"->{
                val trip=b.groups.find{it.id==groupId && !it.deleted}
                if(trip!=null)TripSummaryScreen(b,trip){route="group"}
                else EmptyState("Group unavailable","Return to your groups to choose a trip.","Back"){route="main"}
            }
            else->{
                val group=b.groups.find{it.id==groupId && !it.deleted};val friend=b.people.find{it.id==personId};val main=route=="main"
                fun leaveDetail() {
                    route = when (route) { "group" -> groupBack; "trash" -> returnRoute; else -> "main" }
                    groupBack = "main"
                }
                BackHandler(!main){leaveDetail();query="";filter=ExpenseFilter()}
                BackHandler(main&&search){search=false;query="";keyboard?.hide()}
                val title=when(route){"group"->"";"friend"->friend?.name?:"Friend";"nonGroup"->"Non-group expenses";"reports"->"Spending insights";"trash"->"Recently deleted";else->if(search)"Search" else tab}
                val balances=Accounting.friendBalances(b)
                Scaffold(containerColor=MaterialTheme.colorScheme.background,snackbarHost={SnackbarHost(snackbar)},topBar={Column{
                    TopAppBar(colors=TopAppBarDefaults.topAppBarColors(containerColor=if(route=="group"&&group!=null)groupColor(group.color) else MaterialTheme.colorScheme.background,navigationIconContentColor=if(route=="group"&&group!=null)groupInk(groupColor(group.color)) else MaterialTheme.colorScheme.onSurface,actionIconContentColor=if(route=="group"&&group!=null)groupInk(groupColor(group.color)) else MaterialTheme.colorScheme.onSurface),title={Text(title,fontWeight=FontWeight.Medium,fontSize=23.sp)},navigationIcon={if(!main)ActionIcon("back","Back"){leaveDetail();query="";filter=ExpenseFilter()}else if(search)ActionIcon("back","Close search"){search=false;query="";keyboard?.hide()}},actions={
                        if(route in listOf("group","friend")||(main&&tab!="Account"))ActionIcon("search","Search"){search=!search;if(!search)query=""}
                        if(route=="group")ActionIcon("settings","Group settings"){groupSettingsReturn="group";edit("groupSettings")}
                        else if(route=="friend")ActionIcon("settings","Friend settings"){route="friendSettings"}
                        else if(main&&tab in listOf("Friends","Groups"))ActionIcon("add",if(tab=="Friends")"Add friend" else "Create group"){if(tab=="Friends"){personId=null;edit("addFriends")}else{groupId=null;edit("groupEdit")}}
                    })
                    if(search&&route!="reports")OutlinedTextField(query,{query=it},Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp).focusRequester(searchFocus),label={Text(if(main)"Search all records" else "Search expenses")},placeholder={Text("Expense, category, person or amount")},singleLine=true,leadingIcon={Glyph("search")},trailingIcon={if(query.isNotEmpty())ActionIcon("close","Clear search"){query=""}},keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),keyboardActions=KeyboardActions(onSearch={keyboard?.hide()}))
                }},bottomBar={if(main||route in listOf("group","friend"))NavigationBar(containerColor=MaterialTheme.colorScheme.surface,tonalElevation=0.dp){listOf("Groups","Friends","Activity","Account").forEach{name->NavigationBarItem(selected=tab==name,onClick={tab=name;groupBack="main";route="main";query="";search=false;filter=ExpenseFilter()},icon={Glyph(name.lowercase(),color=if(tab==name)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)},label={Text(name)},colors=NavigationBarItemDefaults.colors(indicatorColor=androidx.compose.ui.graphics.Color.Transparent,selectedIconColor=MaterialTheme.colorScheme.primary,selectedTextColor=MaterialTheme.colorScheme.primary))}}},floatingActionButton={
                    if((main&&tab in listOf("Friends","Groups"))||route in listOf("friend","nonGroup")||(route=="group"&&group?.archived==false))ExtendedFloatingActionButton(onClick={scope.launch{
                        if(route=="friend"&&personId!=null){groupId=b.groups.firstOrNull{it.kind=="Direct"&&personId in it.members}?.id?:"friend:$personId";expenseId=null;edit("expenseEdit")}
                        else{if(main||route=="nonGroup")groupId=null;expenseId=null;edit("expenseEdit")}
                    }},containerColor=MaterialTheme.colorScheme.primary,contentColor=MaterialTheme.colorScheme.onPrimary,icon={Glyph("add",color=MaterialTheme.colorScheme.onPrimary)},text={Text("Add expense")})
                }){padding->
                    val filtered=b.activeExpenses().filter{e->(route!="group"||e.groupId==groupId)&&(route!="friend"||personId in (e.payers.keys+e.shares.keys))&&filter.matches(b,e,query)}.sortedByDescending{it.date}
                    listStateHolder.SaveableStateProvider(if(main)"tab:$tab" else "$route:${groupId.orEmpty()}:${personId.orEmpty()}") {
                    val listState = rememberLazyListState()
                    GroupsRefreshBox(main && tab == "Groups" && !search, Modifier.padding(padding), vm,
                        onError = { reportFailure(it, "Could not refresh groups") }) {
                    LazyColumn(Modifier.fillMaxSize(),state=listState,contentPadding=PaddingValues(bottom=100.dp)){
                        when{
                            main&&search&&query.isNotBlank()->searchContent(b,query,onExpense=::detail,onGroup={groupId=it;route="group";query="";filter=ExpenseFilter()},onPerson={personId=it;groupId=null;route="friend";query="";filter=ExpenseFilter()},onPayment=::paymentDetail)
                            route=="reports"->reportsContent(b,filtered,filter,groupId,onGroup={groupId=it},onFilters={filters=true})
                            route=="trash"->{
                                item{Text("Restore deleted groups, expenses and repayments here. Restoring a group brings back all of its history and balances.",Modifier.padding(20.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)}
                                if(b.groups.none{it.deleted}&&b.expenses.none{it.deleted}&&b.settlements.none{it.deleted})item{EmptyState("Nothing in the bin","Your deleted records will appear here.")}
                                if(b.groups.any{it.deleted})item{SectionLabel("Deleted groups")}
                                items(b.groups.filter{it.deleted},key={"deleted-group:${it.id}"}){g->
                                    val link=b.sharedGroups.find{it.groupId==g.id}
                                    val canRestore=link==null||(!link.revoked&&cloud.session!=null&&link.accountId==cloud.session?.id&&link.snapshot?.group?.ownerId==cloud.session?.id)
                                    ListItem(leadingContent={GroupAvatar(g)},headlineContent={Text(g.name)},supportingContent={Text(if(canRestore)"Expenses, repayments and members kept" else "Only the group owner can restore this group")},trailingContent={TextButton({scope.launch{notify(vm.restoreGroup(g.id),"Group restored")}},enabled=canRestore&&!saving&&!cloud.busy){Text("Restore group")}})
                                }
                                items(b.expenses.filter{it.deleted&&b.groups.none{g->g.id==it.groupId&&g.deleted}},key={"expense:${it.id}"}){e->ListItem(headlineContent={Text(e.description)},supportingContent={Text("${b.groupName(e.groupId)} · ${money(e.amount)}")},trailingContent={TextButton({scope.launch{notify(vm.restoreExpense(e.id),"Expense restored")}}){Text("Restore")}})}
                                items(b.settlements.filter{it.deleted&&b.groups.none{g->g.id==it.groupId&&g.deleted}},key={"settlement:${it.id}"}){s->ListItem(headlineContent={Text("${b.personName(s.from)} paid ${b.personName(s.to)}")},supportingContent={Text(money(s.amount))},trailingContent={TextButton({scope.launch{notify(vm.saveSettlement(s.copy(deleted=false)),"Repayment restored")}}){Text("Restore")}})}
                            }
                            route=="nonGroup"->{
                                item{Text("Bills with friends and personal expenses",Modifier.padding(20.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)}
                                val ledgers=b.activeGroups().filter{it.isNonGroup&&b.expenses.any{e->e.groupId==it.id&&!e.deleted}}
                                if(ledgers.isEmpty())item{EmptyState("Split a bill with friends","Choose friends when adding an expense. A group is optional.")}
                                ledgers.forEach{ledger->
                                    item(key="ledger:${ledger.id}"){ListItem(headlineContent={Text(if(ledger.members.size==1)"Personal expenses" else ledger.members.filter{it!="self"}.joinToString{b.personName(it)})},supportingContent={Text("No group")},trailingContent={if(ledger.members.size>1)ActionIcon("share","Share expenses"){groupId=ledger.id;edit("shared","nonGroup")}})}
                                    expenseRows(b,filtered.filter{it.groupId==ledger.id},::detail,keyPrefix="ledger:${ledger.id}:",cloudState=cloud,onRetry={vm.cloud.requestSync()},onReview={groupId=it.groupId;edit("shared")})
                                }
                            }
                            route=="group"||route=="friend"->{
                                val payments = b.activeSettlements().filter {
                                    if (route == "group") it.groupId == groupId else it.from == personId || it.to == personId
                                }.sortedByDescending { it.date }
                                val isSettled = if (route == "group") group != null && Accounting.transfers(b, group.id).isEmpty()
                                    else personId?.let { id -> FriendSettlements.basis(b, id).none { it.owedToSelf != 0L } } == true
                                val historyKey = if (route == "group") "group:$groupId" else "friend:$personId"
                                val expandedHistory = expandedHistoryKey == historyKey
                                val collapsible = isSettled && !search && !filter.active && (filtered.isNotEmpty() || payments.isNotEmpty())
                                item{
                                    val relevant=if(route=="group")listOfNotNull(group)else b.activeGroups().filter{personId in it.members}
                                    val hasDebts=relevant.any{g->Accounting.transfers(b,g.id).any{t->(t.from=="self"||t.to=="self")&&(route=="group"||t.from==personId||t.to==personId)}}
                                    DetailSummary(
                                        if(route=="group")group?.let(b::activeMemberIds)?.joinToString{b.personName(it)}.orEmpty()else "Across groups and direct expenses",
                                        if(route=="group"&&group!=null)Accounting.balances(b,group.id)["self"]?:0 else balances[personId]?:0,
                                        onSettle={
                                            settlementId=null
                                            if(route=="friend") { groupId="friend:$personId"; edit("settlementEdit") }
                                            else route="selectBalance"
                                        },onBalances={balanceSheet=true},archived=route=="group"&&group?.archived==true,hasDebts=hasDebts,appearance=if(route=="group")group else null,onRemind = if (route == "friend" && personId?.let { friendReminderDraft(b, it) } != null)
                                            ({ reminderPersonId = personId }) else null,
                                        onTotals=if(route=="group")({route="groupTotals"})else null,onSummary=if(route=="group" && (group?.kind=="Trip" || group?.budget!=null))({route="tripSummary"})else null,onBudget=if(route=="group" && group?.budget!=null)({edit("groupEdit")})else null,onMembers=if(route=="group")({route="groupPeople"})else null
                                    )
                                    if(route=="group"&&group!=null){
                                        if(group.budget!=null)TripBudgetCard(b,group){edit("groupEdit")}
                                        if(b.expenses.none{it.groupId==group.id&&!it.deleted})GroupInviteCard(b,group,vm,onManage={edit("shared")})
                                    }
                                    if(route=="friend")TextButton({scope.launch{vm.ensureDirectGroup(personId.orEmpty()).onSuccess{groupId=it;edit("shared","friend")}.onFailure{snackbar.showSnackbar(it.message?:"Could not open expenses")}}},Modifier.padding(horizontal=16.dp).heightIn(min=48.dp)){Text("Share expenses with ${friend?.name?:"friend"}")}
                                    FilterBar(filtered.size,filter.active){filters=true}
                                }
                                if (collapsible) item {
                                    TextButton({ expandedHistoryKey = if (expandedHistory) null else historyKey }, Modifier.fillMaxWidth()) {
                                        Text(if (expandedHistory) "Hide settled history" else "Show settled history")
                                    }
                                }
                                if (!collapsible || expandedHistory) {
                                expenseRows(b,filtered,::detail,cloudState=cloud,onRetry={vm.cloud.requestSync()},onReview={groupId=it.groupId;edit("shared")})

                                if(payments.isNotEmpty())item{SectionLabel("Repayments")}
                                items(payments,key={"payment:${it.id}"}){s->ListItem(modifier=Modifier.clickable{paymentDetail(s)},headlineContent={Text("${b.personName(s.from)} paid ${b.personName(s.to)}")},supportingContent={Text((if(route=="friend")b.groups.find{it.id==s.groupId}?.let{if(it.isNonGroup)"No group · " else "${it.name} · "}.orEmpty()else "")+"${s.date} · ${s.method}"+if(s.reference.startsWith("Allocated portion of one payment."))" · Payment portion" else "")},trailingContent={Text(money(s.amount),color=Owed)},leadingContent={Glyph("check",color=Owed)})}
                                }
                            }
                            tab=="Friends"->{
                                item(key="friend-invitations"){InvitationsBanner(cloud){edit("invitations")}}
                                item(key="friend-connection-review"){FriendConnectionBanner(cloud){personId=null;edit("addFriends")}}
                                item{OverallSummary(balances);Row{TextButton({personId=null;edit("addFriends")},Modifier.padding(horizontal=16.dp).heightIn(min=48.dp)){Glyph("add",color=MaterialTheme.colorScheme.primary);Spacer(Modifier.width(8.dp));Text("Add friends")};TextButton({groupId=null;route="nonGroup"},Modifier.heightIn(min=48.dp)){Text("Non-group expenses")}}}
                                val people=b.visibleFriends().filter{it.name.contains(query,true)}.sortedBy{it.name.lowercase()}
                                if(people.isEmpty())item{EmptyState("Keep money simple","Add a friend to track what you owe each other.","Add friends"){personId=null;edit("addFriends")}}
                                items(people,key={it.id}){p->val net=balances[p.id]?:0;val pending=cloud.friendInvitations.any{!it.incoming&&it.status=="pending"&&it.email.isNotEmpty()&&it.email.equals(p.email,true)};ListItem(modifier=Modifier.clickable{personId=p.id;groupId=null;route="friend";query="";filter=ExpenseFilter()},leadingContent={Avatar(p.name)},headlineContent={Text(p.name,fontWeight=FontWeight.Medium)},supportingContent={Text((if(net<0)"You owe ${p.name} ${money(-net)}" else if(net>0)"${p.name} owes you ${money(net)}" else if(FriendSettlements.basis(b,p.id).any{it.owedToSelf!=0L})"Net zero · group balances remain" else "Settled up")+if(pending)" · Invited" else "",style=MaterialTheme.typography.bodyMedium)},trailingContent={Glyph("chevron")});HorizontalDivider(Modifier.padding(start=80.dp),thickness=0.5.dp)}
                            }
                            tab=="Groups"->{
                                item(key="group-invitations"){InvitationsBanner(cloud){edit("invitations")}}
                                item{OverallSummary(balances);Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Text("Your groups",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant);TextButton({groupId=null;edit("joinGroup")}){Text("Join group")};FilterChip(archived,{archived=!archived},label={Text("Show archived")})}}
                                item {
                                    Box(Modifier.padding(horizontal = 16.dp)) {
                                        TextButton({ filterMenu = true }) { Text(groupsFilter.label); Glyph("expand") }
                                        DropdownMenu(filterMenu, { filterMenu = false }) {
                                            BalanceFilter.entries.forEach { option ->
                                                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                                    groupsFilter = option
                                                    filterMenu = false
                                                })
                                            }
                                        }
                                    }
                                }
                                val selection=groupListSelection(b,archived,showSettled,query,groupsFilter)
                                val groups=selection.groups
                                if(groups.isEmpty())item{
                                    if(groupsFilter != BalanceFilter.All) EmptyState("No matching groups", "Try a different balance filter.", "Show all groups") { groupsFilter = BalanceFilter.All }
                                    else if(selection.settledCount>0&&!showSettled)EmptyState("You're all settled up","Your settled groups and their history are still here.","Show settled groups (${selection.settledCount})"){showSettled=true}
                                    else EmptyState("Life's better together","Trips, home, dinner plans — keep every shared expense in a group.","Start a group"){groupId=null;edit("groupEdit")}
                                }
                                items(groups,key={it.id}){g->GroupListRow(b,g,onLongClick={groupActionsId=g.id}){groupBack="main";groupId=g.id;route="group";query="";filter=ExpenseFilter()}}
                                if(groups.isNotEmpty()&&selection.settledCount>0)item(key="settled-groups-disclosure"){TextButton({showSettled=!showSettled},Modifier.fillMaxWidth().padding(horizontal=16.dp).heightIn(min=48.dp)){Text(if(showSettled)"Hide settled groups" else "Show settled groups (${selection.settledCount})")}}
                                item{TextButton({groupId=null;query="";filter=ExpenseFilter();route="nonGroup"},Modifier.padding(horizontal=12.dp)){Text("Non-group expenses")};TextButton({groupId=null;query="";filter=ExpenseFilter();route="reports"},Modifier.padding(12.dp)){Glyph("report",color=MaterialTheme.colorScheme.primary);Spacer(Modifier.width(8.dp));Text("View spending insights")}}
                            }
                            tab=="Activity"->{
                                val activity=b.activity.filter{it.message.contains(query,true)||b.groupName(it.groupId).contains(query,true)}.sortedWith(newestActivityFirst)
                                if(activity.isEmpty())item{EmptyState("All caught up","Expenses, payments and changes will appear here.")}
                                items(activity,key={it.id}){a->
                                    val parent = b.groups.find { it.id == a.groupId }
                                    val expense = b.expenses.find { it.id == a.expenseId && it.groupId == a.groupId }
                                    val payment = b.settlements.find { it.id == a.settlementId && it.groupId == a.groupId }
                                    val open = Modifier.clickable {
                                        when {
                                            parent?.deleted == true -> edit("trash")
                                            expense != null -> detail(expense)
                                            payment != null -> paymentDetail(payment)
                                            parent != null -> {
                                                groupId = parent.id
                                                if (parent.isNonGroup) route = "nonGroup"
                                                else { groupBack = "main"; route = "group" }
                                            }
                                            else -> scope.launch { snackbar.showSnackbar("This activity has no linked record.") }
                                        }
                                    }
                                    ListItem(modifier = open, leadingContent={val g=b.groups.find{it.id==a.groupId};if(g!=null)GroupAvatar(g,40)else Avatar(b.personName("self"),size=40)},headlineContent={Text(a.message)},supportingContent={Text("${b.groupName(a.groupId)} · ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT).format(java.util.Date(a.time))}",fontSize=12.sp)})}
                            }
                            else->{
                                accountContent(b,theme,onTheme,onProfile={personId="self";edit("friendEdit")},onReports={groupId=null;query="";filter=ExpenseFilter();route="reports"},onCsv={exportCsv.launch("kitna-expenses-${LocalDate.now()}.csv")},onBackup={exportBackup.launch("kitna-backup-${LocalDate.now()}.zip")},onRestore={restore()},onTrash={edit("trash")},onErase={erase=true},onHelp={edit("help")},onAbout={edit("about")},sessionEmail=cloud.session?.email,onSettings={edit("settings")},onLogout=if(cloud.session==null)null else ({logout=true}),onSignIn={groupId=null;edit("shared")})
                            }
                        }
                    }
                    }
                    }
                }
            }
        }
    }
    if (route !in setOf("main", "group", "friend", "nonGroup", "reports", "trash")) {
        val footerHeight = if (route in setOf("settlementEdit", "expenseDetail", "expenseEdit")) 72.dp else 0.dp
        SnackbarHost(snackbar, Modifier.align(androidx.compose.ui.Alignment.BottomCenter)
            .navigationBarsPadding().imePadding().padding(bottom = footerHeight)
            .padding(horizontal = 12.dp, vertical = 8.dp))
    }
    }
    if(b!=null) reminderPersonId?.let { id -> FriendReminderPreview(b, id) { reminderPersonId = null } }
    if(filters&&b!=null)FiltersDialog(b,filter,{filter=it}){filters=false}
    b?.groups?.find{it.id==groupActionsId}?.let{selected->
        GroupActionsSheet(selected,groupActionAvailability(b,selected,cloud.session?.id),saving||cloud.busy,onDismiss={groupActionsId=null},
            onAddExpense={groupActionsId=null;groupId=selected.id;expenseId=null;edit("expenseEdit","main")},
            onAddMembers={groupActionsId=null;groupId=selected.id;edit("addMembers","main")},
            onSettings={groupActionsId=null;groupId=selected.id;groupSettingsReturn="main";edit("groupSettings","main")},
            onArchive={if(groupActionsId==selected.id){groupActionsId=null;scope.launch{notify(vm.archive(selected),if(selected.archived)"Group restored" else "Group archived")}}},
            onLeave={groupActionsId=null;leavingGroupId=selected.id})
    }
    b?.groups?.find{it.id==leavingGroupId}?.let{selected->
        val availability=groupActionAvailability(b,selected,cloud.session?.id)
        LeaveGroupConfirmation(selected,b.sharedGroups.find{it.groupId==selected.id}?.snapshot?.group?.ownerId==cloud.session?.id,busy=cloud.busy||!availability.showLeave||availability.leaveUnavailableReason!=null,onDismiss={leavingGroupId=null},onConfirm={
            if(leavingGroupId==selected.id){leavingGroupId=null;scope.launch{vm.cloud.leaveGroup(selected.id).onSuccess{if(groupId==selected.id)groupId=null;snackbar.showSnackbar("You left the group")}.onFailure{snackbar.showSnackbar(it.message?:"Could not leave this group")}}}
        })
    }
    if(createdGroupOptions&&b!=null)ModalBottomSheet(onDismissRequest={createdGroupOptions=false}){Column(Modifier.fillMaxWidth().padding(24.dp).navigationBarsPadding(),verticalArrangement=Arrangement.spacedBy(12.dp)){Text("${b.groupName(groupId.orEmpty())} is ready",style=MaterialTheme.typography.titleLarge);Button({createdGroupOptions=false;edit("addMembers","group")},Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Add friends")};OutlinedButton({createdGroupOptions=false;edit("shared","group")},Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Share invite link")};TextButton({createdGroupOptions=false},Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Skip for now")}}}
    if(balanceSheet&&b!=null)BalancesSheet(b,if(route=="group")b.activeGroups().filter{it.id==groupId}else b.activeGroups().filter{personId in it.members},onDismiss={balanceSheet=false},onTransfer={group, debt ->
        balanceSheet = false
        groupId = group.id
        settlementId = null
        chosenPayer = debt.from
        chosenRecipient = debt.to
        edit("settlementEdit", if(route=="friend") "friendTransfer" else "groupTransfer")
    })
    if (logout && b != null && b.pendingChanges.isNotEmpty()) {
        AlertDialog(onDismissRequest = { logout = false }, title = { Text("Review unsent changes") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Open a group to review its drafts before signing out.")
                b.pendingChanges.map { it.groupId }.distinct().forEach { id ->
                    TextButton(onClick = { logout = false; groupId = id; edit("shared", "main") }) { Text(b.groupName(id)) }
                }
            } },
            confirmButton = { TextButton(onClick = { logout = false }) { Text("Stay signed in") } })
    } else if(logout)AlertDialog(onDismissRequest={logout=false},title={Text("Log out of Kitna?")},text={Text("Sync or discard pending changes first. Shared groups will be available when you sign in again; your local groups remain on this phone.")},confirmButton={TextButton({logout=false;scope.launch{vm.cloud.signOut().onSuccess{clearNavigation();snackbar.showSnackbar("Logged out")}.onFailure{snackbar.showSnackbar(it.message?:"Could not log out")}}}){Text("Log out")}},dismissButton={TextButton({logout=false}){Text("Cancel")}})
    if(restoreUri!=null)AlertDialog(onDismissRequest={restoreUri=null},title={Text("Replace your local records?")},text={Text("This replaces your local book with the selected ZIP or JSON backup. Shared groups on the server stay unchanged. Sign out before restoring, and save a complete backup first if you need to keep current records and photos.")},confirmButton={TextButton({val selected=Uri.parse(restoreUri!!);restoreUri=null;scope.launch{vm.fileTransfer{require(cloud.session==null){"Log out from Account before restoring. Backups restore local records; they do not replace live server groups."};restoreSelectedBackup(context,vm.store,selected)}.onSuccess{clearNavigation();snackbar.showSnackbar("Backup restored")}.onFailure{reportFailure(it,"Restore failed")}}}){Text("Restore backup")}},dismissButton={TextButton({restoreUri=null}){Text("Cancel")}})
    if(erase)AlertDialog(onDismissRequest={erase=false},title={Text("Erase all local data?")},text={Text("All people, groups, expenses, repayments, comments, history and receipt photos will be removed. This cannot be undone without a backup.")},confirmButton={TextButton({erase=false;scope.launch{vm.resetBook().onSuccess{clearNavigation();snackbar.showSnackbar("Local records erased")}.onFailure{snackbar.showSnackbar(it.message?:"Could not erase records")}}}){Text("Erase everything",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton({erase=false}){Text("Cancel")}})
    if(fileTransferBusy)AlertDialog(onDismissRequest={},properties=DialogProperties(dismissOnBackPress=false,dismissOnClickOutside=false),title={Text("Working on your backup")},text={Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){CircularProgressIndicator(Modifier.size(28.dp));Text("Please wait while your records and files are copied.")}},confirmButton={})
    val permissionPrompt=AppPermissionsHost(ready=b!=null&&!onboarding&&!fileTransferBusy&&route=="main",sharedActivityNeeded=cloud.session!=null&&b?.sharedGroups?.isNotEmpty()==true)
    if (b != null && route == "main" && !onboarding && !permissionPrompt && !fileTransferBusy &&
        !erase && !logout && restoreUri == null && groupActionsId == null && !createdGroupOptions && !balanceSheet && !filters && !search) {
        AppLaunchPrompts(appUpdates, vm.announcements) { route = "updates" }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun GroupsRefreshBox(enabled: Boolean, modifier: Modifier, vm: KitnaViewModel,
    onError: (Exception) -> Unit, content: @Composable () -> Unit) {
    if (!enabled) {
        Box(modifier) { content() }
        return
    }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    PullToRefreshBox(isRefreshing = refreshing, modifier = modifier, onRefresh = {
        if (!refreshing) {
            refreshing = true
            scope.launch {
                try {
                    vm.store.load()
                    if (vm.cloud.state.value.session != null) vm.cloud.sync().getOrThrow()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    onError(failure)
                } finally {
                    refreshing = false
                }
            }
        }
    }) { content() }
}
