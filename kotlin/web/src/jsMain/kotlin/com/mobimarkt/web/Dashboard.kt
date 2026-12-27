package com.mobimarkt.web

import androidx.compose.runtime.*
import com.mobimarkt.contracts.*
import kotlinx.browser.window
import org.jetbrains.compose.web.attributes.*
import org.jetbrains.compose.web.dom.*

internal const val repoUrl = "https://github.com/mobimarkt/mobimarkt.github.io"
@Composable internal fun local(en: String, tr: String) = if (Locale.current == "tr") tr else en

@Composable
internal fun Dashboard(board: Planner) {
    val tr = Locale.current == "tr"
    val flow = remember(board.store, tr) { StoreWorkflow(board.store, tr) }
    val track = flow.tracks.find { it.id == board.page }
    val section = flow.setup.find { it.id == board.page }
    val overview = board.page == "overview"
    val title = track?.title ?: section?.title ?: t(if (overview) "Publishing overview" else "Dashboard")
    Div({ classes("pd", "pd-embedded") }) {
        Div({ classes("pd-shell") }) {
            Div({ classes("pd-main") }) {
                Div({ classes("pd-heading") }) {
                    H1 { Text(title) }
                    Div({ classes("pd-actions") }) {
                        if (board.plan.releases.size > 1) Choices("Version", board.version,
                            board.plan.releases.map { it.version to ("v" + it.version) }) { board.version = it }
                        if (board.editable) Action(t("Create release"), "plus") { board.open("release") }
                        else Span { Text(local("Read only", "Salt okunur")) }
                    }
                }
                if (board.app.demo) Message(local("Demo workspace · Simulated store activity", "Demo çalışma alanı · Simüle edilen mağaza işlemleri"))
                Div({ classes("pd-tabs") }) {
                    MenuItem(board, "dashboard", "grid", t("Dashboard"))
                    MenuItem(board, "overview", "layers", t("Publishing overview"))
                    A(href = board.projectUrl + "/listing#" + board.store.id) { Text(board.store.name + " · " + t("Listing")); Icon("arrow") }
                    A(href = board.projectUrl + "/releases#" + board.store.id) { Text(t("Releases")); Icon("arrow") }
                    Button({ onClick { board.open("help") } }) { Text(t("Help")) }
                }
                if (overview) OverviewTable(board)
                else Div({ classes("pd-columns") }) {
                    Div({ classes("pd-primary") }) {
                        if (track == null) Setup(board, flow, section)
                        if (section == null) Tracks(board, flow, track)
                    }
                    Stores(board, flow)
                }
                Div({ classes("pd-foot") }) {
                    Icon("group")
                    Text(local("Workspace plan", "Çalışma alanı planı"))
                    Text(local(" · Progress is self-reported. No automatic submissions.", " · İlerleme manuel kaydedilir. Otomatik gönderim yapılmaz."))
                }
            }
        }
        when (board.popup) {
            "fees" -> PanelDialog(board, t("App stores")) { StoreDirectory() }
            "connection" -> PanelDialog(board, board.store.name) {
                ConnectionGuide(board.store)
                AccountNotice()
                External(board.store.console, t("Official console"))
            }
            "task" -> board.task?.let { (stage, step) -> TaskDialog(board, stage, step) }
            "release", "details" -> ReleaseDialog(board)
            "help" -> HelpDialog(board)
            "stores" -> PanelDialog(board, t("App stores")) {
                StoreRows(board)
                External(board.store.console, t("Official console"))
                Action(local("Connection requirements", "Bağlantı gereksinimleri"), secondary = true) { board.open("connection") }
                flow.registration?.let { step ->
                    Action(t("Set up app record"), secondary = true) { board.edit(null, step) }
                }
            }
        }
    }
}

@Composable
private fun MenuItem(board: Planner, page: String, icon: String, caption: String) {
    Button({
        if (board.page == page) attr("aria-current", "page")
        onClick { board.navigate(page) }
    }) { Icon(icon); Text(caption) }
}

@Composable
private fun Stores(board: Planner, flow: StoreWorkflow) {
    Div({ classes("pd-secondary") }) {
        Button({ classes("pd-pick-store"); onClick { board.open("stores") } }) {
            StoreMark(board.store); Text(board.store.name); Icon("down")
        }
        Section({ classes("pd-card", "pd-stores") }) {
            H2 { Text(t("App stores")); Small { Text(StoreCatalog.size.toString()) } }
            StoreRows(board)
            Button({ classes("pd-all"); onClick { board.navigate("overview") } }) {
                Text(t("Publishing overview")); Icon("arrow")
            }
        }
        Section({ classes("pd-card", "pd-links") }) {
            H2 { Text(local("Account fees", "Hesap ücretleri")) }
            FeeTag(board.store)
            Button({ onClick { board.open("fees") } }) {
                Text(local("Compare stores", "Mağazaları karşılaştır")); Icon("right")
            }
        }
        Section({ classes("pd-card", "pd-links") }) {
            H2 { Text(local("Quick links", "Hızlı bağlantılar")) }
            Button({ onClick { board.open("connection") } }) {
                Text(local("Connection requirements", "Bağlantı gereksinimleri")); Icon("right")
            }
            External(board.store.console, when (board.store.id) {
                "GOOGLE_PLAY" -> "Google Play Console"
                "APPLE_APP_STORE" -> "App Store Connect"
                else -> board.store.name
            })
            flow.registration?.let { step ->
                Button({ onClick { board.edit(null, step) } }) {
                    Text(t("Set up app record")); Icon(if (board.answer(null, step)?.complete == true) "check" else "right")
                }
            }
            board.projectUrl.let { base ->
                listOf("stores" to "Store mapping", "media" to "Builds and media", "screenshots" to "Screenshot studio").forEach { (path, key) ->
                    A(href = "$base/$path") { Text(t(key)); Icon("right") }
                }
            }
            Button({ onClick { board.open("help") } }) { Text(local("Publishing guide", "Yayın rehberi")); Icon("right") }
        }
    }
}

@Composable
private fun StoreRows(board: Planner) {
    val tr = Locale.current == "tr"
    StoreCatalog.forEach { store ->
        val flow = remember(store, tr) { StoreWorkflow(store, tr) }
        val count = flow.setupSteps.count { board.plan.setup[store.id]?.get(it.id)?.complete == true }
        Button({
            classes("pd-store")
            attr("aria-pressed", (store == board.store).toString())
            onClick {
                val target = board.page.takeIf { page -> (flow.tracks + flow.setup).any { it.id == page } } ?: "dashboard"
                board.navigate(target, store)
                board.popup = ""
            }
        }) {
            StoreMark(store)
            Span { Text(store.name) }
            Small { Text("$count/${flow.setupSteps.size}") }
        }
    }
}

@Composable
private fun OverviewTable(board: Planner) {
    Div({ classes("pd-overview") }) {
        StoreCatalog.forEach { store ->
            val tr = Locale.current == "tr"
            val flow = remember(store, tr) { StoreWorkflow(store, tr) }
            Section({ classes("pd-card") }) {
                H2 { StoreMark(store); Text(store.name) }
                val setupCount = flow.setupSteps.count { board.plan.setup[store.id]?.get(it.id)?.complete == true }
                Button({ onClick { board.navigate("dashboard", store) } }) {
                    Text(t("App setup")); Small { Text("$setupCount/${flow.setupSteps.size}") }; Icon("right")
                }
                flow.tracks.forEach { stage ->
                    val done = stage.steps.count { board.release.answers[store.id]?.get(stage.id + "." + it.id)?.complete == true }
                    Button({ onClick { board.navigate(stage.id, store) } }) {
                        Text(stage.title)
                        if (stage.requiresSetup && setupCount < flow.setupSteps.size) Icon("lock")
                        Small { Text("$done/${stage.steps.size}") }; Icon("right")
                    }
                }
                External(store.console, t("Official console"))
            }
        }
    }
}

@Composable
private fun Setup(board: Planner, flow: StoreWorkflow, section: Stage?) {
    val groups = if (section == null) flow.setup else listOf(section)
    val steps = groups.flatMap { it.steps }
    val done = steps.count { board.answer(null, it)?.complete == true }
    Section({ classes("pd-card", "pd-setup") }) {
        Div({ classes("pd-intro") }) {
            Div {
                H2 { Text(local("Set up your app", "Uygulamanızın kurulumu")) }
                P { Text(local("Prepare your app for ${board.store.name}.", "Uygulamanızı ${board.store.name} için hazırlayın.")) }
                Div({ classes("pd-progress"); attr("role", "status") }) {
                    TagElement<org.w3c.dom.HTMLElement>("progress", {
                        attr("value", done.toString()); attr("max", steps.size.toString()); attr("aria-label", board.store.name)
                    }, null)
                    Span({ classes("pd-strong") }) { Text("$done/${steps.size} " + local("completed", "tamamlandı")) }
                }
            }
            Img("brand/setup.svg", "")
        }
        groups.forEachIndexed { index, group ->
            Div({ classes("pd-group") }) {
                Div({ classes("pd-group-title") }) {
                    H3 { Text(group.title) }
                    if (index == 0) Label(attrs = { classes("pd-toggle") }) {
                        Input(InputType.Checkbox, attrs = { checked(board.hidden); onInput { board.hidden = it.value } })
                        Text(local("Hide completed", "Tamamlananları gizle"))
                    }
                }
                Steps(board, group, setup = true, locked = false)
            }
        }
    }
}

@Composable
private fun Tracks(board: Planner, flow: StoreWorkflow, single: Stage?) {
    val ready = flow.setupSteps.all { board.answer(null, it)?.complete == true }
    Div({ classes("pd-group-title", "pd-release-heading") }) {
        H2({ classes("pd-subtitle") }) {
            Text(if (single == null) local("Publish your app", "Uygulamanızı yayınlayın") else board.store.name)
        }
        Button({ classes("pd-details"); onClick { board.open("details") } }) {
            Text(t("Version") + " " + board.version)
            Icon("right")
        }
    }
    (if (single == null) flow.tracks else listOf(single)).forEach { stage ->
        val locked = stage.requiresSetup && !ready
        val expanded = single != null || board.expanded == stage.id
        val done = stage.steps.count { board.answer(stage, it)?.complete == true }
        Section({ classes("pd-card", "pd-track") }) {
            Button({
                classes("pd-stage")
                attr("aria-expanded", expanded.toString())
                onClick {
                    if (single != null) board.navigate("dashboard")
                    else board.expanded = if (expanded) "" else stage.id
                }
            }) {
                Icon(stage.icon)
                Div {
                    H3 { Text(stage.title) }
                    Small {
                        if (locked) { Icon("lock"); Text(local("Finish app setup first", "Önce kurulumu tamamlayın")) }
                        else Text(board.store.name + " · v" + board.version)
                    }
                }
                Span { Text("$done/${stage.steps.size}") }
                Icon(if (expanded) "up" else "down")
            }
            if (expanded) {
                if (flow.optionalChannels && stage.id != "production") P {
                    Text(local("Optional. Availability varies by account and region.", "İsteğe bağlıdır. Erişim hesaba ve bölgeye göre değişir."))
                }
                if (locked) Button({ classes("pd-link"); onClick { board.navigate("dashboard") } }) {
                    Text(t("App setup")); Icon("arrow")
                }
                Steps(board, stage, setup = false, locked)
            }
        }
    }
}

@Composable
private fun Steps(board: Planner, group: Stage, setup: Boolean, locked: Boolean) {
    val stage = if (setup) null else group
    val next = group.steps.indexOfFirst { board.answer(stage, it)?.complete != true }
    val visible = group.steps.filterNot { setup && board.hidden && board.answer(stage, it)?.complete == true }
    if (visible.isEmpty()) P { Text(local("All tasks completed.", "Tüm görevler tamamlandı.")) }
    Div({ classes("pd-steps") }) {
        visible.forEachIndexed { index, step ->
            val answer = board.answer(stage, step)
            val done = answer?.complete == true
            val disabled = locked || (!setup && next >= 0 && index > next)
            val status = when {
                disabled -> local("Locked", "Kilitli")
                done -> local("Completed", "Tamamlandı")
                answer != null -> local("Draft", "Taslak")
                else -> local("Pending", "Bekliyor")
            }
            Button({
                classes("pd-step")
                if (done) classes("pd-done")
                if (disabled) disabled()
                attr("aria-label", step.title + ", " + status)
                onClick { board.edit(stage, step) }
            }) {
                Span({ classes("pd-node") }) {
                    when {
                        disabled -> Icon("lock")
                        done -> Icon("check")
                        else -> Span { }
                    }
                }
                Span({ classes("pd-text") }) { Text(step.title) }
                if (answer != null && !done && !disabled) Small { Text(status) }
                if (!disabled && !done) Icon("right")
            }
        }
    }
}
