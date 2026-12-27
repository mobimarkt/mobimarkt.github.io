package com.mobimarkt.web

import androidx.compose.runtime.*
import com.mobimarkt.contracts.*
import kotlinx.browser.window
import kotlinx.serialization.json.*
import org.jetbrains.compose.web.dom.*
import org.w3c.dom.url.URLSearchParams
import kotlin.js.Date

@Composable internal fun InventoryRefresh(data:Console) {
    val stores = data.workspace.strings("inventoryReaders")
    if (stores.isEmpty()) return
    val state = actions()
    var failures by remember { mutableStateOf(listOf<String>()) }
    fun refresh(ids:List<String>) {
        if (ids.isEmpty()) return
        state.run {
            failures = ids.filter { store ->
                try {
                    request(data.api + "/inventory/$store/refresh","POST",empty)
                    false
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) { true }
            }
            data.refresh()
        }
    }
    LaunchedEffect(data.org) {
        refresh(stores.filter { id ->
            val snapshot = data.workspace.obj("inventory").obj(id)
            snapshot.isEmpty() || (snapshot.string("source") == "API" &&
                Date.now() - Date.parse(snapshot.string("updatedAt")) > 15 * 60 * 1000)
        })
    }
    RowClass {
        WorkButton(if (state.busy) t("Loading") else local("Refresh stores","Mağazaları yenile"),!state.busy,"secondary") { refresh(stores) }
        if (failures.isNotEmpty()) Message(local("Refresh failed. Showing the last saved list for ",
            "Yenileme başarısız. Son kaydı gösterilen mağazalar ") + StoreCatalog.filter { it.id in failures }.joinToString { it.name }, true)
    }
    Feedback(state)
}

@Composable internal fun ImportPanel(data:Console, store:StoreInfo) {
    val snapshot = data.workspace.obj("inventory").obj(store.id)
    val ready = store.id in data.workspace.strings("inventoryReaders")
    if (snapshot.isNotEmpty()) Small {
        Text(snapshot.string("source")+" · "+snapshot.items("apps").size+" · "+snapshot.string("updatedAt").take(10))
    }
    if (data.provisions !in setOf("OWNER","ADMIN")) return
    val state = actions()
    val route = data.api + "/inventory/" + store.id
    var show by remember { mutableStateOf(false) }
    var content by remember { mutableStateOf("") }
    if (ready) WorkButton(local("Refresh from store","Mağazadan yenile"),!state.busy,"secondary") {
        state.run {
            request(route + "/refresh","POST",empty)
            data.refresh()
        }
    }
    WorkButton(local("Import app list","Uygulama listesi aktar"),!state.busy,"secondary") { show = !show }
    if (show) {
        P { Text(local("Paste a Mobimarkt app list. Saving replaces this store’s snapshot and preserves your projects.",
            "Mobimarkt biçiminde liste yapıştırın. Kaydettiğinizde bu mağazanın önceden alınan listesi değişir, projeleriniz korunur.")) }
        External(repoUrl + "/blob/main/docs/store-inventory.md",local("Format and examples","Biçim ve örnekler"))
        MultiField("JSON",content) { content = it }
        WorkButton(local("Save list","Listeyi kaydet"), !state.busy && content.isNotBlank()) {
            state.run {
                val body = runCatching { json.parseToJsonElement(content).jsonObject }.getOrNull()
                check(body != null && body.keys == setOf("apps") && body["apps"] is JsonArray &&
                    body.items("apps").size == body["apps"]!!.jsonArray.size && body.items("apps").all {
                        it.keys.all { k -> k in setOf("id","identifier","name","state","channels") }
                    }) { "Check the app list format." }
                request(route,"PUT",body)
                content = ""
                show = false
                data.refresh()
            }
        }
    }
    Feedback(state)
}

private fun targetStore(project:JsonObject) = StoreCatalog.find { it.id == window.location.hash.removePrefix("#") }
    ?: StoreCatalog.find { it.id in project.obj("storeApps") }
    ?: StoreCatalog.first { it.platform == (if (project.string("android").isEmpty()) "iOS" else "Android") }

@Composable internal fun ChannelSummary(data: Console, project: JsonObject) {
    var id by remember { mutableStateOf(targetStore(project).id) }
    val store = StoreCatalog.first { it.id == id }
    val appId = project.obj("storeApps").string(id)
    val imported = data.workspace.obj("inventory").obj(id).items("apps").firstOrNull { it.string("id") == appId }
    val play = id == "GOOGLE_PLAY" && imported != null && appId == project.string("android")
    val report = if (play) data.workspace.obj("playReports").obj(appId) else empty
    val labels = statusLabels()
    val records = data.workspace.items("releases").filter { it.string("projectId") == project.string("id") }
    val base = data.url + "/projects/" + project.string("id")
    Section({ classes("channel-card") }) {
        Choices("Store",id,StoreCatalog.map { it.id to it.name }) { id = it }
        if (play && data.workspace.flag("playTracksAvailable")) {
            val read = actions()
            var closed by remember(appId) { mutableStateOf(report.obj("tracks").obj("closed").string("track")) }
            RowClass("row track-refresh") {
                Field(local("Closed track ID (optional)","Kapalı test kanalı kimliği (isteğe bağlı)"),closed) { closed = it }
                WorkButton(local("Read Play tracks","Play kanallarını getir"),!read.busy,"secondary") {
                    read.run {
                        request(data.api + "/inventory/play-tracks","POST",payload("projectId" to project.string("id"),"closed" to closed))
                        data.refresh()
                    }
                }
            }
            Feedback(read)
        }
        if (report.isNotEmpty()) Small { Text("Google Play · " + report.string("updatedAt").take(16).replace('T',' ') + " UTC") }
        StoreWorkflow(store, Locale.current == "tr").tracks.filter { it.id in store.releaseChannels() }.forEach { channel ->
            val release = records.find { row -> row.items("targets").any { it.string("store") == id && it.string("track") == channel.id } }
            val tracks = imported?.obj("channels") ?: empty
            val current = report.obj("tracks").obj(channel.id)
            val codes = current.strings("versionCodes").joinToString(", ")
            Div({ classes("channel") }) {
                Icon(channel.icon)
                Div {
                    Span({classes("pd-strong")}) { Text(channel.title) }
                    Small {
                        Text(when {
                            current.isNotEmpty() && current.number("count") == 0 ->
                                local("No current release in this track","Bu kanalda mevcut sürüm yok")
                            current.isNotEmpty() -> labels[current.string("state")].orEmpty() +
                                if (codes.isEmpty()) "" else " · " + local("Build ","Paket ") + codes
                            channel.id !in tracks -> local("Store status unknown","Mağaza durumu bilinmiyor")
                            tracks.string(channel.id).isEmpty() -> local("No build in imported list","Aktarılan listede paket yok")
                            else -> local("Imported build ","Aktarılan paket ") + tracks.string(channel.id)
                        })
                    }
                }
                if (release != null) A(href = data.url + "/releases/" + release.string("id")) {
                    Text("v" + release.string("version") + " · " + release.items("targets").first { it.string("store") == id }.string("state"))
                } else Small { Text(local("No Mobimarkt build yet","Henüz Mobimarkt paketi yok")) }
                if (data.canEdit) A(href = "$base/releases?track=" + channel.id + "#" + id) {
                    Text(local("Prepare release","Sürüm hazırla"))
                }
            }
        }
        RowClass {
            Cta("Listing","$base/listing#$id","secondary")
            Cta("Publishing dashboard","$base/publishing#$id","secondary")
            External(store.console,t("Official console"))
        }
    }
}

@Composable internal fun DraftForm(data: Console, project: JsonObject, previous: JsonObject? = null) {
    val state = actions()
    val params = URLSearchParams(window.location.search)
    val eligible = StoreCatalog.filter { project.string(if (it.platform == "iOS") "ios" else "android").isNotEmpty() }
    val requestedBuild = data.files(project.string("id")).find { it.string("kind") == "build" && it.string("id") == params.get("build") }
    val focus = targetStore(project).takeIf { it in eligible && (requestedBuild == null || requestedBuild.string("format") in it.formats()) }
        ?: eligible.find { requestedBuild?.string("format") in it.formats() } ?: eligible.first()
    val requested = params.get("track")?.takeIf { it in focus.releaseChannels() }
    val builds = data.files(project.string("id")).filter { it.string("kind") == "build" }
    val initial = builds.find { it.string("id") == params.get("build") && it.string("format") in focus.formats() }
    val current = previous?.items("targets").orEmpty()
    var version by remember { mutableStateOf(previous?.string("version").orEmpty()) }
    var notes by remember { mutableStateOf(previous?.string("notes").orEmpty()) }
    var opened by remember { mutableStateOf(requested != null || params.get("build") != null) }
    var selected by remember { mutableStateOf(if (initial != null) mapOf(focus.id to initial.string("id"))
        else current.associate { it.string("store") to it.string("buildId") }) }
    var tracks by remember { mutableStateOf(if (requested != null) mapOf(focus.id to requested)
        else current.associate { it.string("store") to it.string("track") }) }
    var closed by remember { mutableStateOf(current.find { it.string("store") == "GOOGLE_PLAY" &&
        it.string("track") == "closed" }?.string("destination") ?: data.workspace.obj("playReports")
        .obj(project.string("android")).obj("tracks").obj("closed").string("track")) }
    val needsClosed = tracks["GOOGLE_PLAY"] == "closed" && "GOOGLE_PLAY" in selected
    val validClosed = closed.trim().matches(Regex("[A-Za-z0-9_-]{1,80}")) &&
        closed.trim().lowercase() !in setOf("beta","production","qa","internal","open","closed")
    val caption = if (previous == null) t("New release") else local("Edit draft","Taslağı düzenle")
    WorkButton(caption,kind="secondary"){ opened = !opened }
    if (!opened) return
    Article({ classes("card","editor","spaced","draft-editor") }) {
        H3 { Text(caption) }
        P { Text(local("Use a signed build from your development tools. Saving a draft does not submit it.",
            "Geliştirme araçlarınızdan aldığınız imzalı paketi seçin. Taslak kaydetmek mağazaya gönderim yapmaz.")) }
        if (previous != null) Small { Text(local("Changes require a new preflight and approval.",
            "Değişiklikler yeniden ön kontrol ve onay gerektirir.")) }
        Field("Version",version){ version = it }
        MultiField("Release notes",notes){ notes = it }
        Upload(data,project,false,state) { file ->
            val target = eligible.sortedBy { it != focus }.find { file.string("format") in it.formats() }
            if (target != null) selected = selected + (target.id to file.string("id"))
        }
        eligible.sortedBy { it != focus }.forEach { store ->
            val id = store.id
            val choices = builds.filter { it.string("format") in store.formats() }
            val channelOptions = StoreWorkflow(store,Locale.current=="tr").tracks.filter { it.id in store.releaseChannels() }
            val channel = tracks[id]?.takeIf { it in store.releaseChannels() } ?: store.releaseChannels().first()
            Div({ classes("draft-target") }) {
                StoreMark(store)
                Choices(store.name,selected[id].orEmpty(),listOf("" to local("Exclude","Hariç tut")) +
                    choices.map { it.string("id") to it.string("name") }) {
                    selected = if (it.isEmpty()) selected - id else selected + (id to it)
                }
                Choices(local("Channel","Kanal"),channel,channelOptions.map { it.id to it.title }) { tracks = tracks + (id to it) }
            }
            if (id == "GOOGLE_PLAY" && needsClosed) {
                Field(local("Closed track ID","Kapalı test kanalı kimliği"),closed) { closed = it }
                Small { Text(local("Use the exact custom ID from Play Console.", "Play Console'daki özel kanal kimliğini aynen girin.")) }
            }
            if (id in selected && channel == "production") Message(local(
                "Production selected for ", "Üretim kanalı seçildi · ") + store.name)
        }
        val artifact = builds.filter { it.string("id") in selected.values }
            .minByOrNull { if (it.string("format") == "APK") 0 else if (it.string("format") == "AAB") 1 else 2 }
        if (artifact != null) StoreSuggestions(artifact.string("format"), selected.keys) { store ->
            selected = selected + (store.id to artifact.string("id"))
        }
        WorkButton("Save draft",!state.busy && version.isNotBlank() && selected.isNotEmpty() && (!needsClosed || validClosed)) {
            state.run {
                val body = buildJsonObject {
                    put("version",version); put("notes",notes)
                    if (previous != null) put("sourceCommit",previous.string("sourceCommit"))
                    put("targets",JsonArray(selected.map { (id,build) ->
                        val channels = StoreCatalog.first { it.id == id }.releaseChannels()
                        val channel = tracks[id]?.takeIf { it in channels } ?: channels.first()
                        buildJsonObject {
                            put("store",id); put("buildId",build); put("track",channel)
                            if (id == "GOOGLE_PLAY" && channel == "closed") put("closedTrack",closed.trim())
                        }
                    }))
                }
                val saved = if (previous == null) request(data.releases+"/projects/"+project.string("id")+"/releases","POST",body)
                    else request(data.releases+"/releases/"+previous.string("id"),"PATCH",body,previous.number("revision"))
                window.location.assign(data.url+"/releases/"+saved.jsonObject.string("id"))
            }
        }
        Feedback(state)
    }
}
