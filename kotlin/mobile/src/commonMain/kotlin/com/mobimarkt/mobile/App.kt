package com.mobimarkt.mobile

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobimarkt.contracts.*
import com.mobimarkt.mobile.assets.Res
import com.mobimarkt.mobile.assets.bricolage_grotesque
import com.mobimarkt.mobile.assets.mobimarkt_mark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.painterResource

private val purple = Color(0xFF593DE8)
private val ink = Color(0xFF191826)
private val muted = Color(0xFF58576B)
private val canvas = Color(0xFFF8F7FC)
private val border = Color(0xFFE5E0EE)
private val soft = Color(0xFFF0EBFF)

private val storeNames = mapOf("GOOGLE_PLAY" to "Google Play", "APPLE_APP_STORE" to "Apple App Store",
    "SAMSUNG_GALAXY" to "Samsung Galaxy Store", "HUAWEI_APPGALLERY" to "Huawei AppGallery", "XIAOMI_GETAPPS" to "Xiaomi GetApps",
    "OPPO_APP_MARKET" to "OPPO App Market", "VIVO_APP_STORE" to "Vivo App Store", "HONOR_APP_MARKET" to "HONOR App Market")

@Composable
fun MobimarktApp(origin: String, platform: String, openExternal: (String) -> Unit) {
    var server by remember(origin) { mutableStateOf(origin.trimEnd('/')) }
    if (server.isBlank() || isPagesOrigin(server)) {
        var address by remember { mutableStateOf("") }
        val value = address.trim().trimEnd('/')
        val valid = value.matches(Regex("https://[A-Za-z0-9.-]+(:[0-9]{1,5})?")) &&
            !isPagesOrigin(value) && value.substringAfter("://").substringAfter(':', "443").toInt() in 1..65535
        MaterialTheme(colors = lightColors(primary = purple)) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())) {
                TopBar(null, false, {}, {})
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Connect a workspace", fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Text("Enter the HTTPS address of your team's Mobimarkt server to pair this device.", color = muted)
                    OutlinedTextField(address, { address = it }, label = { Text("Workspace server") },
                        placeholder = { Text("https://workspace.example.org") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(enabled = valid, onClick = { server = value }) { Text("Continue") }
                    TextButton(onClick = { openExternal("https://mobimarkt.github.io/") }) { Text("Open the public planner") }
                }
            }
        }
        return
    }
    val api = remember(server) { MobimarktApi(server) }
    DisposableEffect(api) { onDispose { api.close() } }
    val coroutine = rememberCoroutineScope()
    var profile by remember { mutableStateOf<MobileProfile?>(null) }
    var pairing by remember { mutableStateOf<PairDevice?>(null) }
    var projects by remember { mutableStateOf<List<MobileProject>>(emptyList()) }
    var releases by remember { mutableStateOf<List<MobileRelease>>(emptyList()) }
    var selectedProject by remember { mutableStateOf<MobileProject?>(null) }
    var selectedRelease by remember { mutableStateOf<MobileRelease?>(null) }
    var tab by remember { mutableStateOf("Releases") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var warning by remember { mutableStateOf(false) }
    var reset by remember { mutableIntStateOf(0) }

    suspend fun refresh() {
        projects = api.projects()
        releases = api.releases()
    }
    fun clear() {
        api.clear()
        pairing = null
        profile = null
        selectedProject = null
        selectedRelease = null
        releases = emptyList()
        projects = emptyList()
        reset++
    }
    fun work(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        coroutine.launch {
            try { task() }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (error is ApiFailure && error.status == 401) clear()
                message = error.safeMessage()
                warning = true
            } finally { busy = false }
        }
    }
    LaunchedEffect(pairing?.deviceCode, reset) {
        val request = pairing ?: return@LaunchedEffect
        val milliseconds = request.interval.coerceIn(4, 20) * 1000L
        repeat(request.expiresIn / request.interval.coerceAtLeast(4)) {
            delay(milliseconds)
            try {
                val session = api.poll(request)
                api.attach(session.accessToken)
                profile = api.profile()
                refresh()
                pairing = null
                message = "Workspace connected."
                warning = false
                return@LaunchedEffect
            } catch (error: CancellationException) { throw error }
            catch (error: ApiFailure) {
                if (error.code !in listOf("APPROVAL_PENDING", "SLOW_DOWN", "RATE_LIMITED")) {
                    clear()
                    message = error.safeMessage()
                    warning = true
                    return@LaunchedEffect
                }
            } catch (_: Exception) {
                message = "The service is temporarily unreachable. Waiting to reconnect."
                warning = true
            }
        }
        clear()
        message = "The device code expired. Start a new connection."
        warning = true
    }

    MaterialTheme(colors = lightColors(primary = purple, background = canvas, surface = Color.White, onSurface = ink)) {
        Surface(Modifier.fillMaxSize(), color = canvas) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                TopBar(
                    workspace = profile?.workspaceName,
                    hasDetail = selectedProject != null || selectedRelease != null,
                    onBack = { selectedProject = null; selectedRelease = null; message = "" },
                    onSignOut = { work { try { api.revoke() } finally { clear() } } }
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = purple)
                val account = profile
                if (account == null) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Connect a workspace", fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
                        Text("Track releases and make focused text edits from your phone.", color = muted)
                        if (message.isNotEmpty()) Message(message, warning)
                        val request = pairing
                        if (request == null) {
                            Button(enabled = !busy, onClick = { work { pairing = api.start(platform) } }) { Text("Get device code") }
                        } else {
                            Panel {
                                Text("Device code", color = muted, fontWeight = FontWeight.Medium)
                                Text(request.userCode, fontFamily = FontFamily.Monospace, fontSize = 30.sp, color = purple, fontWeight = FontWeight.Bold)
                                Text("Open the browser, sign in, and enter this code under the right workspace.", color = muted)
                                Button(onClick = { openExternal(request.verificationUri) }) { Text("Open browser to approve") }
                                TextButton(onClick = { pairing = null }) { Text("Cancel connection") }
                            }
                        }
                    }
                } else {
                    if (selectedRelease == null && selectedProject == null) {
                        TabRow(if (tab == "Releases") 0 else 1, backgroundColor = Color.White, contentColor = purple) {
                            listOf("Releases", "Projects").forEach { item ->
                                Tab(selected = tab == item, onClick = { tab = item }, text = { Text(item, fontWeight = FontWeight.SemiBold) })
                            }
                        }
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                        if (account.demo) Message("Demo workspace · Store outcomes are simulated", false)
                        if (message.isNotEmpty()) Message(message, warning)
                        val current = selectedRelease
                        val project = selectedProject
                        when {
                            current != null -> key(current.id) {
                                ReleaseScreen(api, account, current, busy, onWork = ::work, onUpdated = { updated ->
                                    selectedRelease = updated
                                    releases = releases.map { if (it.id == updated.id) updated else it }
                                }, onMessage = { message = it; warning = false })
                            }
                            project != null -> key(project.id) {
                                ProjectScreen(api, account, project, busy, ::work) { message = it; warning = false }
                            }
                            else -> {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(tab, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                                    OutlinedButton(onClick = { work { refresh() } }, enabled = !busy) { Text("Refresh") }
                                }
                                if (tab == "Releases") {
                                    if (releases.isEmpty()) Panel { Text("No releases in this workspace.") }
                                    releases.forEach { release ->
                                        Panel {
                                            Text(release.projectName + " " + release.version, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                            Text(release.targets.size.toString() + " store targets", color = muted)
                                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                                val submitted = release.targets.count { it.state in listOf("SUBMITTED", "IN_REVIEW", "APPROVED_BY_STORE", "LIVE") }
                                                if (submitted > 0) Chip("$submitted submitted")
                                                if (release.approvedPlan != null) Chip("Approved plan")
                                            }
                                            TextButton(onClick = { work { selectedRelease = api.release(release.id) } }) { Text("View release") }
                                        }
                                    }
                                } else {
                                    if (projects.isEmpty()) Panel { Text("No projects in this workspace.") }
                                    projects.forEach { item ->
                                        Panel {
                                            Text(item.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                            Text(item.storeCount.toString() + " mapped stores · " + item.locale, color = muted)
                                            TextButton(onClick = { selectedProject = item }) { Text("View listing") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBar(workspace: String?, hasDetail: Boolean, onBack: () -> Unit, onSignOut: () -> Unit) {
    val brandFont = FontFamily(Font(Res.font.bricolage_grotesque, FontWeight.Bold))
    Surface(elevation = 1.dp, color = Color.White) {
        Row(Modifier.fillMaxWidth().heightIn(min = 59.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (hasDetail) TextButton(onClick = onBack) { Text("Back") }
            else Image(painterResource(Res.drawable.mobimarkt_mark), contentDescription = null, modifier = Modifier.size(35.dp))
            Spacer(Modifier.width(7.dp))
            Column(Modifier.weight(1f)) {
                Text("Mobimarkt", fontFamily = brandFont, fontWeight = FontWeight.Bold, fontSize = 21.sp, letterSpacing = (-0.45).sp)
                if (workspace != null) Text(workspace, maxLines = 1, overflow = TextOverflow.Ellipsis, color = muted, fontSize = 11.sp)
            }
            if (workspace != null && !hasDetail) TextButton(onClick = onSignOut) { Text("Sign out") }
        }
    }
}

@Composable private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    Column(Modifier.fillMaxWidth().background(Color.White, shape).border(1.dp, border, shape).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}
@Composable private fun Message(text: String, problem: Boolean) {
    Text(text, modifier = Modifier.fillMaxWidth().background(if (problem) Color(0xFFFDECF2) else soft, RoundedCornerShape(8.dp)).padding(9.dp),
        fontSize = 13.sp, color = if (problem) Color(0xFF8F2148) else Color(0xFF4E379D))
}
@Composable private fun Chip(label: String) {
    Text(label, Modifier.background(soft, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
        color = Color(0xFF5035B2), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
}

@Composable private fun ReleaseScreen(api: MobimarktApi, account: MobileProfile, release: MobileRelease, busy: Boolean,
    onWork: (suspend () -> Unit) -> Unit, onUpdated: (MobileRelease) -> Unit, onMessage: (String) -> Unit) {
    var notes by remember(release.revision) { mutableStateOf(release.notes) }
    var confirm by remember(release.approvedPlan?.hash) { mutableStateOf(false) }
    var selected by remember(release.approvedPlan?.hash) { mutableStateOf(release.approvedPlan?.targets?.map { it.id }?.toSet().orEmpty()) }
    var excluded by remember { mutableStateOf(false) }
    var requestKey by remember { mutableStateOf("") }
    val plan = release.approvedPlan
    Text(release.projectName + " " + release.version, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    OutlinedButton(enabled = !busy, onClick = { onWork { onUpdated(api.release(release.id)) } }) { Text("Refresh status") }
    Panel {
        Text("Release notes", fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if ("metadata" in account.scopes && release.operationId == null) {
            OutlinedTextField(value = notes, onValueChange = { notes = it.take(8000) }, label = { Text("What's new") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            if (notes != release.notes) {
                Text("Saving requires a new preflight and approval in the web workspace.", color = muted, fontSize = 12.sp)
                Button(enabled = !busy, onClick = {
                    onWork { onUpdated(api.editNotes(release, notes)); onMessage("Release notes saved.") }
                }) { Text("Save notes") }
            }
        } else Text(release.notes.ifBlank { "No release notes." }, color = muted)
    }
    release.targets.forEach { target ->
        Panel {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(storeNames[target.store] ?: target.store, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Chip(target.state.words())
            }
            if (target.note.isNotBlank()) Text(target.note, fontSize = 13.sp, color = muted)
        }
    }
    if (plan != null && "submit" in account.scopes) {
        Panel {
            Text("Approved in the workspace", fontWeight = FontWeight.Bold)
            Text("Approver · " + plan.approvingName, color = muted)
            Text(plan.hash, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = muted)
            Button(enabled = !busy && plan.targets.isNotEmpty(), onClick = { confirm = true; requestKey = api.requestId() }) { Text("Review submission") }
        }
    }
    if (confirm && plan != null) {
        val needsAck = selected.size != release.targets.size
        AlertDialog(onDismissRequest = { if (!busy) confirm = false },
            title = { Text("Submit the approved plan?") },
            text = {
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    plan.targets.forEach { target ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = target.id in selected, onCheckedChange = {
                                selected = if (it) selected + target.id else selected - target.id
                                excluded = false
                                requestKey = api.requestId()
                            })
                            Text(storeNames[target.store] ?: target.store)
                        }
                    }
                    if (needsAck) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = excluded, onCheckedChange = { excluded = it; requestKey = api.requestId() })
                        Text("I acknowledge the excluded targets.")
                    }
                    if (account.demo) Text("This submission is simulated.", color = muted)
                }
            },
            confirmButton = { Button(enabled = !busy && selected.isNotEmpty() && (!needsAck || excluded), onClick = {
                onWork {
                    api.submit(release, MobileSubmit(plan.id, plan.hash, selected.toList(), excluded), requestKey)
                    confirm = false
                    onUpdated(api.release(release.id))
                    onMessage("Approved targets queued.")
                }
            }) { Text("Confirm submission") } },
            dismissButton = { TextButton(onClick = { confirm = false }, enabled = !busy) { Text("Cancel") } })
    }
}

@Composable private fun ProjectScreen(api: MobimarktApi, account: MobileProfile, project: MobileProject, busy: Boolean,
    onWork: (suspend () -> Unit) -> Unit, onMessage: (String) -> Unit) {
    var locale by remember { mutableStateOf(project.locale) }
    var menu by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf<MobileListing?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(project.id, locale) {
        error = ""
        listing = null
        try { listing = api.listing(project.id, locale) }
        catch (cancel: CancellationException) { throw cancel }
        catch (failure: Exception) { error = failure.safeMessage() }
    }
    Text(project.name, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Listing", fontWeight = FontWeight.Bold)
        Box {
            OutlinedButton(onClick = { menu = true }) { Text(locale) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                project.locales.forEach { code -> DropdownMenuItem(onClick = { locale = code; menu = false }) { Text(code) } }
            }
        }
    }
    if (error.isNotEmpty()) Message(error, true)
    val data = listing
    if (data != null) key(data.locale, data.revision) {
        var summary by remember { mutableStateOf(data.summary) }
        var description by remember { mutableStateOf(data.description) }
        var notes by remember { mutableStateOf(data.notes) }
        val mayEdit = "metadata" in account.scopes
        Panel {
            Text(data.title.ifBlank { "Untitled listing" }, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(summary, { summary = it.take(2000) }, label = { Text("Short description") }, readOnly = !mayEdit, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(description, { description = it.take(16000) }, label = { Text("Full description") }, readOnly = !mayEdit,
                modifier = Modifier.fillMaxWidth(), minLines = 3)
            OutlinedTextField(notes, { notes = it.take(8000) }, label = { Text("Listing release notes") }, readOnly = !mayEdit,
                modifier = Modifier.fillMaxWidth(), minLines = 2)
            val changed = summary != data.summary || description != data.description || notes != data.notes
            if (mayEdit && changed) Button(enabled = !busy, onClick = {
                onWork {
                    listing = api.editListing(project.id, data, ListingEdit(description, summary, notes)); onMessage("Listing text saved.")
                }
            }) { Text("Save listing text") }
        }
    }
}
private fun String.words() = lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
private fun Exception.safeMessage() = if (this is ApiFailure) message else "The workspace could not be reached. Check your connection and try again."
