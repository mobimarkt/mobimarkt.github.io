package com.mobimarkt.backend

import java.net.URI
import java.sql.Connection
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class ProjectEdit(val name: String, val android: String = "", val ios: String = "", val locale: String = "en-US")
@Serializable internal data class WebListingEdit(
    val locale: String, val fields: Map<String, String>? = null, val store: String? = null,
    val overrides: Map<String, String?>? = null, val remove: Boolean = false
)
@Serializable internal data class StoreMapping(val store: String, val appId: String, val mode: String = "MAP")
@Serializable internal data class MediaAssignment(
    val assetId: String, val locale: String, val slot: String, val store: String, val order: Int, val remove: Boolean = false,
    val projectId: String? = null
)

private val limits = mapOf("title" to 400, "summary" to 2000, "description" to 16000, "subtitle" to 2000, "keywords" to 1000,
    "notes" to 8000, "support" to 2000, "privacy" to 2000)
private val identifiers = Regex("^(?:[A-Za-z][A-Za-z0-9_-]*(?:\\.[A-Za-z0-9_-]+)+)?$")
private val slots = setOf("PHONE_SCREENSHOT", "TABLET_SCREENSHOT", "APP_ICON", "FEATURE_GRAPHIC")
private val stores = mapOf(
    "GOOGLE_PLAY" to "https://play.google.com/console",
    "APPLE_APP_STORE" to "https://appstoreconnect.apple.com/",
    "SAMSUNG_GALAXY" to "https://seller.samsungapps.com/",
    "HUAWEI_APPGALLERY" to "https://developer.huawei.com/consumer/en/service/josp/agc/index.html",
    "XIAOMI_GETAPPS" to "https://dev.mi.com/distribute/",
    "OPPO_APP_MARKET" to "https://open.oppomobile.com/",
    "VIVO_APP_STORE" to "https://developer.vivo.com/",
    "HONOR_APP_MARKET" to "https://developer.honor.com/cn/"
)

internal class WebProjects(private val pg: Pg, private val settings: Settings) {
    private fun <T> edit(slug: String, rawCookie: String?, bearer: String?, id: UUID?,
        block: (Connection, JsonObject, Member) -> T): T = pg.transaction { db ->
        val workspace = db.workspace(slug, lock = true)
        val member = if (bearer.isNullOrEmpty()) {
            val browser = db.browser(rawCookie, settings)
            workspace.member(browser.subject, browser.demo, "web:" + browser.subject, browser.name)
        } else {
            val key = bearer.removePrefix("Bearer ")
            val token = workspace.arr("apiClients").find {
                it.text("hash") == digest(key) && java.time.Instant.parse(it.text("expiresAt")).isAfter(java.time.Instant.now())
            } ?: throw Problem(401, "UNAUTHENTICATED", "Use a valid workspace API credential.")
            val scopes = (token["scopes"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
            demand(id != null && token.text("projectId") == id.toString() && "draft" in scopes, 403, "SCOPE_DENIED", "The credential cannot edit this project.")
            workspace.member(token.text("by"), workspace.flag("demo"), token.text("id"), "API · " + token.text("label"))
        }
        demand(!member.demo || settings.demo, 401, "DEMO_DISABLED", "Demo access is disabled.")
        demand("metadata" in member.scopes, 403, "FORBIDDEN", "This workspace role cannot manage projects.")
        db.limits("ktor-projects:${member.grantId}", 120, 60)
        block(db, workspace, member)
    }

    fun create(slug: String, cookie: String?, bearer: String?, input: ProjectEdit) = edit(slug, cookie, bearer, null) { db, org, actor ->
        val id = UUID.randomUUID().toString()
        val values = projectFields(input)
        val project = values.with("id" to JsonPrimitive(id), "revision" to JsonPrimitive(1), "listing" to buildJsonObject {
            put(values.text("locale"), emptyListing())
        }, "overrides" to JsonObject(emptyMap()), "storeApps" to JsonObject(emptyMap()))
        db.saveWorkspace(org.with("projects" to JsonArray(listOf(project) + org.arr("projects"))))
        db.audit(org, actor.name, "project.created", id)
        project
    }

    fun update(slug: String, cookie: String?, bearer: String?, id: UUID, revision: Int, input: ProjectEdit) =
        changeProject(slug, cookie, bearer, id, revision, "project.updated") { project, _ ->
            val updated = projectFields(input)
            val picked = updated.text("locale")
            val current = project.obj("listing")
            val listings = if (current[picked] == null) current.with(picked to emptyListing()) else current
            JsonObject(project + updated).with("listing" to listings)
        }

    fun listing(slug: String, cookie: String?, bearer: String?, id: UUID, revision: Int, input: WebListingEdit) =
        changeProject(slug, cookie, bearer, id, revision, "listing.updated") { project, _ ->
            val locale = languageTag(input.locale)
            if (input.store != null) {
                demand(input.store in stores && input.remove.not(), 422, "INVALID_STORE", "Select an available store.")
                val overrides = input.overrides.orEmpty()
                validateListing(overrides)
                val values = JsonObject(overrides.mapValues { (_, value) -> if (value == null) JsonNull else JsonPrimitive(value) })
                project.with("overrides" to project.obj("overrides").with(input.store + "/" + locale to values))
            } else if (input.remove) {
                demand(locale != project.text("locale"), 422, "DEFAULT_LOCALE_REQUIRED", "Choose another default locale before removing this locale.")
                project.with("listing" to project.obj("listing").with(locale to null),
                    "overrides" to JsonObject(project.obj("overrides").filterKeys { !it.endsWith("/$locale") }))
            } else {
                val fields = input.fields.orEmpty()
                validateListing(fields)
                val values = JsonObject(emptyListing() + fields.mapValues { JsonPrimitive(it.value) })
                project.with("listing" to project.obj("listing").with(locale to values))
            }
        }

    fun mapping(slug: String, cookie: String?, bearer: String?, id: UUID, revision: Int, input: StoreMapping): JsonObject {
        val portal = stores[input.store] ?: throw Problem(422, "INVALID_STORE", "Select an available store.")
        demand(input.mode in setOf("MAP", "CREATE"), 422, "INVALID_MAPPING_MODE", "Select mapping or creation.")
        val appId = input.appId.trim()
        demand(appId.length <= 250 && appId.none(Char::isISOControl), 422, "INVALID_APP_ID", "Enter a valid provider app ID.")
        if (input.mode == "CREATE") return edit(slug, cookie, bearer, id) { _, org, _ ->
            val project = org.find("projects", id)
            requireRevision(project, revision)
            val steps = when (input.store) {
                "GOOGLE_PLAY" -> listOf(
                    "Select Create app in Play Console and enter the Android package shown here.",
                    "Complete the Play Console declarations and save the app record.",
                    "Enter the registered package name as the provider app ID."
                )
                "APPLE_APP_STORE" -> listOf(
                    "Select New App in App Store Connect and choose the registered iOS bundle ID shown here.",
                    "Create the app record and enter its numeric Apple ID as the provider app ID."
                )
                else -> listOf(manualSteps(input.store),
                    "Check eligibility, supported test channels and countries for this account in the official console.")
            }
            buildJsonObject { put("manual", buildJsonObject {
                put("reason", "Create the app in the official developer console, then map its ID."); put("console", portal)
                if (steps.isNotEmpty()) {
                    put("identifier", project.text(if (input.store == "APPLE_APP_STORE") "ios" else "android"))
                    put("steps", JsonArray(steps.map(::JsonPrimitive)))
                }
            }) }
        }
        return changeProject(slug, cookie, bearer, id, revision, "store.mapping_updated") { project, org ->
            if (appId.isNotEmpty()) {
                val field = if (input.store == "APPLE_APP_STORE") "ios" else "android"
                val identifier = project.text(field)
                val listed = org.obj("inventory").obj(input.store).arr("apps").find { it.text("id") == appId }
                demand(identifier.isNotEmpty() && (input.store != "GOOGLE_PLAY" || appId == identifier) &&
                    (input.store != "APPLE_APP_STORE" || appId.matches(Regex("[0-9]+"))) &&
                    (input.store != "SAMSUNG_GALAXY" || appId.matches(Regex("[0-9]{12}"))) &&
                    (listed == null || listed.text("identifier").isEmpty() || listed.text("identifier") == identifier) &&
                    org.arr("projects").none { it.text("id") != id.toString() && it.obj("storeApps").text(input.store) == appId },
                    422, "MAPPING", "Check the package or bundle, provider app ID and existing mappings.")
            }
            project.with("storeApps" to project.obj("storeApps").with(input.store to appId.takeIf(String::isNotEmpty)?.let(::JsonPrimitive)))
        }
    }

    fun assign(slug: String, cookie: String?, bearer: String?, id: UUID, revision: Int, input: MediaAssignment) =
        edit(slug, cookie, bearer, id) { db, org, actor ->
            val project = org.find("projects", id)
            requireRevision(project, revision)
            val assetId = checkedUuid(input.assetId).toString()
            val lang = languageTag(input.locale)
            demand(input.slot in slots && (input.store.isEmpty() || input.store in stores) && input.order in 0..999 &&
                (input.projectId == null || input.projectId == id.toString()),
                422, "INVALID_ASSIGNMENT", "Select a valid media slot, target and sort order.")
            demand(org.arr("files").any { it.text("id") == assetId && it.text("projectId") == id.toString() && it.text("kind") == "asset" },
                404, "NOT_FOUND", "Image asset was not found.")
            val retained = org.arr("assignments").filterNot { row ->
                row.text("assetId") == assetId && row.text("locale") == lang && row.text("slot") == input.slot &&
                    row.text("store") == input.store && row.text("projectId") == id.toString()
            }
            val entry = buildJsonObject {
                put("assetId", assetId); put("locale", lang); put("slot", input.slot); put("store", input.store)
                put("order", input.order); put("projectId", id.toString())
            }
            val changed = project.with("revision" to JsonPrimitive(revision + 1))
            val next = org.replaceItem("projects", changed).with("assignments" to JsonArray(if (input.remove) retained else retained + entry))
            db.saveWorkspace(next)
            db.audit(org, actor.name, "media.assignment_updated", assetId)
            changed
        }

    private fun changeProject(slug: String, cookie: String?, bearer: String?, id: UUID, revision: Int, operation: String,
        update: (JsonObject, JsonObject) -> JsonObject) = edit(slug, cookie, bearer, id) { db, org, actor ->
        val current = org.find("projects", id)
        requireRevision(current, revision)
        val changed = update(current, org).with("revision" to JsonPrimitive(revision + 1))
        db.saveWorkspace(org.replaceItem("projects", changed))
        db.audit(org, actor.name, operation, id.toString())
        changed
    }
}

private fun projectFields(input: ProjectEdit): JsonObject {
    val name = input.name.trim()
    val android = input.android.trim()
    val ios = input.ios.trim()
    demand(name.length in 1..100 && name.none(Char::isISOControl) && android.length <= 255 && ios.length <= 255 &&
        identifiers.matches(android) && identifiers.matches(ios) && (android.isNotEmpty() || ios.isNotEmpty()),
        422, "INVALID_PROJECT", "Enter a project name and at least one valid application identifier.")
    return buildJsonObject {
        put("name", name); put("android", android); put("ios", ios); put("locale", languageTag(input.locale))
    }
}

private fun languageTag(value: String): String {
    if (value.length !in 2..45) throw Problem(422, "INVALID_LOCALE", "Enter a valid language tag.")
    return try {
        Locale.Builder().setLanguageTag(value).build().toLanguageTag()
    } catch (_: IllegalArgumentException) {
        throw Problem(422, "INVALID_LOCALE", "Enter a valid language tag.")
    }
}

private fun emptyListing() = JsonObject(limits.keys.associateWith { JsonPrimitive("") })
private fun validateListing(fields: Map<String, String?>) {
    demand(fields.all { (key, value) -> limits[key]?.let { (value?.length ?: 0) <= it } == true },
        422, "INVALID_LISTING", "A listing field is unsupported or exceeds its allowed size.")
    for (url in listOfNotNull(fields["support"], fields["privacy"]).filter(String::isNotEmpty)) {
        val parsed = runCatching { URI(url) }.getOrNull()
        demand(parsed?.scheme == "https" && parsed.host != null && parsed.userInfo == null,
            422, "INVALID_LINK", "Listing support and privacy links must be HTTPS URLs.")
    }
}
