package com.mobimarkt.backend

import com.mobimarkt.contracts.*
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@kotlinx.serialization.Serializable
internal data class DeploymentOperation(val operationId: String, val releaseId: String, val status: String)

@Serializable internal data class WebTarget(val store: String, val buildId: String, val track: String, val closedTrack: String = "")
@Serializable internal data class WebDraft(val version: String, val notes: String = "", val sourceCommit: String = "", val targets: List<WebTarget>)
@Serializable internal data class WebApproval(val planHash: String, val planId: String? = null)

private val fields = listOf("title", "summary", "description", "subtitle", "keywords", "notes", "support", "privacy")

internal class WebReleases(private val pg: Pg, private val settings: Settings, private val publishing: Publishing = Publishing()) {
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
            val planned = release.arr("targets").map { planTarget(workspace, project, release, it, snapshot, publishing) }
            val hash = "sha256:" + digest(canonical(buildJsonObject { put("snapshot", snapshot); put("targets", JsonArray(planned)) }))
            val plan = buildJsonObject {
                put("id", UUID.randomUUID().toString()); put("hash", hash); put("snapshotHash", snapshot)
                put("createdAt", now()); put("expiresAt", Instant.now().plusSeconds(1800).toString()); put("targets", JsonArray(planned))
            }
            val updated = release.arr("targets").zip(planned).map { (target, intent) ->
                val issue = (intent["issues"] as JsonArray).firstOrNull()?.jsonPrimitive?.content
                val blocked = issue != null || intent.text("appId").isEmpty()
                val manual = !blocked && intent["authorization"] == null && !workspace.flag("demo")
                target.with("acknowledged" to null,"state" to JsonPrimitive(if (blocked) "BLOCKED" else if (manual) "MANUAL_ACTION_REQUIRED" else "READY_FOR_APPROVAL"),
                    "note" to JsonPrimitive(issue ?: if (manual) "API submission is not authorized for this target." else "Plan ready for review."),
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
                targets.all { it.text("state") in listOf("READY_FOR_APPROVAL", "BLOCKED", "MANUAL_ACTION_REQUIRED") },
                409, "APPROVAL_CONFLICT", "This plan cannot be approved in its current state.")
            demand(!workspace.flag("separateApproval") || release.text("createdBy") != actor.subject,
                403, "SECOND_APPROVER_REQUIRED", "A different release manager must approve.")
            demand(targets.any { it.text("state") == "READY_FOR_APPROVAL" }, 422, "PREFLIGHT_BLOCKED", "Resolve a target before approval.")
            val approval = buildJsonObject { put("by", actor.name); put("approverHash",digest(actor.subject)); put("at", now()); put("hash", hash) }
            val updated = targets.map { if (it.text("state") != "READY_FOR_APPROVAL") it else it.with("state" to JsonPrimitive("APPROVED")) }
            val approved = plan.with("approval" to approval)
            db.saveWorkspace(workspace.replaceItem("releases", release.with("targets" to JsonArray(updated), "plan" to approved)))
            db.audit(workspace, actor.name, "release.approved", releaseId.toString())
            approved
        }

    fun webSubmit(cookie: String?, authorization: String?, workspaceSlug: String, releaseId: UUID, key: String, input: WebSubmit): DeploymentOperation =
        pg.transaction { db ->
            val workspace = db.workspace(workspaceSlug, lock = true)
            val actor = if (authorization.isNullOrEmpty()) {
                val browser = db.browser(cookie, settings)
                workspace.member(browser.subject, browser.demo, "web:" + browser.subject, browser.name)
            } else {
                val raw = authorization.removePrefix("Bearer ")
                demand(Regex("^md_[0-9a-f-]{36}\\.[A-Za-z0-9_-]{43}$").matches(raw), 401, "UNAUTHENTICATED", "Use a workspace API credential.")
                val client = workspace.arr("apiClients").find { it.text("hash") == digest(raw) && Instant.parse(it.text("expiresAt")).isAfter(Instant.now()) }
                    ?: throw Problem(401, "UNAUTHENTICATED", "API credential is invalid or expired.")
                val release = workspace.find("releases", releaseId)
                val scopes = (client["scopes"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
                demand(client.text("projectId") == release.text("projectId") && "submit" in scopes, 403, "SCOPE_DENIED", "The token does not cover this release.")
                workspace.member(client.text("by"), workspace.flag("demo"), client.text("id"), "API · " + client.text("label"))
            }
            demand(!actor.demo || settings.demo, 401, "DEMO_DISABLED", "Demo access is disabled.")
            demand("submit" in actor.scopes, 403, "FORBIDDEN", "Your workspace role cannot queue this release.")
            db.limits("ktor-submit:${actor.grantId}", 60, 60)
            submitApproved(db, workspace, actor, releaseId, key, input)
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
        demand(store != null && target.track in store.releaseChannels(),
            422, "INVALID_STORE", "Choose a known store and track.")
        val artifact = workspace.arr("files").find { it.text("id") == target.buildId && it.text("projectId") == projectId.toString() && it.text("kind") == "build" }
        demand(artifact != null, 422, "BUILD_NOT_FOUND", "Choose a build from the current project.")
        val destination = storeTrack(target.store, target.track, target.closedTrack.trim())
        demand(artifact!!.text("format") in store!!.formats(), 422, "BUILD_FORMAT", "Select a compatible build for this store.")
        val existing = previous?.arr("targets")?.find { it.text("store") == target.store }
        buildJsonObject {
            put("id", existing?.text("id") ?: UUID.randomUUID().toString()); put("store", target.store); put("buildId", target.buildId)
            put("destination",destination); put("track", target.track); put("state", "DRAFT"); put("note", ""); put("attempts", 0); put("updatedAt", now())
        }
    }
    return buildJsonObject {
        put("id", previous?.text("id") ?: UUID.randomUUID().toString()); put("projectId", projectId.toString())
        put("version", version); put("notes", input.notes); put("sourceCommit", input.sourceCommit)
        put("revision", (previous?.number("revision") ?: 0) + 1); put("targets", JsonArray(targets))
        put("createdAt", previous?.text("createdAt") ?: now()); put("createdBy", previous?.value("createdBy") ?: subject)
    }
}

internal fun planTarget(workspace: JsonObject, project: JsonObject, release: JsonObject, target: JsonObject,
                        snapshot: String, publishing: Publishing): JsonObject {
    val store = target.text("store")
    val capability = StoreCatalog.first { it.id == store }
    val channel = target.text("track")
    val destination = target.text("destination")
    val build = workspace.arr("files").find { it.text("id") == target.text("buildId") && it.text("projectId") == project.text("id") }
    val connection = workspace.arr("connections").find { it.text("store") == store }
    val expected = project.text(if (capability.platform == "Android") "android" else "ios")
    val mapped = project.obj("storeApps").text(store)
    val locales = project.obj("listing")
    val demo = workspace.flag("demo")
    val permit = if (demo) null else publishing.permit(workspace, target, snapshot)
    val listed = workspace.obj("inventory").obj(store).arr("apps").find { it.text("id") == mapped }
    val locale = project.text("locale")
    val overrides = project.obj("overrides").obj("$store/$locale")
    val issues = buildList {
        if (connection == null) add("Set up a connection in the workspace.")
        if (expected.isEmpty()) add("Set the build identifier on the project.")
        if (mapped.isBlank()) add("Map the registered app ID from the official console.")
        if (!demo && store == "GOOGLE_PLAY" && mapped != expected) add("Play app ID must equal the Android package name.")
        if (!demo && store == "APPLE_APP_STORE" && !mapped.matches(Regex("[0-9]+"))) add("Use the numeric Apple app ID.")
        if (!demo && store == "SAMSUNG_GALAXY" && !mapped.matches(Regex("[0-9]{12}"))) add("Use the 12-digit Galaxy content ID.")
        if (listed != null && listed.text("identifier").isNotEmpty() && listed.text("identifier") != expected)
            add("The imported app belongs to another package or bundle.")
        if (channel !in capability.releaseChannels() || destination.isBlank()) add("Select the exact destination in the draft.")
        if (build?.text("format") !in capability.formats()) add("Expected build format: " + capability.formats().joinToString(" or ") + ".")
        if (build?.text("identifier") != expected) add("Verify that the build identifier matches the project.")
        if (!demo && build?.text("inspection") != "VERIFIED") add("A verified signature and package identifier are required.")
        val title = if ("title" in overrides) overrides.text("title") else locales.obj(locale).text("title")
        if (title.isBlank()) add("Add a title in the default listing locale.")
        if (store == "GOOGLE_PLAY" && release.text("notes").length > 500) add("Shorten Play release notes to 500 characters.")
    }
    val manual = buildList {
        if (!demo && (permit == null || issues.isNotEmpty())) {
            add(manualSteps(store))
            add(if (channel == "production") "Verify countries, pricing, declarations and release timing in the official console."
                else "Check testing eligibility, tester access and availability for the selected channel in the official console.")
            add("Complete upload and submission in the official console. No provider request will be made.")
        } else if (!demo) {
            add("Review listing, media and compliance in the store. These fields are not sent by this operation.")
            if (store != "GOOGLE_PLAY") add("Verify that the staged binary matches this approved artifact before submitting.")
        }
    }
    val operations = when {
        demo -> listOf("Simulate build upload", "Simulate submission for review")
        permit != null && issues.isEmpty() -> publishingSteps(store,channel)
        else -> emptyList()
    }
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
        put("identifier",expected); put("locale",locale); put("destination",destination)
        put("versionCode",build?.text("versionCode").orEmpty()); put("console",capability.console)
        put("mode",when { demo -> "SIMULATED"; operations.isEmpty() -> "MANUAL"; else -> "API" })
        if (permit != null && issues.isEmpty()) put("authorization",permit.description())
        put("baseline", if (demo) "demo" else ""); put("issues", JsonArray(issues.map(::JsonPrimitive))); put("manual", JsonArray(manual.map(::JsonPrimitive)))
        put("operations", JsonArray(operations.map(::JsonPrimitive))); put("diff", JsonArray(diff))
    }
}

private fun submitApproved(db: Connection, workspace: JsonObject, actor: Member, releaseId: UUID, key: String, input: WebSubmit): DeploymentOperation {
    validateKey(key)
    val org = checkedUuid(workspace.text("id"))
    val release = workspace.find("releases", releaseId)
    val operation = "ktor.deploy:$releaseId"
    val sorted = input.targetIds.map(::checkedUuid).map(UUID::toString).sorted()
    demand(sorted.size in 1..8 && sorted.distinct().size == sorted.size, 422, "INVALID_TARGET_SCOPE", "Select at least one distinct target.")
    val requestHash = digest(canonical(buildJsonObject {
        put("planId", input.planId); put("planHash", input.planHash)
        put("targets", JsonArray(sorted.map(::JsonPrimitive))); put("partial", input.partial); put("confirmProduction",input.confirmProduction)
    }))
    val replay = db.query("SELECT request_hash,response FROM idempotency WHERE org_id=? AND actor=? AND operation=? AND key=?",
        org, actor.grantId, operation, key) { it.getString("request_hash") to it.getString("response") }.firstOrNull()
    if (replay != null) {
        demand(replay.first == requestHash, 409, "IDEMPOTENCY_CONFLICT", "That key already refers to another request.")
        return codec.decodeFromString<DeploymentOperation>(replay.second)
    }
    val view = workspace.publicRelease(release).approvedPlan
    demand(view != null && view.id == input.planId && view.hash == input.planHash,
        409, "APPROVAL_REQUIRED", "The exact plan must be current and approved in the workspace.")
    val targets = release.arr("targets")
    val allowed = view!!.targets.map { it.id }.toSet()
    demand(allowed.containsAll(sorted), 422, "INVALID_TARGET_SCOPE", "Only approved targets may be submitted.")
    demand(sorted.size == targets.size || input.partial, 422, "PARTIAL_ACK_REQUIRED", "Acknowledge the excluded targets.")
    demand(input.confirmProduction || targets.none { it.text("id") in sorted && it.text("track") == "production" },
        422, "CONFIRM_PRODUCTION", "Confirm production submission for these targets.")
    val op = UUID.randomUUID().toString()
    val updated = targets.map { target ->
        if (target.text("id") !in sorted) target else {
            db.execute("INSERT INTO deployment_jobs (id,org_id,release_id,target_id,state) VALUES (?,?,?,?,'QUEUED')",
                UUID.randomUUID(), org, releaseId, checkedUuid(target.text("id")))
            target.with("state" to JsonPrimitive("QUEUED"), "note" to JsonPrimitive("Queued for the deployment worker."), "updatedAt" to JsonPrimitive(now()))
        }
    }
    val changed = release.with("targets" to JsonArray(updated), "operationId" to JsonPrimitive(op), "submittedBy" to JsonPrimitive(actor.subject),
        "submittedViaMobile" to null, "submittedViaClient" to actor.grantId.takeUnless { it.startsWith("web:") }?.let(::JsonPrimitive))
    db.saveWorkspace(workspace.replaceItem("releases", changed))
    db.audit(workspace, actor.name, "release.queued", releaseId.toString())
    val result = DeploymentOperation(op, releaseId.toString(), "QUEUED")
    db.execute("INSERT INTO idempotency (org_id,actor,operation,key,request_hash,response) VALUES (?,?,?,?,?,?::jsonb)",
        org, actor.grantId, operation, key, requestHash, codec.encodeToString(result))
    return result
}
internal fun validateKey(key: String) =
    demand(Regex("^[a-zA-Z0-9._:-]{1,100}$").matches(key), 400, "IDEMPOTENCY_REQUIRED", "Supply a valid Idempotency-Key.")
