package com.mobimarkt.web

import androidx.compose.runtime.*
import com.mobimarkt.contracts.*
import org.jetbrains.compose.web.attributes.*
import org.jetbrains.compose.web.dom.*
import org.w3c.dom.HTMLElement

@Composable
internal fun External(url: String, caption: String) {
    A(href = url, attrs = { attr("target", "_blank"); attr("rel", "noopener noreferrer") }) {
        Text(caption); Icon("external")
    }
}

@Composable
internal fun Action(caption: String, icon: String = "", enabled: Boolean = true, secondary: Boolean = false, run: () -> Unit) {
    Button({
        classes("pd-action")
        if (secondary) classes("pd-outline")
        if (!enabled) disabled()
        onClick { run() }
    }) {
        if (icon.isNotEmpty()) Icon(icon)
        Text(caption)
    }
}

@Composable
internal fun PanelDialog(board: Planner, caption: String, content: @Composable () -> Unit) {
    key(board.popup) {
        TagElement<HTMLElement>("dialog", {
            classes("pd-modal", "pd")
            attr("aria-labelledby", "dialog-title")
            ref { node ->
                node.asDynamic().showModal()
                val cancel: (org.w3c.dom.events.Event) -> Unit = {
                    it.preventDefault()
                    if (!board.busy) board.popup = ""
                }
                node.addEventListener("cancel", cancel)
                onDispose {
                    node.removeEventListener("cancel", cancel)
                    node.asDynamic().close()
                }
            }
        }) {
            Div({ classes("pd-modal-head") }) {
                H2({ id("dialog-title") }) { Text(caption) }
                val close = t("Close")
                Button({ classes("pd-icon-button"); attr("aria-label", close)
                    if (board.busy) disabled()
                    onClick { board.popup = "" }
                }) { Icon("close") }
            }
            content()
            Message(board.error, true)
        }
    }
}

@Composable
internal fun AppForm(board: Planner) {
    val create = board.popup == "add"
    val initial = board.app.takeUnless { create }
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var android by remember(initial) { mutableStateOf(initial?.android.orEmpty()) }
    var ios by remember(initial) { mutableStateOf(initial?.ios.orEmpty()) }
    val identifier = Regex("[A-Za-z][A-Za-z0-9_-]*(\\.[A-Za-z0-9_-]+)+")
    val formatOk = listOf(android, ios).all { it.isBlank() || (it.length <= 255 && identifier.matches(it.trim())) }
    PanelDialog(board, t(if (create) "Add app" else "App settings")) {
        P { Text(local("Plans are saved in this browser. Enter public app information only.",
            "Planlar bu tarayıcıya kaydedilir. Yalnızca herkese açık uygulama bilgilerini girin.")) }
        Field(local("App name", "Uygulama adı"), name) { name = it.take(100) }
        Field("Android package", android) { android = it }
        Field("iOS bundle ID", ios) { ios = it }
        if (!formatOk) Message(local("Use a package identifier like com.example.app.", "com.example.app biçiminde bir kimlik kullanın."), true)
        Div({ classes("pd-buttons") }) {
            if (!create) Action(t("Add app"), "plus", secondary = true) { board.open("add") }
            Action(t(if (create) "Create" else "Save"), enabled = !board.busy && formatOk && name.isNotBlank()) {
                val next = (initial ?: PlannerApp(unique(), name)).copy(name = name.trim(), android = android.trim(), ios = ios.trim())
                board.update(next) { kotlinx.browser.window.location.hash = "planner" }
            }
        }
    }
}

@Composable
internal fun ReleaseDialog(board: Planner) {
    val current = board.release.takeIf { board.popup == "details" }
    var version by remember { mutableStateOf(current?.version.orEmpty()) }
    var notes by remember { mutableStateOf(current?.notes.orEmpty()) }
    val duplicate = board.plan.releases.any { it != current && it.version == version.trim() }
    PanelDialog(board, if (current == null) t("Create release") else local("Release details", "Sürüm ayrıntıları")) {
        if (current == null) P { Text(local("Start a new checklist across all stores for ${board.app.name}. App setup is kept. Nothing is uploaded or sent.",
            "${board.app.name} için tüm mağazalarda yeni görev listeleri açılır. Kurulum korunur. Dosya yüklenmez veya gönderim yapılmaz.")) }
        val locked = current?.answers?.isNotEmpty() == true || !board.editable
        if (locked) P { Text(t("Version") + " " + version) }
        else Field("Version", version) { version = it.take(40) }
        if (duplicate) Message(local("This version already exists.", "Bu sürüm zaten mevcut."), true)
        if (locked) P { Text(t("Release notes") + " · " + notes.ifBlank { "—" }) }
        else MultiField("Release notes", notes) { notes = it.take(3000) }
        if (locked && board.editable) P {
            Text(local("Checks have started. Create a new release to change the version or release notes.",
                "Kontroller başladı. Sürüm veya sürüm notlarını değiştirmek için yeni sürüm oluşturun."))
        }
        if (!locked) Div({ classes("pd-buttons") }) {
            Action(t("Cancel"), secondary = true) { board.popup = "" }
            Action(t(if (current == null) "Create release" else "Save"), enabled = version.isNotBlank() && !duplicate && !board.busy) {
                val draft = ReleaseDraft(version.trim(), notes.trim())
                val releases = if (current == null) listOf(draft) + board.plan.releases
                    else board.plan.releases.map { if (it == current) draft else it }
                board.update(board.app.copy(plan = board.plan.copy(releases = releases))) {
                    board.version = draft.version
                    if (current == null) board.navigate("overview")
                }
            }
        }
    }
}

@Composable
internal fun TaskDialog(board: Planner, stage: Stage?, step: Step) {
    val saved = board.answer(stage, step)
    val complete = saved?.complete == true
    val app = board.app
    var fields by remember(step) { mutableStateOf(step.fields.mapIndexed { index, _ ->
        saved?.fields?.getOrNull(index) ?: when {
            index != 0 -> ""
            step.id == "record" -> if (board.store.platform == "iOS") app.ios else app.android
            step.id == "listing" -> app.name
            else -> ""
        }
    }) }
    val invalidLink = step.id in listOf("live", "privacy") && fields.firstOrNull()?.let {
        it.isNotBlank() && !Regex("https?://[^\\s/]+\\.[^\\s]+").matches(it.trim())
    } == true
    PanelDialog(board, step.title) {
        Div({ classes("pd-context") }) {
            StoreMark(board.store)
            Text(board.store.name + if (stage != null) " · v" + board.version else "")
            if (app.demo) Small { Text("Demo") }
        }
        P { Text(step.help) }
        if (step.id == "build" && board.release.notes.isNotBlank()) {
            Span({ classes("pd-strong") }) { Text(t("Release notes")) }
            P { Text(board.release.notes) }
        }
        Div({ classes("pd-tools-row") }) {
            External(board.store.console, t("Official console"))
            if (board.projectUrl != null && step.tool.isNotBlank()) {
                val tools = mapOf("stores" to "Store mapping", "listing" to "Listing", "media" to "Builds and media", "releases" to "Releases")
                A(href = board.projectUrl + "/" + step.tool) { Text(t(tools.getValue(step.tool))); Icon("arrow") }
            }
        }
        if (stage == null && step.fields.isNotEmpty() && !complete && board.editable) {
            val sources = StoreCatalog.filter { it != board.store && app.plan.setup[it.id]?.get(step.id)?.fields?.size == fields.size }
            if (sources.isNotEmpty() && step.id in listOf("listing", "privacy", "category", "data", "audience")) {
                Choices(local("Copy fields from", "Alanları kopyala"), "", listOf("" to "—") + sources.map { it.id to it.name }) { from ->
                    app.plan.setup[from]?.get(step.id)?.let { fields = it.fields }
                }
            }
        }
        step.fields.forEachIndexed { i, caption ->
            if (board.editable) {
                val change: (String) -> Unit = { input -> fields = fields.toMutableList().also { it[i] = input.take(4000) } }
                if (step.choices.isNotEmpty()) Choices(caption, fields[i], listOf("" to "—") + step.choices, change)
                else if ((step.id == "listing" && i == 2) || step.id == "data") MultiField(caption, fields[i], change)
                else Field(caption, fields[i], change = change)
            } else P { Text(caption + " · " + (step.choices.toMap()[fields[i]] ?: fields[i])) }
        }
        if (invalidLink) Message(local("Enter a public http or https URL.", "Herkese açık bir http veya https bağlantısı girin."), true)
        Small { Text(local("Mark complete only after checking the official console. Never enter credentials here.",
            "Yalnızca resmî konsolda kontrol ettikten sonra tamamlandı olarak işaretleyin. Buraya kimlik bilgileri girmeyin.")) }
        if (board.editable) Div({ classes("pd-buttons") }) {
            Action(if (complete) local("Reopen", "Yeniden aç") else t("Save draft"), enabled = !board.busy, secondary = true) {
                board.saveTask(stage, step, TaskAnswer(fields, false))
            }
            Action(if (complete) t("Save") else t("Mark complete"), "check",
                !board.busy && !invalidLink && fields.all { it.isNotBlank() }) {
                board.saveTask(stage, step, TaskAnswer(fields.map { it.trim() }, true))
            }
        }
    }
}

@Composable
internal fun HelpDialog(board: Planner, pages: Boolean) {
    PanelDialog(board, local("Publishing guide", "Yayın rehberi")) {
        if (board.projectUrl == null) P {
            Text(local("Use the app switcher to add your own app. Local data stays in this browser and is lost if you clear site data.",
                "Kendi uygulamanızı eklemek için uygulama seçiciyi açın. Yerel veriler bu tarayıcıda kalır ve site verilerini silerseniz kaybolur."))
        }
        P { Text(local("Select a store, create its app record in the official console, then fill in the setup tasks. Choose an eligible test or production channel for each version.",
            "Bir mağaza seçin, resmî konsolda uygulama kaydını oluşturup kurulum görevlerini doldurun. Her sürüm için uygun test veya üretim kanalını seçin.")) }
        P { Text(local("Open each task for details. Progress records your own checks. Verify changing requirements and complete uploads, declarations and submission in the store.",
            "Ayrıntılar için görevleri açın. İlerleme kendi kontrollerinizi gösterir. Güncel koşulları doğrulayın, yükleme, beyan ve gönderimi mağazada tamamlayın.")) }
        External(board.store.console, board.store.name)
        if (!pages) A(href = "/docs") { Text(t("Documentation")) }
        External(repoUrl + "#readme", "GitHub · Mobimarkt")
    }
}
