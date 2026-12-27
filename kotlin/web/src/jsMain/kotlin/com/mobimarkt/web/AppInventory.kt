package com.mobimarkt.web

import androidx.compose.runtime.*
import com.mobimarkt.contracts.*
import kotlinx.browser.window
import kotlinx.serialization.json.*
import org.jetbrains.compose.web.attributes.*
import org.jetbrains.compose.web.dom.*

internal data class AppRow(val id: String, val title: String, val identifier: String, val store: StoreInfo?,
    val state: String, val source: String, val version: String = "", val remoteId: String = "")

private val exampleStates = mapOf("GOOGLE_PLAY" to "LIVE", "APPLE_APP_STORE" to "REVIEW",
    "SAMSUNG_GALAXY" to "REMOVED", "HUAWEI_APPGALLERY" to "UNPUBLISHED")

@Composable internal fun statusLabels() = linkedMapOf(
    "LIVE" to local("Published","Yayında"),
    "REVIEW" to local("In review","İncelemede"),
    "UNPUBLISHED" to local("Not published","Yayında değil"),
    "REMOVED" to local("Removed","Kaldırıldı"),
    "DRAFT" to local("Draft","Taslak"),
    "UNKNOWN" to local("Unknown","Bilinmiyor")
)

@Composable internal fun AppInventory(rows: List<AppRow>, render: @Composable (AppRow) -> Unit) {
    var selected by remember { mutableStateOf(setOf<String>()) }
    var query by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("name") }
    val labels = statusLabels()
    var page by remember(selected, query, status, sort) { mutableStateOf(0) }
    val size = 25
    val matches = remember(rows, selected, status, query, sort, labels) { rows.filter { row ->
        (selected.isEmpty() || row.store?.id in selected) && (status.isEmpty() || row.state == status) &&
            listOf(row.title, row.identifier, row.remoteId).any { it.contains(query.trim(), true) }
    }.sortedWith(compareBy<AppRow> {
        when (sort) {
            "store" -> it.store?.name.orEmpty()
            "status" -> labels[it.state].orEmpty()
            else -> it.title.lowercase()
        }
    }.thenBy { it.title.lowercase() }.thenBy { it.store?.name.orEmpty() }).let { if (sort == "desc") it.reversed() else it } }
    val last = (matches.size - 1).coerceAtLeast(0) / size
    val current = page.coerceAtMost(last)
    val start = current * size
    val end = minOf(start + size, matches.size)
    Section({ classes("inventory") }) {
        Div({ classes("inventory-tools") }) {
            Field(local("Search apps","Uygulama ara"), query) { query = it }
            Choices(local("Status","Durum"), status, listOf("" to local("All statuses","Tüm durumlar")) + labels.toList()) { status = it }
            Choices(local("Sort by","Sıralama"), sort, listOf("name" to local("Name A–Z","Ad A–Z"),
                "desc" to local("Name Z–A","Ad Z–A"), "store" to t("Store"), "status" to local("Status","Durum"))) { sort = it }
        }
        Div({ classes("filter-pills","store-filters") }) {
            Button({ attr("aria-pressed",selected.isEmpty().toString()); onClick { selected = emptySet() } }) {
                Text(local("All stores","Tüm mağazalar"))
            }
            StoreCatalog.filter { store -> rows.any { it.store == store } }.forEach { store ->
                val active = store.id in selected
                Button({ attr("aria-pressed",active.toString())
                    onClick { selected = if (active) selected - store.id else selected + store.id } }) {
                    StoreMark(store); Text(store.name)
                }
            }
        }
        Div({ classes("inventory-count"); attr("role","status") }) {
            Text(local("${matches.size} of ${rows.size} listings","${rows.size} kayıttan ${matches.size} tanesi gösteriliyor"))
            if (selected.isNotEmpty() || query.isNotEmpty() || status.isNotEmpty())
                Button({ onClick { selected = emptySet(); query = ""; status = "" } }) { Text(local("Reset filters","Filtreleri temizle")) }
        }
        if (matches.isEmpty()) P({ classes("inventory-empty") }) {
            Text(if (rows.isEmpty()) local("Create a project or import your store apps.","Proje oluşturun veya mağaza uygulamalarınızı içe aktarın.")
                else local("No matching listings.","Filtrelerle eşleşen kayıt yok."))
        }
        if (last > 0) Div({ classes("inventory-pager") }) {
            Button({ if (current == 0) disabled(); onClick { page = current - 1 } }) { Text(local("Previous","Önceki")) }
            Small { Text("${start + 1}–$end / ${matches.size}") }
            Button({ if (current == last) disabled(); onClick { page = current + 1 } }) { Text(local("Next","Sonraki")) }
        }
        matches.subList(start,end).forEach { row ->
            Div({ classes("inventory-row") }) {
                Div({ classes("app-cell") }) {
                    Span({ classes("app-tile") }) { Text(row.title.take(1).uppercase()) }
                    Div {
                        Span({ classes("pd-strong") }) { Text(row.title) }
                        Small { Text(row.identifier.ifBlank { row.remoteId.ifBlank { "—" } }) }
                    }
                }
                Div({ classes("store-cell") }) {
                    row.store?.let { StoreMark(it) }
                    Text(row.store?.name ?: local("Unassigned","Atanmadı"))
                }
                Div({ classes("state-cell") }) {
                    Span({ classes("state-tag", "state-" + row.state) }) { Text(labels[row.state] ?: labels.getValue("UNKNOWN")) }
                    Small { Text(row.source + if (row.version.isNotEmpty()) " · v" + row.version else "") }
                }
                Div({ classes("row-action") }) { render(row) }
            }
        }
    }
}

internal fun Planner.addDestination(target: StoreInfo) {
    update(app.copy(destinations = app.destinations + target.id)) {
        navigate("dashboard",target)
        window.location.hash = "planner"
    }
}

@Composable internal fun GuestApps(apps: List<PlannerApp>, board: Planner) {
    val rows = apps.flatMap { app ->
        val targets = StoreCatalog.filter { it.id in app.destinations || (app.demo && it.id in exampleStates) ||
            (!app.demo && (it.id in app.plan.setup || app.plan.releases.any { r -> it.id in r.answers })) }
        targets.ifEmpty { listOf(null) }.map { store ->
            AppRow(app.id, app.name, if (store?.platform == "iOS") app.ios else app.android.ifBlank { app.ios }, store,
                if (app.demo) exampleStates[store?.id] ?: "DRAFT" else "DRAFT",
                if (app.demo) "Demo" else local("Local plan","Yerel plan"), app.plan.releases.first().version)
        }
    }
    Div({ classes("hub-heading") }) {
        H1 { Text(local("All apps","Tüm uygulamalar")) }
        Div({ classes("pd-actions") }) {
            Action(local("Check package","Paketi kontrol et"),"document",secondary = true) { board.open("check") }
            Action(t("Add app"), "plus") { board.open("add") }
        }
    }
    P { Text(local("Guest mode · Demo statuses are simulated. Your own plans stay in this browser.",
        "Misafir modu · Demo durumları örnektir. Kendi planlarınız bu tarayıcıda saklanır.")) }
    if (board.popup == "check") PanelDialog(board,local("Find stores for a package","Paket için mağaza bul")) {
        H3 { Text(board.app.name) }
        FormatPreview(board.app.destinations + if (board.app.demo) setOf("GOOGLE_PLAY","APPLE_APP_STORE") else emptySet()) { board.addDestination(it) }
    }
    Message(board.error, true)
    AppInventory(rows) { row ->
        Button({ onClick {
            val app = apps.first { it.id == row.id }
            val store = row.store ?: StoreCatalog.first { it.platform == if (app.android.isEmpty() && app.ios.isNotEmpty()) "iOS" else "Android" }
            board.update(app) {
                board.navigate("dashboard",store)
                runCatching { window.sessionStorage.setItem("mobimarkt.plans.v1:" + window.location.pathname + ":" + app.id,
                    store.id + "/dashboard/" + app.plan.releases.first().version) }
                window.location.hash = "planner"
            }
        } }) { Text(local("Open plan","Planı aç")); Icon("right") }
    }
    Div({ classes("hub-bottom") }) {
        Section({ classes("package-card") }) {
            H2 { Text(board.app.name) }
            val setup = StoreWorkflow(board.store,Locale.current == "tr").setupSteps
            val remaining = setup.filter { board.answer(null,it)?.complete != true }
            val next = remaining.firstOrNull()
            Div({ classes("store-cell") }) { StoreMark(board.store); Text(board.store.name) }
            if (next == null) P { Text(local("App setup complete.","Uygulama kurulumu tamamlandı.")) }
            else P { Text(local("${remaining.size} setup tasks left. Next up is ${next.title}.",
                "Kurulumda ${remaining.size} görev kaldı. Sıradaki görev “${next.title}”.")) }
            Action(local("Continue planning","Plana devam et"), "arrow",secondary = true) {
                board.navigate("dashboard")
                window.location.hash = "planner"
            }
        }
        StoreDirectory()
    }
}

@Composable internal fun WorkspaceInventory(data: Console) {
    val inventory = data.workspace.obj("inventory")
    val projects = data.workspace.items("projects")
    val demo = data.workspace.flag("demo")
    val local = local("Workspace","Çalışma alanı")
    val imported = local("Imported","İçe aktarıldı")
    val rows = mutableListOf<AppRow>()
    StoreCatalog.forEach { store ->
        val snapshot = inventory.obj(store.id)
        val apps = snapshot.items("apps")
        val source = if (demo) "Demo" else if (snapshot.string("source") == "API") "API" else imported
        val mapped = projects.filter { it.obj("storeApps").string(store.id).isNotBlank() }.associateBy { it.obj("storeApps").string(store.id) }
        val appIds = apps.map { it.string("id") }.toSet()
        apps.forEach { app ->
            val project = mapped[app.string("id")]
            val report = if (store.id == "GOOGLE_PLAY") data.workspace.obj("playReports").obj(app.string("id")) else empty
            val production = report.obj("tracks").obj("production")
            val state = production.string("state").ifBlank { app.string("state") }
            val origin = if (production.isEmpty()) source + " · " + snapshot.string("updatedAt").take(10)
                else local("Production","Üretim") + " · " + report.string("updatedAt").take(10)
            rows += AppRow(project?.string("id").orEmpty(),app.string("name"),
                app.string("identifier").ifBlank { project?.string("android").orEmpty() },store,
                state,origin,remoteId = app.string("id"))
        }
        projects.forEach { project ->
            val id = project.string("id")
            val mapping = project.obj("storeApps").string(store.id)
            val release = data.workspace.items("releases").firstOrNull { it.string("projectId") == id &&
                it.items("targets").any { target -> target.string("store") == store.id } }
            if ((mapping.isNotBlank() || release != null) && mapping !in appIds) {
                val state = when {
                    demo && mapping.startsWith("fixture-") -> exampleStates[store.id] ?: "DRAFT"
                    mapping.isNotEmpty() -> "UNKNOWN"
                    else -> "DRAFT"
                }
                rows += AppRow(id,project.string("name"),project.string(if (store.platform == "iOS") "ios" else "android"),
                    store,state, if (demo) "Demo" else local,release?.string("version").orEmpty(),mapping)
            }
        }
    }
    projects.filter { p -> rows.none { it.id == p.string("id") } }.forEach {
        rows += AppRow(it.string("id"), it.string("name"), it.string("android").ifBlank { it.string("ios") },null,"DRAFT",local)
    }
    val state = actions()
    Feedback(state)
    AppInventory(rows) { row ->
        val storeId = row.store?.id.orEmpty()
        if (row.id.isNotEmpty()) {
            val base = data.url + "/projects/" + row.id
            A(href = base) { Text(t("Overview")) }
            A(href = "$base/listing#$storeId") { Text(t("Listing")) }
            A(href = "$base/releases#$storeId") { Text(t("Releases")); Icon("right") }
        } else if (data.canEdit) {
            var identifier by remember(storeId,row.remoteId) { mutableStateOf(row.identifier) }
            if (row.identifier.isBlank()) Field("Android package",identifier) { identifier = it }
            WorkButton(local("Start project","Projeye aktar"), !state.busy && identifier.isNotBlank(),"secondary") {
                state.run {
                    val result = request(data.api + "/inventory/project","POST",
                        payload("store" to storeId,"id" to row.remoteId,"identifier" to identifier)).jsonObject
                    window.location.assign(data.url + "/projects/" + result.string("id") + "/listing#" + storeId)
                }
            }
        }
    }
}
