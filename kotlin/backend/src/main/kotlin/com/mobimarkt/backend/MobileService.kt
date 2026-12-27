package com.mobimarkt.backend

import com.mobimarkt.contracts.*
import java.sql.Connection
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.*

private const val mobileSeconds = 8 * 60 * 60
private val proofPattern = Regex("^[A-Za-z0-9_-]{43}$")
private val mobileTokenPattern = Regex("^mb_[A-Za-z0-9_-]{43}$")
private const val alphabet = "BCDFGHJKLMNPQRSTVWXYZ23456789"
private val browserScopes = mapOf(
    "OWNER" to setOf("read", "metadata", "submit"),
    "ADMIN" to setOf("read", "metadata"),
    "DEVELOPER" to setOf("read", "metadata"),
    "RELEASE_MANAGER" to setOf("read", "submit"),
    "VIEWER" to setOf("read"),
    "AUDITOR" to setOf("read")
)

internal data class Member(val subject: String, val name: String, val demo: Boolean, val role: String, val grantId: String, val scopes: Set<String>)
private data class PairState(val deviceName: String, val expires: Instant, val nextPoll: Instant, val subject: String?, val org: UUID?)

internal class MobileService(private val pg: Pg, private val settings: Settings) {
    fun start(peer: String, input: PairStart): PairDevice = pg.transaction { db ->
        val description = input.deviceName.trim()
        demand(description.length in 1..80 && description.none(Char::isISOControl), 422, "INVALID_DEVICE_NAME", "Enter a valid device label.")
        db.limits("mobile-pair-start:$peer", 16, 60)
        val proof = opaque()
        val userCode = buildString {
            repeat(8) { append(alphabet[entropy.nextInt(alphabet.length)]) }
        }
        db.execute("DELETE FROM mobile_pairs WHERE expires<now()-interval '1 hour'")
        db.execute(
            "INSERT INTO mobile_pairs (proof_hash,code_hash,device_name,expires) VALUES (?,?,?,now()+interval '10 minutes')",
            digest(proof), digest(userCode), description
        )
        PairDevice(proof, userCode.take(4) + "-" + userCode.drop(4), settings.origin + "/mobile/connect", 600, 4)
    }

    fun confirm(cookie: String?, peer: String, input: PairConfirm) {
        val browser = pg.transaction { db -> db.browser(cookie, settings) }
        pg.transaction { db -> db.limits("mobile-pair-confirm:$peer:${browser.subject}", 12, 300) }
        pg.transaction { db ->
            val workspace = db.workspace(checkedUuid(input.workspaceId).toString())
            val member = workspace.member(browser.subject, browser.demo, "browser", browser.name)
            val normalized = input.userCode.uppercase().filterNot { it == '-' || it == ' ' }
            demand(normalized.length == 8 && normalized.all { it in alphabet }, 422, "INVALID_CODE", "Enter the eight-character code displayed in the app.")
            val updated = db.execute(
                """UPDATE mobile_pairs SET org_id=?,subject=?,confirmed_at=now()
                   WHERE code_hash=? AND expires>now() AND confirmed_at IS NULL""",
                checkedUuid(workspace.text("id")), browser.subject, digest(normalized)
            )
            demand(updated == 1, 404, "PAIR_EXPIRED", "The code is unavailable or has expired.")
            db.audit(workspace, member.name, "mobile.pair_confirmed", "mobile")
        }
    }

    fun poll(peer: String, input: PairPoll): MobileSessionToken {
        demand(proofPattern.matches(input.deviceCode), 400, "INVALID_PAIR", "The pairing request is invalid.")
        val outcome = pg.transaction { db ->
            db.limits("mobile-pair-poll:$peer", 150, 60)
            val proof = digest(input.deviceCode)
            val pair = db.query(
                "SELECT device_name,expires,next_poll,subject,org_id FROM mobile_pairs WHERE proof_hash=? FOR UPDATE", proof
            ) {
                PairState(it.getString("device_name"), it.instant("expires"), it.instant("next_poll"),
                    it.getString("subject"), it.getObject("org_id", UUID::class.java))
            }.firstOrNull()
            val instant = Instant.now()
            when {
                pair == null || pair.expires <= instant -> Problem(400, "PAIR_EXPIRED", "Start a new connection on this device.")
                pair.nextPoll > instant -> Problem(429, "SLOW_DOWN", "Wait before polling for approval.")
                pair.subject == null || pair.org == null -> {
                    db.execute("UPDATE mobile_pairs SET next_poll=now()+interval '4 seconds' WHERE proof_hash=?", proof)
                    Problem(428, "APPROVAL_PENDING", "Finish approving this device in your browser.")
                }
                else -> {
                    val workspace = db.workspace(pair.org.toString())
                    val member = workspace.member(pair.subject, workspace.flag("demo"), "new", "")
                    demand(!member.demo || settings.demo, 401, "DEMO_DISABLED", "Demo access is disabled.")
                    val raw = "mb_" + opaque()
                    val grantId = UUID.randomUUID()
                    db.execute(
                        """INSERT INTO mobile_grants (id,token_hash,org_id,subject,device_name,expires)
                           VALUES (?,?,?,?,?,now()+(? * interval '1 second'))""",
                        grantId, digest(raw), pair.org, member.subject, pair.deviceName, mobileSeconds
                    )
                    db.execute("DELETE FROM mobile_pairs WHERE proof_hash=?", proof)
                    db.audit(workspace, member.name, "mobile.session_issued", grantId.toString())
                    MobileSessionToken(raw, mobileSeconds)
                }
            }
        }
        if (outcome is Problem) throw outcome
        return outcome as MobileSessionToken
    }

    fun <T> withGrant(token: String?, scope: String, lock: Boolean = false,
        use: (Connection, JsonObject, Member) -> T): T = pg.transaction { db ->
        demand(token != null && mobileTokenPattern.matches(token), 401, "MOBILE_SESSION_REQUIRED", "Connect this device to a workspace first.")
        val row = db.query(
            "SELECT org_id,subject,id FROM mobile_grants WHERE token_hash=? AND expires>now() AND revoked_at IS NULL",
            digest(token!!)
        ) { Triple(it.getString("org_id"), it.getString("subject"), it.getString("id")) }.firstOrNull()
            ?: throw Problem(401, "MOBILE_SESSION_EXPIRED", "Connect this device again.")
        val workspace = db.workspace(row.first, lock)
        if (lock) {
            val active = db.query("SELECT 1 FROM mobile_grants WHERE id=? AND expires>now() AND revoked_at IS NULL FOR UPDATE", checkedUuid(row.third)) { true }
            demand(active.isNotEmpty(), 401, "MOBILE_SESSION_EXPIRED", "Connect this device again.")
        }
        val member = workspace.member(row.second, workspace.flag("demo"), row.third, "")
        val actor = member.copy(scopes = member.scopes.intersect(setOf("read", "metadata")))
        demand(!actor.demo || settings.demo, 401, "DEMO_DISABLED", "Demo access is disabled.")
        demand(scope in actor.scopes, 403, "FORBIDDEN", "Your workspace role cannot perform this action.")
        db.limits("mobile-grant:${actor.grantId}", 240, 60)
        use(db, workspace, actor)
    }

    fun revoke(token: String?) = withGrant(token, "read", lock = true) { db, workspace, member ->
        db.execute("UPDATE mobile_grants SET revoked_at=now() WHERE id=?", checkedUuid(member.grantId))
        db.audit(workspace, member.name, "mobile.session_revoked", member.grantId)
    }

    fun devices(cookie: String?, workspaceId: UUID): List<MobileDevice> = pg.transaction { db ->
        val browser = db.browser(cookie, settings)
        val workspace = db.workspace(workspaceId.toString())
        workspace.member(browser.subject, browser.demo, "browser", browser.name)
        db.query("SELECT id,device_name,expires FROM mobile_grants WHERE org_id=? AND subject=? AND expires>now() AND revoked_at IS NULL ORDER BY expires DESC LIMIT 50",
            workspaceId, browser.subject) { MobileDevice(it.getString("id"), it.getString("device_name"), it.instant("expires").toString()) }
    }

    fun revokeDevice(cookie: String?, workspaceId: UUID, deviceId: UUID) {
        pg.transaction { db ->
            val browser = db.browser(cookie, settings)
            val workspace = db.workspace(workspaceId.toString(), lock = true)
            val member = workspace.member(browser.subject, browser.demo, "browser", browser.name)
            val count = db.execute("UPDATE mobile_grants SET revoked_at=now() WHERE id=? AND org_id=? AND subject=? AND revoked_at IS NULL",
                deviceId, workspaceId, browser.subject)
            demand(count == 1, 404, "NOT_FOUND", "The mobile device was not found.")
            db.audit(workspace, member.name, "mobile.session_revoked", deviceId.toString())
        }
    }

    fun profile(token: String?) = withGrant(token, "read") { _, workspace, actor ->
        MobileProfile(workspace.text("id"), workspace.text("name"), actor.name, actor.role, actor.demo, actor.scopes.sorted())
    }

    fun projects(token: String?) = withGrant(token, "read") { _, workspace, _ ->
        workspace.arr("projects").take(250).map {
            MobileProject(it.text("id"), it.text("name"), it.text("android"), it.text("ios"), it.text("locale"),
                it.obj("listing").keys.sorted(), it.number("revision"), it.obj("storeApps").size)
        }
    }

    fun releases(token: String?) = withGrant(token, "read") { _, workspace, _ ->
        workspace.arr("releases").take(100).map { workspace.publicRelease(it) }
    }

    fun release(token: String?, releaseId: UUID) = withGrant(token, "read") { _, workspace, _ ->
        workspace.publicRelease(workspace.find("releases", releaseId))
    }

    fun listing(token: String?, projectId: UUID, locale: String) = withGrant(token, "read") { _, workspace, _ ->
        workspace.find("projects", projectId).mobileListing(locale)
    }

    fun editListing(token: String?, projectId: UUID, locale: String, revision: Int, edit: ListingEdit) =
        withGrant(token, "metadata", lock = true) { db, workspace, actor ->
            val project = workspace.find("projects", projectId)
            requireRevision(project, revision)
            val current = project.mobileListing(locale)
            val title = edit.title?.trim() ?: current.title
            demand(edit.title == null || title.isNotEmpty() && title.length <= 400 && title.none(Char::isISOControl),
                422, "INVALID_TITLE", "Enter an app name of up to 400 characters.")
            val summary = edit.summary ?: current.summary
            val description = edit.description ?: current.description
            val notes = edit.notes ?: current.notes
            demand(edit.title != null || edit.summary != null || edit.description != null || edit.notes != null, 422, "EMPTY_UPDATE", "Enter a permitted listing change.")
            demand(summary.length <= 2000 && description.length <= 16000 && notes.length <= 8000,
                422, "FIELD_LIMIT", "The proposed listing text is too long.")
            val listings = project.obj("listing")
            val listing = listings.obj(locale).with("title" to JsonPrimitive(title), "summary" to JsonPrimitive(summary), "description" to JsonPrimitive(description), "notes" to JsonPrimitive(notes))
            val changed = project.with("listing" to listings.with(locale to listing), "revision" to JsonPrimitive(revision + 1))
            db.saveWorkspace(workspace.replaceItem("projects", changed))
            db.audit(workspace, actor.name, "listing.mobile_updated", projectId.toString())
            changed.mobileListing(locale)
        }

    fun editReleaseNotes(token: String?, releaseId: UUID, revision: Int, edit: ReleaseNotesEdit) =
        withGrant(token, "metadata", lock = true) { db, workspace, actor ->
            val release = workspace.find("releases", releaseId)
            requireRevision(release, revision)
            demand(release.value("operationId") == null, 409, "RELEASE_LOCKED", "This release already has an execution operation.")
            demand(edit.notes.length <= 8000, 422, "FIELD_LIMIT", "Release notes are too long.")
            val targets = release.arr("targets").map { it.with("state" to JsonPrimitive("DRAFT"), "note" to JsonPrimitive(""), "updatedAt" to JsonPrimitive(now())) }
            val changed = release.with("notes" to JsonPrimitive(edit.notes), "revision" to JsonPrimitive(revision + 1),
                "plan" to null, "targets" to JsonArray(targets))
            val updated = workspace.replaceItem("releases", changed)
            db.saveWorkspace(updated)
            db.audit(workspace, actor.name, "release.mobile_notes_updated", releaseId.toString())
            updated.publicRelease(changed)
        }

}

internal fun JsonObject.member(subject: String, demo: Boolean, grantId: String, displayName: String): Member {
    val row = arr("members").find { it.text("subject") == subject }
    val role = row?.text("role").orEmpty()
    val scopes = browserScopes[role].orEmpty()
    demand(row != null && flag("demo") == demo && scopes.isNotEmpty(), 404, "NOT_FOUND", "Workspace was not found.")
    return Member(subject, displayName.ifEmpty { row!!.text("name") }, demo, role, grantId, scopes)
}

internal fun JsonObject.find(key: String, id: UUID): JsonObject = arr(key).find { it.text("id") == id.toString() }
    ?: throw Problem(404, "NOT_FOUND", "The requested record was not found in this workspace.")
internal fun JsonObject.replaceItem(key: String, item: JsonObject) =
    with(key to JsonArray(arr(key).map { if (it.text("id") == item.text("id")) item else it }))
internal fun requireRevision(record: JsonObject, revision: Int) =
    demand(record.number("revision") == revision, 409, "STALE_REVISION", "Refresh before saving to the latest revision.")

private fun JsonObject.mobileListing(locale: String): MobileListing {
    val fields = obj("listing")[locale] as? JsonObject ?: throw Problem(404, "LOCALE_NOT_FOUND", "Select an existing listing locale.")
    return MobileListing(locale, fields.text("title"), fields.text("summary"), fields.text("description"), fields.text("notes"), number("revision"))
}

private fun targetModel(target: JsonObject) =
    MobileTarget(target.text("id"), target.text("store"), target.text("state"), target.text("note"), target.text("updatedAt"), target.text("track"))

internal fun JsonObject.publicRelease(release: JsonObject): MobileRelease {
    val project = find("projects", checkedUuid(release.text("projectId")))
    val targets = release.arr("targets")
    val plan = release["plan"] as? JsonObject
    val approved = if (plan != null && release.value("operationId") == null && plan.value("hash") == plan.obj("approval").value("hash") &&
        Instant.parse(plan.text("expiresAt")).isAfter(Instant.now()) &&
        plan.text("snapshotHash") == snapshotHash(this, release)) {
        MobilePlan(plan.text("id"), plan.text("hash"), plan.obj("approval").text("by"), plan.text("expiresAt"),
            targets.filter { it.text("state") == "APPROVED" }.map(::targetModel))
    } else null
    return MobileRelease(release.text("id"), project.text("id"), project.text("name"), release.text("version"), release.text("notes"),
        release.text("createdAt"), release.number("revision"), targets.map(::targetModel), approved, release.value("operationId"))
}

internal fun snapshotHash(workspace: JsonObject, release: JsonObject): String {
    val projectId = release.text("projectId")
    val project = workspace.find("projects", checkedUuid(projectId))
    fun JsonObject.copyKeys(vararg keys: String) = JsonObject(filterKeys { it in keys })
    val payload = buildJsonObject {
        put("version", release.text("version")); put("notes", release.text("notes")); put("sourceCommit", release.text("sourceCommit"))
        put("revision", release.number("revision")); put("approvalPolicy", workspace.flag("separateApproval"))
        put("policyVersion", 2); put("demo", workspace.flag("demo"))
        put("project", project.copyKeys("id", "revision", "android", "ios", "locale", "listing", "overrides"))
        put("media", JsonArray(workspace.arr("assignments").filter { it.text("projectId") == projectId }.map { assignment ->
            assignment.with("sha256" to workspace.arr("files").find { it.text("id") == assignment.text("assetId") }?.get("sha256"))
        }))
        put("targets", JsonArray(release.arr("targets").sortedBy { it.text("store") }.map { target ->
            target.copyKeys("store", "id", "buildId", "track", "destination").with(
                "build" to workspace.arr("files").find { it.text("id") == target.text("buildId") },
                "appId" to project.obj("storeApps")[target.text("store")],
                "connection" to workspace.arr("connections").find { it.text("store") == target.text("store") }
            )
        }))
    }
    return "sha256:" + digest(canonical(payload))
}
