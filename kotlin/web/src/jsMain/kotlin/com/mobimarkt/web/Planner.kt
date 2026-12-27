package com.mobimarkt.web

import androidx.compose.runtime.*
import com.mobimarkt.contracts.*
import kotlinx.browser.window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.jetbrains.compose.web.dom.*

@Serializable
internal data class PlannerApp(
    val id: String,
    val name: String,
    val android: String = "",
    val ios: String = "",
    val demo: Boolean = false,
    val plan: PublishingPlan = PublishingPlan(),
    val destinations: Set<String> = emptySet()
)

@Serializable
private data class Library(val apps: List<PlannerApp>, val active: String)

private fun example(): PlannerApp {
    val setup = StoreCatalog.associate { store ->
        val steps = StoreWorkflow(store, false).setupSteps
        val ids = when (store.id) {
            "GOOGLE_PLAY" -> listOf("privacy", "access", "ads", "rating", "audience", "category", "listing")
            "APPLE_APP_STORE" -> steps.take(5).map { it.id }
            "HUAWEI_APPGALLERY" -> steps.take(3).map { it.id }
            "SAMSUNG_GALAXY" -> steps.take(2).map { it.id }
            else -> emptyList()
        }
        store.id to ids.associateWith { id ->
            val values = when (id) {
                "privacy" -> listOf("https://example.org/privacy")
                "access", "ads" -> listOf("no")
                "rating" -> listOf("4+")
                "audience" -> listOf("18+")
                "listing" -> listOf("Studio Notes", "Organize your ideas", "Take notes and keep your ideas together.")
                "category" -> listOf("Productivity", "support@example.org")
                "data" -> listOf("None")
                "record" -> listOf("com.example.studionotes", "NOTES", "123456789")
                else -> emptyList()
            }
            TaskAnswer(values, true)
        }
    }
    return PlannerApp("sample", "Studio Notes", "com.example.studionotes", "com.example.studionotes",
        demo = true, plan = PublishingPlan(setup = setup))
}

internal class Planner(
    val scope: CoroutineScope,
    initial: PlannerApp,
    val projectUrl: String? = null,
    val editable: Boolean = true,
    val save: suspend (PlannerApp) -> PlannerApp
) {
    var app by mutableStateOf(initial)
    var store by mutableStateOf(StoreCatalog.firstOrNull { it.id == window.location.hash.removePrefix("#") } ?: StoreCatalog.first())
    var version by mutableStateOf(initial.plan.releases.first().version)
    var page by mutableStateOf("dashboard")
    var popup by mutableStateOf("")
    var task by mutableStateOf<Pair<Stage?, Step>?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var hidden by mutableStateOf(false)
    var nav by mutableStateOf(window.innerWidth > 940)
    var expanded by mutableStateOf("")
    val plan get() = app.plan
    val release get() = plan.releases.first { it.version == version }

    fun open(value: String) {
        error = ""
        popup = value
    }
    fun navigate(destination: String, target: StoreInfo = store) {
        page = destination
        store = target
        expanded = ""
        hidden = false
        if (window.innerWidth <= 940) nav = false
        window.scrollTo(0.0, 0.0)
    }
    fun answer(stage: Stage?, step: Step) =
        if (stage == null) plan.setup[store.id]?.get(step.id)
        else release.answers[store.id]?.get(stage.id + "." + step.id)

    fun edit(stage: Stage?, step: Step) {
        task = stage to step
        open("task")
    }
    fun update(next: PlannerApp, after: () -> Unit = {}) {
        if (busy || !editable) return
        busy = true
        error = ""
        scope.launch {
            try {
                app = save(next)
                after()
                popup = ""
            } catch (failure: kotlinx.coroutines.CancellationException) {
                throw failure
            } catch (failure: Exception) {
                error = failure.message ?: "Could not save changes."
            } finally {
                busy = false
            }
        }
    }
    fun saveTask(stage: Stage?, step: Step, answer: TaskAnswer) {
        val next = if (stage == null) {
            plan.copy(setup = plan.setup.changed(store.id, step.id, answer))
        } else {
            val key = stage.id + "." + step.id
            var answers = release.answers.changed(store.id, key, answer)
            // Reopen dependent steps without discarding the user's draft fields.
            if (this.answer(stage, step) != answer) {
                for (later in stage.steps.drop(stage.steps.indexOf(step) + 1)) {
                    val old = this.answer(stage, later) ?: continue
                    answers = answers.changed(store.id, stage.id + "." + later.id, old.copy(complete = false))
                }
            }
            plan.copy(releases = plan.releases.map { if (it == release) it.copy(answers = answers) else it })
        }
        update(app.copy(plan = next))
    }
}

@Composable
internal fun LocalDashboard(pages: Boolean, language: (String) -> Unit, apps: Boolean) {
    val key = "mobimarkt.plans.v1:" + window.location.pathname
    val scope = rememberCoroutineScope()
    val load = remember { runCatching {
        window.localStorage.getItem(key)?.let { json.decodeFromString<Library>(it) }?.also { library ->
            require(library.apps.any { it.id == library.active } && library.apps.all { it.plan.valid() })
        }
    } }
    var library by remember { mutableStateOf(load.getOrNull() ?: Library(listOf(example()), "sample")) }
    var previous by remember { mutableStateOf(runCatching { window.localStorage.getItem(key) }.getOrNull()) }
    fun store(next: Library) {
        check(load.isSuccess && window.localStorage.getItem(key) == previous) {
            "Browser data is unavailable or changed in another tab. Reload before saving."
        }
        val encoded = json.encodeToString(next)
        window.localStorage.setItem(key, encoded)
        previous = encoded
        library = next
    }
    val board = remember(library.active) {
        val planner = Planner(scope, library.apps.first { it.id == library.active }) { next ->
            check(next.plan.valid()) { "Check the version and task fields before saving." }
            store(Library(library.apps.filterNot { it.id == next.id } + next, next.id))
            next
        }
        runCatching {
            val last = window.sessionStorage.getItem(key + ":" + planner.app.id)?.split('/') ?: emptyList()
            val target = StoreCatalog.find { it.id == last.getOrNull(0) } ?: planner.store
            val flow = StoreWorkflow(target, false)
            val pages = listOf("dashboard", "overview") + (flow.tracks + flow.setup).map { it.id }
            planner.store = target
            planner.page = last.getOrNull(1)?.takeIf { it in pages } ?: "dashboard"
            planner.version = planner.plan.releases.find { it.version == last.drop(2).joinToString("/") }?.version ?: planner.version
        }
        planner
    }

    LaunchedEffect(board, board.page, board.store, board.version) {
        runCatching {
            window.sessionStorage.setItem(key + ":" + board.app.id, board.store.id + "/" + board.page + "/" + board.version)
        }
    }
    if (load.isFailure) Message(local("Browser storage is unavailable. Changes cannot be saved.",
        "Tarayıcı depolama alanına erişilemiyor. Değişiklikler kaydedilemez."), true)
    LaunchedEffect(apps) { if (!apps) board.nav = window.innerWidth > 940 }
    if (apps) {
        Div({ classes("pd","pd-full") }) {
            ConsoleHeader(language)
            Main({ id("main"); classes("guest-apps") }) {
                GuestApps(library.apps, board)
            }
        }
    } else Dashboard(board, pages, language)
    when (board.popup) {
        "apps" -> PanelDialog(board, local("Applications", "Uygulamalar")) {
            library.apps.forEach { app ->
                Button({ classes("pd-choice"); onClick { board.update(app) } }) {
                    AppMark(app)
                    Text(app.name + if (app.demo) " · Demo" else "")
                    if (app.id == library.active) Icon("check")
                }
            }
            Action(t("Add app"), "plus") { board.open("add") }
        }
        "add", "settings" -> AppForm(board)
    }
}

@Composable
internal fun ProjectDashboard(data: Console, project: JsonObject) {
    val scope = rememberCoroutineScope()
    val id = project.string("id")
    val board = remember(id) {
        val plan = data.workspace.obj("planners")[id]?.let { json.decodeFromJsonElement<PublishingPlan>(it) } ?: PublishingPlan()
        val app = PlannerApp(id, project.string("name"), project.string("android"), project.string("ios"),
            data.workspace.flag("demo"), plan)
        Planner(scope, app, data.url + "/projects/" + id, data.canEdit) { next ->
            val result = request(data.api + "/projects/" + id + "/planner", "PUT", json.encodeToJsonElement(next.plan).jsonObject)
            next.copy(plan = json.decodeFromJsonElement(result))
        }
    }
    Dashboard(board, false, null)
}
