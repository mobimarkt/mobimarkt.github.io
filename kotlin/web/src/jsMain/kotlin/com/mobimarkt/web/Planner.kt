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
    val plan: PublishingPlan = PublishingPlan()
)

internal class Planner(
    val scope: CoroutineScope,
    initial: PlannerApp,
    val projectUrl: String,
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
    Dashboard(board)
}
