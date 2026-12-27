package com.mobimarkt.backend

import com.mobimarkt.contracts.*
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class WebTarget(val store: String, val buildId: String, val track: String = "review")
@Serializable internal data class WebDraft(val version: String, val notes: String = "", val sourceCommit: String = "", val targets: List<WebTarget>)
@Serializable internal data class WebApproval(val planHash: String, val planId: String? = null)

private data class Candidate(val android: Boolean, val formats: List<String>, val prerequisite: String)
private val candidates = mapOf(
    "GOOGLE_PLAY" to Candidate(true, listOf("AAB", "APK"), "Complete Play Console declarations and map an existing app."),
    "APPLE_APP_STORE" to Candidate(false, listOf("IPA"), "Create the app record and complete compliance declarations in App Store Connect."),
    "SAMSUNG_GALAXY" to Candidate(true, listOf("APK", "AAB"), "Confirm commercial seller eligibility and register the app in Seller Portal."),
    "HUAWEI_APPGALLERY" to Candidate(true, listOf("APK", "AAB"), "Create the app and confirm regional package eligibility in AppGallery Connect."),
    "XIAOMI_GETAPPS" to Candidate(true, listOf("APK"), "Verify authorized China publishing access. Global publishing access is unverified."),
    "OPPO_APP_MARKET" to Candidate(true, listOf("APK"), "Confirm enterprise or partner access and obtain the current official API guide."),
    "VIVO_APP_STORE" to Candidate(true, listOf("APK"), "Confirm the Open API route and app eligibility for the account region."),
    "HONOR_APP_MARKET" to Candidate(true, listOf("APK"), "Create the China app record and verify Publish API permissions.")
)
private val fields = listOf("title", "summary", "description", "subtitle", "keywords", "notes", "support", "privacy")

internal class WebReleases(private val pg: Pg, private val settings: Settings) {
    private fun <T> write(slug: String, cookie: String?, bearer: String?, projectId: String?, releaseId: UUID? = null,
        approval: Boolean = false, block: (Connection, JsonObject, Member) -> T): T = pg.transaction { db ->
        val workspace = db.workspace(slug, lock = true)
        val actor = if (bearer.isNullOrEmpty()) {
            val browser = db.browser(cookie, settings)
            workspace.member(browser.subject, browser.demo, "web:" + browser.subject, browser.name)
        } else {
            val raw = bearer.removePrefix("Bearer ")
            demand(!approval && Regex("^md_[0-9a-f-]{36}\\.[A-Za-z0-9_-]{43}$").matches(raw), 403, "SCOPE_DENIED", "This action requires a permitted workspace credential.")
            val client = workspace.arr("apiClients").find { it.text("hash") == digest(raw) && Instant.parse(it.text("expiresAt")).isAfter(Instant.now()) }
                ?: throw Problem(401, "UNAUTHENTICATED", "API credential is invalid or expired.")
            val scopes = (client["scopes"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
            val requiredProject = projectId ?: releaseId?.let { workspace.find("releases", it).text("projectId") }
            demand(client.text("projectId") == requiredProject && "draft" in scopes, 403, "SCOPE_DENIED", "The credential cannot edit this project.")
            workspace.member(client.text("by"), workspace.flag("demo"), client.text("id"), "API · " + client.text("label"))
        }
        demand(!actor.demo || settings.demo, 401, "DEMO_DISABLED", "Demo access is disabled.")
        demand((if (approval) "submit" else "metadata") in actor.scopes, 403, "FORBIDDEN", "Your workspace role cannot perform this action.")
        db.limits("ktor-web-release:${actor.grantId}", 120, 60)
        block(db, workspace, actor)
    }

    fun create(slug: String, cookie: String?, bearer: String?, projectId: UUID, draft: WebDraft) =
        write(slug, cookie, bearer, projectId.toString()) { db, workspace, actor ->
            workspace.find("projects", projectId)
            val release = createDraft(workspace, projectId, draft, actor.subject)
            db.saveWorkspace(workspace.with("releases" to JsonArray(listOf(release) + workspace.arr("releases"))))
            db.audit(workspace, actor.name, "release.created", release.text("id"))
            release
        }

    fun edit(slug: String, cookie: String?, bearer: String?, releaseId: UUID, revision: Int, draft: WebDraft) =
        write(slug, cookie, bearer, null, releaseId = releaseId) { db, workspace, actor ->
            val previous = workspace.find("releases", releaseId)
            requireRevision(previous, revision)
            demand(previous.value("operationId") == null, 409, "RELEASE_LOCKED", "Clone the release into a new draft after execution.")
            val next = createDraft(workspace, checkedUuid(previous.text("projectId")), draft, actor.subject, previous)
            db.saveWorkspace(workspace.replaceItem("releases", next))
            db.audit(workspace, actor.name, "release.updated", releaseId.toString())
            next
        }

    fun preflight(slug: String, cookie: String?, bearer: String?, releaseId: UUID) =
        write(slug, cookie, bearer, null, releaseId = releaseId) { db, workspace, actor ->
            val release = workspace.find("releases", releaseId)
            demand(release.value("operationId") == null, 409, "RELEASE_LOCKED", "Create a new draft to change an executed release.")
            val snapshot = snapshotHash(workspace, release)
            val project = workspace.find("projects", checkedUuid(release.text("projectId")))
            val planned = release.arr("targets").map { planTarget(workspace, project, it) }
            val hash = "sha256:" + digest(canonical(buildJsonObject { put("snapshot", snapshot); put("targets", JsonArray(planned)) }))
            val plan = buildJsonObject {
                put("id", UUID.randomUUID().toString()); put("hash", hash); put("snapshotHash", snapshot)
                put("createdAt", now()); put("expiresAt", Instant.now().plusSeconds(1800).toString()); put("targets", JsonArray(planned))
            }
            val updated = release.arr("targets").zip(planned).map { (target, intent) ->
                val issue = (intent["issues"] as JsonArray).firstOrNull()?.jsonPrimitive?.content
                val blocked = issue != null || intent.text("appId").isEmpty()
                target.with("state" to JsonPrimitive(if (blocked) "BLOCKED" else "READY_FOR_APPROVAL"),
                    "note" to JsonPrimitive(issue ?: if (blocked) (intent["manual"] as JsonArray).first().jsonPrimitive.content else "Plan ready for review."),
                    "updatedAt" to JsonPrimitive(now()))
            }
            db.saveWorkspace(workspace.replaceItem("releases", release.with("targets" to JsonArray(updated), "plan" to plan)))
            db.audit(workspace, actor.name, "release.preflighted", releaseId.toString())
            plan
        }

    fun approve(slug: String, cookie: String?, bearer: String?, releaseId: UUID, planId: UUID, hash: String) =
        write(slug, cookie, bearer, null, approval = true) { db, workspace, actor ->
            val release = workspace.find("releases", releaseId)
            val plan = release.obj("plan")
            val until = plan.value("expiresAt")?.let(Instant::parse) ?: Instant.EPOCH
            demand(plan.text("id") == planId.toString() && plan.text("hash") == hash && until.isAfter(Instant.now()) &&
                plan.text("snapshotHash") == snapshotHash(workspace, release), 409, "PLAN_STALE", "Run preflight again and approve the current plan.")
            val targets = release.arr("targets")
            demand(release.value("operationId") == null && plan["approval"] == null &&
                targets.all { it.text("state") in listOf("READY_FOR_APPROVAL", "BLOCKED") },
                409, "APPROVAL_CONFLICT", "This plan cannot be approved in its current state.")
            demand(!workspace.flag("separateApproval") || release.text("createdBy") != actor.subject,
                403, "SECOND_APPROVER_REQUIRED", "A different release manager must approve.")
            demand(targets.any { it.text("state") == "READY_FOR_APPROVAL" }, 422, "PREFLIGHT_BLOCKED", "Resolve a target before approval.")
            val approval = buildJsonObject { put("by", actor.name); put("at", now()); put("hash", hash) }
            val updated = targets.map { if (it.text("state") != "READY_FOR_APPROVAL") it else it.with("state" to JsonPrimitive("APPROVED")) }
            val approved = plan.with("approval" to approval)
            db.saveWorkspace(workspace.replaceItem("releases", release.with("targets" to JsonArray(updated), "plan" to approved)))
            db.audit(workspace, actor.name, "release.approved", releaseId.toString())
            approved
        }
}

private fun createDraft(workspace: JsonObject, projectId: UUID, input: WebDraft, subject: String, previous: JsonObject? = null): JsonObject {
    val version = input.version.trim()
    demand(version.length in 1..80 && input.notes.length <= 8000 && Regex("^(?:[a-fA-F0-9]{7,64})?$").matches(input.sourceCommit),
        422, "INVALID_RELEASE", "Check the version, notes and source commit.")
    demand(input.targets.size in 1..8 && input.targets.map(WebTarget::store).distinct().size == input.targets.size,
        422, "INVALID_TARGET_SCOPE", "Choose one build per store.")
    val targets = input.targets.map { target ->
        val store = StoreCatalog.firstOrNull { it.id == target.store }
        demand(store != null && (target.track == "review" || target.track in store.releaseChannels()),
            422, "INVALID_STORE", "Choose a known store and track.")
        val artifact = workspace.arr("files").find { it.text("id") == target.buildId && it.text("projectId") == projectId.toString() && it.text("kind") == "build" }
        demand(artifact != null, 422, "BUILD_NOT_FOUND", "Choose a build from the current project.")
        val existing = previous?.arr("targets")?.find { it.text("store") == target.store }
        buildJsonObject {
            put("id", existing?.text("id") ?: UUID.randomUUID().toString()); put("store", target.store); put("buildId", target.buildId)
            put("track", target.track); put("state", "DRAFT"); put("note", ""); put("attempts", 0); put("updatedAt", now())
        }
    }
    return buildJsonObject {
        put("id", previous?.text("id") ?: UUID.randomUUID().toString()); put("projectId", projectId.toString())
        put("version", version); put("notes", input.notes); put("sourceCommit", input.sourceCommit)
        put("revision", (previous?.number("revision") ?: 0) + 1); put("targets", JsonArray(targets))
        put("createdAt", previous?.text("createdAt") ?: now()); put("createdBy", previous?.value("createdBy") ?: subject)
    }
}

private fun planTarget(workspace: JsonObject, project: JsonObject, target: JsonObject): JsonObject {
    val store = target.text("store")
    val capability = candidates.getValue(store)
    val build = workspace.arr("files").find { it.text("id") == target.text("buildId") && it.text("projectId") == project.text("id") }
    val connection = workspace.arr("connections").find { it.text("store") == store }
    val expected = project.text(if (capability.android) "android" else "ios")
    val mapped = project.obj("storeApps").text(store)
    val locales = project.obj("listing")
    val demo = workspace.flag("demo")
    val issues = buildList {
        if (connection == null) add("Set up a connection in the workspace.")
        if (expected.isEmpty()) add("Set the build identifier on the project.")
        if (build?.text("format") !in capability.formats) add("Expected build format: " + capability.formats.joinToString(" or ") + ".")
        if (!build?.value("identifier").isNullOrEmpty() && build.text("identifier") != expected) add("The build identifier does not match the project.")
        if (!demo && build?.text("inspection") != "VERIFIED") add("A verified signature and package identifier are required.")
        if (locales.obj(project.text("locale")).text("title").isEmpty()) add("Add a title in the default listing locale.")
        if (!demo) add("Live submission is disabled. Authorized provider testing is pending.")
    }
    val manual = buildList {
        if (mapped.isEmpty()) add("Map the registered app ID from the official console.")
        if (!demo) add(capability.prerequisite)
    }
    val operations = if (demo) listOf("Simulate build upload", "Simulate listing and media updates", "Simulate submission for review") else emptyList()
    val diff = locales.toSortedMap().flatMap { (locale, entry) ->
        val listing = entry.jsonObject
        val overrides = project.obj("overrides").obj("$store/$locale")
        fields.mapNotNull { field ->
            val overridden = field in overrides
            val value = if (overridden) overrides[field] ?: JsonNull else listing[field] ?: JsonNull
            if (!overridden && (value as? JsonPrimitive)?.contentOrNull.isNullOrEmpty()) null
            else buildJsonObject {
                put("locale", locale); put("field", field); put("value", value); put("source", if (overridden) "Store override" else "Shared")
            }
        }
    }
    return buildJsonObject {
        put("store", store); put("buildId", target.text("buildId")); put("track", target.text("track")); put("appId", mapped)
        put("account", connection?.text("label").orEmpty()); put("build", build?.text("name").orEmpty()); put("sha256", build?.text("sha256").orEmpty())
        put("baseline", if (demo) "demo" else ""); put("issues", JsonArray(issues.map(::JsonPrimitive))); put("manual", JsonArray(manual.map(::JsonPrimitive)))
        put("operations", JsonArray(operations.map(::JsonPrimitive))); put("diff", JsonArray(diff))
    }
}
