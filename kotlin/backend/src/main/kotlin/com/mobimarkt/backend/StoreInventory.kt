package com.mobimarkt.backend

import com.mobimarkt.contracts.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.net.URI
import java.net.http.HttpRequest
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.UUID

@Serializable internal data class StoreApp(val id:String, val name:String, val identifier:String,
    val state:String = "UNKNOWN", val channels:Map<String,String> = emptyMap())

@Serializable internal data class StoreImport(val apps:List<StoreApp>)
@Serializable internal data class InventorySelection(val store:String, val id:String, val identifier:String = "")

private val packagePattern = Regex("""[A-Za-z][A-Za-z0-9_-]*(\.[A-Za-z0-9_-]+)+""")

private fun storeById(id: String) = StoreCatalog.find { it.id == id }
    ?: throw Problem(422, "STORE", "Select an available store.")

internal fun validateApps(store:String, apps:List<StoreApp>) {
    val channels = storeById(store).releaseChannels()
    demand(apps.size <= 5000 && apps.distinctBy { it.id }.size == apps.size,422,"APP_COUNT","Check app count and duplicate IDs.")
    for (app in apps) {
        demand(app.id.matches(Regex("[A-Za-z0-9._:-]{1,250}")) && app.name.isNotBlank() &&
            app.name.length <= 100 && app.name.none(Char::isISOControl) && app.identifier.length <= 255 &&
            (packagePattern.matches(app.identifier) || (store == "SAMSUNG_GALAXY" && app.identifier.isEmpty())) &&
            (store != "GOOGLE_PLAY" || app.id == app.identifier) &&
            app.state in setOf("LIVE","UNPUBLISHED","REVIEW","REMOVED","DRAFT","UNKNOWN") &&
            app.channels.all { (channel,build) -> channel in channels && build.length <= 80 && build.none(Char::isISOControl) },
            422,"APP_RECORD","Check the name, package, store ID, status and channels.")
    }
}

// Access tokens are short-lived and provisioned per workspace by an authorized server-side broker.
internal class StoreReader(private val root: Path? = System.getenv("MOBIMARKT_STORE_TOKEN_DIR")?.takeIf(String::isNotBlank)?.let(Path::of),
    private val send: (HttpRequest) -> Pair<Int,String> = { boundedResponse(it, 4 * 1024 * 1024) }) {
    private fun file(org: UUID, key: String): Path? = root?.resolve(org.toString())?.resolve("$key.token")
        ?.takeIf { Files.isRegularFile(it) }

    fun configured(org: UUID, store: String) = when (store) {
        "GOOGLE_PLAY", "APPLE_APP_STORE" -> file(org,store) != null
        "SAMSUNG_GALAXY" -> file(org,store) != null && file(org,"SAMSUNG_SERVICE_ACCOUNT") != null
        else -> false
    }

    fun playTracksConfigured(org: UUID) = file(org,"GOOGLE_PLAY_PUBLISHER") != null

    private fun credential(org: UUID, key: String): String {
        val path = file(org,key) ?: throw Problem(409,"NOT_CONFIGURED","The read-only store connection is not configured.")
        val token = Files.readString(path).trim()
        demand(token.length in 1..16384 && token.all { it.code in 33..126 },503,"TOKEN","Check the store credential on the server.")
        return token
    }

    private fun fetch(url: String, token: String, account: String? = null): JsonElement {
        val builder = HttpRequest.newBuilder(URI(url)).header("Authorization","Bearer $token")
            .timeout(Duration.ofSeconds(15))
        if (account != null) builder.header("service-account-id",account)
        val (status,raw) = send(builder.GET().build())
        demand(status == 200,502,"STORE_READ","The store could not return data. Check access and token expiry.")
        return codec.parseToJsonElement(raw)
    }

    fun playTracks(org: UUID, pkg: String, closed: String): JsonObject {
        demand(packagePattern.matches(pkg) && pkg.length <= 250 && (closed.isEmpty() ||
            (closed.matches(Regex("[A-Za-z0-9_-]{1,80}")) && closed !in setOf("beta","production","qa"))),
            422,"TRACK_NAME","Check the closed testing track identifier.")
        val token = credential(org, "GOOGLE_PLAY_PUBLISHER")
        val tracks = linkedMapOf("production" to "production", "internal" to "qa", "open" to "beta")
        if (closed.isNotEmpty()) tracks["closed"] = closed
        val summaries = buildJsonObject {
            for ((channel,track) in tracks) {
                val url = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/$pkg/tracks/$track/releases"
                val result = try { fetch(url,token).jsonObject } catch (error: Problem) {
                    if (channel == "production") throw error
                    continue
                }
                demand(result["releases"] is JsonArray || result.isEmpty(),502,"STORE_READ","Unexpected release response.")
                val releases = result.arr("releases")
                val phases = releases.map { it.text("releaseLifecycleState").removePrefix("RELEASE_LIFECYCLE_STATE_") }
                val state = when {
                    "PUBLISHED" in phases -> "LIVE"
                    "IN_REVIEW" in phases -> "REVIEW"
                    "DRAFT" in phases -> "DRAFT"
                    phases.any { it in setOf("NOT_SENT_FOR_REVIEW","NOT_APPROVED","APPROVED_NOT_PUBLISHED") } -> "UNPUBLISHED"
                    else -> "UNKNOWN"
                }
                val codes = releases.flatMap { it.arr("activeArtifacts") }.mapNotNull { it.text("versionCode").toLongOrNull() }
                put(channel,buildJsonObject {
                    put("track",track)
                    put("state",state)
                    put("versionCodes",JsonArray(codes.distinct().sortedDescending().map(::JsonPrimitive)))
                    put("count",releases.size)
                })
            }
        }
        return buildJsonObject { put("updatedAt",now()); put("tracks",summaries) }
    }

    fun read(org:UUID, store:String):List<StoreApp> {
        demand(configured(org,store),409,"NOT_CONFIGURED","The read-only store connection is not configured.")
        val token = credential(org,store)
        if (store == "SAMSUNG_GALAXY") {
            val result = fetch("https://devapi.samsungapps.com/seller/contentList",token,credential(org,"SAMSUNG_SERVICE_ACCOUNT"))
            demand(result is JsonArray,502,"STORE_READ","Unexpected Galaxy Store response.")
            val items = result.jsonArray.map { it.jsonObject }
            // An app on sale can also have a pending update with the same content ID.
            val apps = items.groupBy { it.text("contentId") }.map { (id,versions) ->
                val states = versions.map { it.text("contentStatus") }
                val state = when {
                    "FOR_SALE" in states -> "LIVE"
                    "UNDER_CONTENT_REVIEW" in states -> "REVIEW"
                    states.all { it == "REGISTERING" } -> "DRAFT"
                    else -> "UNKNOWN"
                }
                StoreApp(id,versions.first().text("contentName"),"",state)
            }
            validateApps(store,apps)
            return apps
        }
        val google = store == "GOOGLE_PLAY"
        val endpoint = if (google) "https://playdeveloperreporting.googleapis.com/v1beta1/apps:search"
            else "https://api.appstoreconnect.apple.com/v1/apps"
        val apps = mutableListOf<StoreApp>()
        var next = if (google) "$endpoint?pageSize=200"
            else "$endpoint?limit=100&include=appStoreVersions&fields%5Bapps%5D=name,bundleId,appStoreVersions&fields%5BappStoreVersions%5D=platform,appStoreState"
        val seen = mutableSetOf<String>()
        while (next.isNotEmpty()) {
            // Do not forward credentials to hosts or paths supplied by a response.
            demand(next.startsWith("$endpoint?") && seen.size < 100 && seen.add(next),
                502,"PAGINATION","The store returned an unexpected page link.")
            val result = fetch(next,token).jsonObject
            if (google) {
                // Reporting exposes app identity, not publication or release-track state.
                demand(result["apps"] is JsonArray || result.isEmpty(),502,"STORE_READ","Unexpected Play response.")
                apps += result.arr("apps").map {
                    val pkg = it.text("packageName")
                    StoreApp(pkg, it.text("displayName").ifBlank { pkg }, pkg)
                }
                next = result.text("nextPageToken").takeIf(String::isNotEmpty)?.let {
                    "$endpoint?pageSize=200&" + form(mapOf("pageToken" to it))
                }.orEmpty()
            } else {
                demand(result["data"] is JsonArray,502,"STORE_READ","Unexpected App Store response.")
                val versions = result.arr("included").filter { it.text("type") == "appStoreVersions" }
                    .associate { it.text("id") to it.obj("attributes") }
                apps += result.arr("data").map { app ->
                    val info = app.obj("attributes")
                    val states = app.obj("relationships").obj("appStoreVersions").arr("data")
                        .mapNotNull { versions[it.text("id")] }.filter { it.text("platform") == "IOS" }
                        .map { it.text("appStoreState") }
                    val state = when {
                        states.any { it == "READY_FOR_SALE" || it == "READY_FOR_DISTRIBUTION" } -> "LIVE"
                        states.any { it in setOf("WAITING_FOR_REVIEW","IN_REVIEW") } -> "REVIEW"
                        states.isNotEmpty() && states.all { it in setOf("REMOVED_FROM_SALE","DEVELOPER_REMOVED_FROM_SALE") } -> "REMOVED"
                        states.isNotEmpty() && states.all { it == "PREPARE_FOR_SUBMISSION" } -> "DRAFT"
                        else -> "UNKNOWN"
                    }
                    StoreApp(app.text("id"),info.text("name"),info.text("bundleId"),state)
                }
                next = result.obj("links").text("next")
            }
            demand(apps.size <= 5000,502,"STORE_LIMIT","Too many apps for a single import.")
        }
        validateApps(store,apps)
        return apps
    }
}

private fun JsonObject.connectionVersion(store:String) = arr("connections").find { it.text("store") == store }?.text("updatedAt")
    ?: throw Problem(409,"NO_ACCOUNT","Save an account reference first.")

internal fun ConsoleData.importInventory(cookie:String?, slug:String, store:String, input:StoreImport?,
    reader:StoreReader = StoreReader()):JsonObject {
    storeById(store)
    val (org,connection,previous) = access(cookie,slug) { db,ws,member ->
        demand(member.role in setOf("OWNER","ADMIN") && (input != null || !member.demo),
            403,"FORBIDDEN","A workspace administrator is required.")
        db.limits("inventory:" + member.grantId, 30, 60)
        Triple(checkedUuid(ws.text("id")),ws.connectionVersion(store),ws.obj("inventory").obj(store).text("updatedAt"))
    }
    // Never hold a database connection while waiting on store APIs.
    val apps = input?.apps ?: reader.read(org,store)
    validateApps(store,apps)
    return access(cookie,slug,lock=true) { db,ws,member ->
        demand(member.role in setOf("OWNER","ADMIN"),403,"FORBIDDEN","An administrator is required.")
        val inventory = ws.obj("inventory")
        demand(ws.text("id") == org.toString() && ws.connectionVersion(store) == connection &&
            inventory.obj(store).text("updatedAt") == previous,409,"STALE","Reload before refreshing this account.")
        val snapshot = buildJsonObject {
            put("source",if (input == null) "API" else "IMPORT")
            put("updatedAt",now())
            put("apps",codec.encodeToJsonElement(apps))
        }
        val reports = if (store != "GOOGLE_PLAY") ws["playReports"] else {
            val listed = if (input == null) apps.map { it.id }.toSet() else emptySet()
            JsonObject(ws.obj("playReports").filterKeys { it in listed })
        }
        db.saveWorkspace(ws.with("inventory" to inventory.with(store to snapshot),"playReports" to reports))
        db.audit(ws,member.name,if (input == null) "inventory.read" else "inventory.imported",store)
        buildJsonObject { put("count",apps.size) }
    }
}

internal fun ConsoleData.inventoryProject(cookie:String?,slug:String,input:InventorySelection) =
    access(cookie,slug,"metadata",lock=true) { db,ws,member ->
        val store = storeById(input.store)
        val item = ws.obj("inventory").obj(store.id).arr("apps").singleOrNull { it.text("id") == input.id }
            ?: throw Problem(404,"APP","Reload the store list.")
        val field = if (store.platform == "iOS") "ios" else "android"
        val projects = ws.arr("projects")
        val identifier = item.text("identifier").ifEmpty { input.identifier.trim() }
        demand(identifier.length <= 255 && packagePattern.matches(identifier),422,"PACKAGE","Enter the registered app identifier.")
        val existing = projects.filter { it.text(field) == identifier }
        demand(existing.size <= 1 && projects.none { it.obj("storeApps").text(store.id) == input.id } &&
            existing.none { it.obj("storeApps").text(store.id).isNotEmpty() },409,"MAPPING","Review existing mappings before linking this app.")
        val project = existing.singleOrNull() ?: buildJsonObject {
            put("id",UUID.randomUUID().toString()); put("locale","en-US"); put("name",item.text("name"))
            put("android",""); put("ios",""); put(field,identifier)
            put("listing",buildJsonObject { put("en-US",buildJsonObject { put("title",item.text("name")) }) })
            put("overrides",buildJsonObject {})
        }
        val updated = project.with("revision" to JsonPrimitive(project.number("revision")+1),
            "storeApps" to project.obj("storeApps").with(store.id to JsonPrimitive(input.id)))
        db.saveWorkspace(ws.with("projects" to JsonArray(listOf(updated) + projects.filter { it.text("id") != updated.text("id") })))
        db.audit(ws,member.name,"inventory.mapped",updated.text("id"))
        updated
    }

@Serializable internal data class PlayTrackQuery(val projectId: String, val closed: String = "")

internal fun ConsoleData.refreshTracks(cookie: String?, slug: String, input: PlayTrackQuery, reader: StoreReader = StoreReader()) {
    val id = checkedUuid(input.projectId)
    fun checkedPackage(ws: JsonObject, actor: Member): String {
        demand(!actor.demo && actor.role in setOf("OWNER","ADMIN"),403,"FORBIDDEN","Only workspace administrators can refresh store data.")
        val project = ws.find("projects",id)
        val pkg = project.text("android")
        demand(pkg.isNotBlank() && project.obj("storeApps").text("GOOGLE_PLAY") == pkg &&
            ws.obj("inventory").obj("GOOGLE_PLAY").arr("apps").any { it.text("id") == pkg },
            409,"MAPPING","Link this project to a listed Google Play app first.")
        return pkg
    }
    val (org,pkg,version) = access(cookie,slug) { db,ws,actor ->
        val pkg = checkedPackage(ws,actor)
        db.limits("tracks:" + actor.grantId,30,60)
        Triple(checkedUuid(ws.text("id")),pkg,ws.connectionVersion("GOOGLE_PLAY"))
    }
    val report = reader.playTracks(org,pkg,input.closed.trim())
    access(cookie,slug,lock=true) { db,ws,actor ->
        demand(ws.text("id") == org.toString() && checkedPackage(ws,actor) == pkg &&
            ws.connectionVersion("GOOGLE_PLAY") == version,409,"STALE","The linked app changed during refresh.")
        db.saveWorkspace(ws.with("playReports" to ws.obj("playReports").with(pkg to report)))
        db.audit(ws,actor.name,"inventory.play_tracks",id.toString())
    }
}
