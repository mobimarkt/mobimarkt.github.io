package com.shiponce.backend

import com.shiponce.contracts.*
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
@Serializable internal data class InventorySelection(val store:String, val id:String)

private fun storeById(id: String) = StoreCatalog.find { it.id == id }
    ?: throw Problem(422, "STORE", "Select an available store.")

internal fun validateApps(store:String, apps:List<StoreApp>) {
    val channels = storeById(store).releaseChannels()
    demand(apps.size <= 5000 && apps.distinctBy { it.id }.size == apps.size,422,"APP_COUNT","Check app count and duplicate IDs.")
    for (app in apps) {
        demand(app.id.matches(Regex("[A-Za-z0-9._:-]{1,250}")) && app.name.isNotBlank() &&
            app.name.length <= 100 && app.name.none(Char::isISOControl) && app.identifier.length <= 255 &&
            app.identifier.matches(Regex("""[A-Za-z][A-Za-z0-9_-]*(\.[A-Za-z0-9_-]+)+""")) &&
            (store != "GOOGLE_PLAY" || app.id == app.identifier) &&
            app.state in setOf("LIVE","UNPUBLISHED","REVIEW","REMOVED","DRAFT","UNKNOWN") &&
            app.channels.all { (channel,build) -> channel in channels && build.length <= 80 && build.none(Char::isISOControl) },
            422,"APP_RECORD","Check the name, package, store ID, status and channels.")
    }
}

// Access tokens are short-lived and provisioned per workspace by an authorized server-side broker.
internal class StoreReader(private val root: Path? = System.getenv("SHIPONCE_STORE_TOKEN_DIR")?.takeIf(String::isNotBlank)?.let(Path::of),
    private val send: (HttpRequest) -> Pair<Int,String> = { boundedResponse(it, 4 * 1024 * 1024) }) {
    private fun file(org:UUID, store:String):Path? = root?.resolve(org.toString())?.resolve("$store.token")
        ?.takeIf { store in setOf("GOOGLE_PLAY","APPLE_APP_STORE") && Files.isRegularFile(it) }
    fun configured(org:UUID, store:String) = file(org,store) != null

    fun read(org:UUID, store:String):List<StoreApp> {
        val path = file(org,store) ?: throw Problem(409,"NOT_CONFIGURED","The read-only store connection is not configured.")
        val token = Files.readString(path).trim()
        demand(token.length in 1..16384 && token.all { it.code in 33..126 },503,"TOKEN","Check the store credential on the server.")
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
            val request = HttpRequest.newBuilder(URI(next)).header("Authorization","Bearer $token")
                .timeout(Duration.ofSeconds(15)).GET().build()
            val (status,raw) = send(request)
            demand(status == 200,502,"STORE_READ","The store could not return the app list. Check access and token expiry.")
            val result = codec.parseToJsonElement(raw).jsonObject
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
        db.saveWorkspace(ws.with("inventory" to inventory.with(store to snapshot)))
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
        val existing = projects.filter { it.text(field) == item.text("identifier") }
        demand(existing.size <= 1 && projects.none { it.obj("storeApps").text(store.id) == input.id } &&
            existing.none { it.obj("storeApps").text(store.id).isNotEmpty() },409,"MAPPING","Review existing mappings before linking this app.")
        val project = existing.singleOrNull() ?: buildJsonObject {
            put("id",UUID.randomUUID().toString()); put("locale","en-US"); put("name",item.text("name"))
            put("android",""); put("ios",""); put(field,item.text("identifier"))
            put("listing",buildJsonObject { put("en-US",buildJsonObject { put("title",item.text("name")) }) })
            put("overrides",buildJsonObject {})
        }
        val updated = project.with("revision" to JsonPrimitive(project.number("revision")+1),
            "storeApps" to project.obj("storeApps").with(store.id to JsonPrimitive(input.id)))
        db.saveWorkspace(ws.with("projects" to JsonArray(listOf(updated) + projects.filter { it.text("id") != updated.text("id") })))
        db.audit(ws,member.name,"inventory.mapped",updated.text("id"))
        updated
    }
