package com.mobimarkt.backend

import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.*

internal data class Submission(
    val org: String, val release: JsonObject, val intent: JsonObject, val build: JsonObject, val permit: PublishPermit
)

internal data class ProviderReceipt(val state: String, val message: String, val reference: String)

/** Each write is preceded by a durable checkpoint. An ambiguous response never causes a second send. */
internal class StorePublisher(
    private val objects: ObjectStore = ObjectStore(),
    private val send: (HttpRequest) -> Pair<Int, String> = { boundedResponse(it, 4 * 1024 * 1024) }
) {
    fun submit(input: Submission, checkpoint: (String, String) -> Unit): ProviderReceipt {
        val (org, release, intent, build, permit) = input
        val store = intent.text("store")
        val app = intent.text("appId")
        val channel = intent.text("track")
        val code = build.text("versionCode")
        val version = release.text("version")
        val hash = build.text("sha256")
        require(build.text("inspection") == "VERIFIED" && build.text("identifier") == intent.text("identifier"))
        require(hash.matches(Regex("[a-f0-9]{64}")) && hash == intent.text("sha256") && build.text("id") == intent.text("buildId"))
        require(code.matches(Regex("[1-9][0-9]{0,19}")) && permit.description() == intent.obj("authorization"))
        fun call(url: String, method: String = "GET", body: JsonObject? = null, success: Int = 200,
                 file: java.nio.file.Path? = null): JsonElement {
            require(Instant.parse(permit.expiresAt).isAfter(Instant.now()))
            val builder = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(if (file == null) 30L else 300L))
                .header("Authorization", "Bearer " + permit.accessToken)
            if (store == "SAMSUNG_GALAXY") builder.header("service-account-id", permit.accountId)
            val bytes = when {
                body != null -> {
                    builder.header("Content-Type", "application/json")
                    BodyPublishers.ofString(body.toString())
                }
                file != null -> {
                    builder.header("Content-Type", "application/octet-stream")
                    BodyPublishers.ofFile(file)
                }
                else -> BodyPublishers.noBody()
            }
            val (status, response) = send(builder.method(method, bytes).build())
            check(status == success)
            return if (success == 204) JsonNull else codec.parseToJsonElement(response)
        }
        when (store) {
            "GOOGLE_PLAY" -> {
                require(app == build.text("identifier") && app.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")))
                val track = intent.text("destination")
                require(channel in setOf("closed","open","internal","production") &&
                    track == storeTrack(store, channel, if (channel == "closed") track else ""))
                val host = "https://androidpublisher.googleapis.com"
                val edits = "/androidpublisher/v3/applications/$app/edits"
                val bundle = build.text("format") == "AAB"
                require(bundle || build.text("format") == "APK")
                val temp = objects.temp()
                try {
                    val digest = MessageDigest.getInstance("SHA-256")
                    objects.open(org, checkedUuid(build.text("id")), false).use { stream ->
                        java.security.DigestInputStream(stream,digest).use { Files.copy(it,temp,java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
                    }
                    check(digest.digest().hex() == hash)
                    checkpoint("OPEN_EDIT", "")
                    val id = call(host + edits, "POST", buildJsonObject {}).jsonObject.text("id")
                    check(id.matches(providerId))
                    val edit = "$edits/$id"
                    checkpoint("CHECK_TRACK", id)
                    val url = "$host$edit/tracks/$track"
                    val previous = call(url).jsonObject
                    check(previous.text("track") == track)
                    val existing = previous.arr("releases")
                    check(existing.size <= 1 && existing.all { it.text("status") == "completed" })
                    val codes = existing.flatMap { it.getValue("versionCodes").jsonArray.map { value -> value.jsonPrimitive.content } }
                    check(codes == permit.previousCodes && codes.all { it.toLong() < code.toLong() })
                    checkpoint("UPLOAD", id)
                    val resource = if (bundle) "bundles" else "apks"
                    val uploaded = call("$host/upload$edit/$resource?uploadType=media","POST",file=temp).jsonObject
                    val binary = if (bundle) uploaded else uploaded.obj("binary")
                    check(uploaded.text("versionCode") == code && binary.text("sha256").lowercase() == hash)
                    val entry = buildJsonObject {
                        put("status","completed")
                        put("versionCodes",buildJsonArray { add(JsonPrimitive(code)) })
                        if (release.text("notes").isNotBlank()) put("releaseNotes",buildJsonArray {
                            add(buildJsonObject { put("language",intent.text("locale")); put("text",release.text("notes")) })
                        })
                    }
                    checkpoint("UPDATE_TRACK", id)
                    val result = call(url,"PUT",buildJsonObject {
                        put("track",track); put("releases",buildJsonArray { add(entry) })
                    }).jsonObject
                    check(result.text("track") == track && result.arr("releases").single().let {
                        it.text("status") == "completed" && it["versionCodes"] == entry["versionCodes"]
                    })
                    checkpoint("VALIDATE", id)
                    check(call("$host$edit:validate","POST").jsonObject.text("id") == id)
                    checkpoint("COMMIT", id)
                    check(call("$host$edit:commit","POST").jsonObject.text("id") == id)
                    return ProviderReceipt("SUBMITTED","Play accepted the edit. Check review and rollout in Play Console.",id)
                } finally { Files.deleteIfExists(temp) }
            }
            "APPLE_APP_STORE" -> {
                val base = "https://api.appstoreconnect.apple.com/v1"
                val buildId = permit.appleBuild
                val destination = permit.appleDestination
                require(app.matches(Regex("[0-9]+")) && buildId.matches(providerId) && destination.matches(providerId))
                fun JsonObject.link(name: String) = obj("relationships").obj(name).obj("data").text("id")
                fun JsonObject.included(type: String, id: String) = arr("included").single {
                    it.text("type") == type && it.text("id") == id
                }.obj("attributes")
                val loaded = call("$base/builds/$buildId?include=app,preReleaseVersion").jsonObject
                val item = loaded.obj("data")
                val info = item.obj("attributes")
                check(item.text("id") == buildId && item.link("app") == app && info.text("version") == code &&
                    info.text("processingState") == "VALID" && loaded.included("apps",app).text("bundleId") == build.text("identifier"))
                val marketing = loaded.included("preReleaseVersions",item.link("preReleaseVersion"))
                check(marketing.text("platform") == "IOS" && marketing.text("version") == version)
                if (channel in setOf("internal","external")) {
                    val group = call("$base/betaGroups/$destination?include=app").jsonObject.obj("data")
                    check(info["expired"] == JsonPrimitive(false) && group.text("id") == destination && group.link("app") == app &&
                        group.obj("attributes")["isInternalGroup"] == JsonPrimitive(channel == "internal"))
                    checkpoint("TESTFLIGHT_GROUP", destination)
                    call("$base/betaGroups/$destination/relationships/builds","POST",buildJsonObject {
                        put("data",buildJsonArray { add(buildJsonObject { put("type","builds"); put("id",buildId) }) })
                    },204)
                    return ProviderReceipt("ASSIGNED","TestFlight accepted the group assignment. Verify beta review and tester access.", destination)
                }
                require(channel == "production")
                val url = "$base/reviewSubmissions/$destination"
                val submission = call("$url?include=app").jsonObject.obj("data")
                check(submission.text("id") == destination && submission.link("app") == app &&
                    submission.obj("attributes").text("platform") == "IOS" && submission.obj("attributes").text("state") == "READY_FOR_REVIEW")
                val items = call("$url/items?include=appStoreVersion").jsonObject
                check(items.obj("links").text("next").isEmpty())
                val reviewItem = items.arr("data").single()
                val versionId = reviewItem.link("appStoreVersion")
                check(versionId.matches(providerId) && reviewItem.obj("attributes").text("state") == "READY_FOR_REVIEW")
                val listed = items.included("appStoreVersions",versionId)
                check(listed.text("platform") == "IOS" && listed.text("versionString") == version)
                check(call("$base/appStoreVersions/$versionId/build").jsonObject.obj("data").text("id") == buildId)
                checkpoint("APP_REVIEW", destination)
                val response = call(url,"PATCH",buildJsonObject {
                    put("data",buildJsonObject {
                        put("type","reviewSubmissions"); put("id",destination)
                        put("attributes",buildJsonObject { put("submitted",true) })
                    })
                }).jsonObject.obj("data")
                check(response.text("id") == destination && response.obj("attributes").text("state") in setOf("WAITING_FOR_REVIEW","IN_REVIEW"))
                return ProviderReceipt("SUBMITTED","Submitted to App Review. Public availability is unconfirmed.",destination)
            }
            "SAMSUNG_GALAXY" -> {
                require(channel == "production" && app.matches(Regex("[0-9]{12}")))
                val url = "https://devapi.samsungapps.com/seller"
                val draft = call("$url/contentInfo?contentId=$app").jsonArray.map { it.jsonObject }.single {
                    it.text("contentId") == app && it.text("contentStatus") == "REGISTERING"
                }
                val binary = draft.arr("binaryList").single()
                check(binary.text("binarySeq") == permit.galaxyBinary && binary.text("versionCode") == code &&
                    binary.text("versionName") == version && binary.text("packageName") == build.text("identifier"))
                checkpoint("GALAXY_REVIEW", app)
                call("$url/contentSubmit","POST",buildJsonObject { put("contentId",app) },204)
                return ProviderReceipt("SUBMITTED","Submitted for Galaxy Store review. Check Seller Portal for approval.",app)
            }
            else -> error("Unsupported provider")
        }
    }
}
