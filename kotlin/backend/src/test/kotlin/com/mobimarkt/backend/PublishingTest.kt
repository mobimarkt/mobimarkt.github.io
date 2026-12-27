package com.mobimarkt.backend

import com.mobimarkt.contracts.*
import java.net.http.HttpRequest
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import kotlin.test.*
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class PublishingTest {
    @get:Rule val temp = TemporaryFolder()
    private val root get() = temp.root.toPath()
    private val objects by lazy { ObjectStore(root, null) }
    private val stores = StoreCatalog.map { it.id }.toSet()
    private val permissions by lazy { Publishing(root,stores) }
    private val key = "synthetic-test-token"
    private val pkg = "org.example.notes"
    private val sha = digest("synthetic-build")
    private val apple = "APPLE_APP_STORE"
    private val galaxy = "SAMSUNG_GALAXY"
    private val play = "GOOGLE_PLAY"
    private val org = UUID.randomUUID().toString()
    private val project = UUID.randomUUID()
    private val cookie = opaque()
    private val subject = "fixture:owner"

    private fun appId(store: String) = when (store) {
        play -> pkg
        apple -> "98765"
        galaxy -> "000012345678"
        else -> "app-123"
    }

    private fun artifact(format: String) = buildJsonObject {
        put("id",UUID.randomUUID().toString()); put("projectId",project.toString()); put("name","app.$format")
        put("kind","build"); put("format",format); put("identifier",pkg); put("inspection","VERIFIED")
        put("versionCode","42"); put("sha256",sha); put("signer","2".repeat(64))
    }
    private val files = listOf("APK","AAB","IPA").map(::artifact)
    private val app = buildJsonObject {
        put("id",project.toString()); put("android",pkg); put("ios",pkg); put("name","Notes")
        put("locale","en-US"); put("revision",1)
        put("listing",buildJsonObject { put("en-US",buildJsonObject { put("title","Notes") }) })
        put("storeApps",buildJsonObject { stores.forEach { put(it,appId(it)) } })
    }
    private val ws = buildJsonObject {
        put("id",org); put("name","Test"); put("slug","test"); put("demo",false)
        put("members",buildJsonArray { add(buildJsonObject { put("subject",subject); put("name","Test"); put("role","OWNER") }) })
        put("projects",JsonArray(listOf(app))); put("files",JsonArray(files))
        put("connections",JsonArray(stores.map { buildJsonObject { put("store",it); put("label","Test") } }))
    }

    private fun build(store: String) = files.first { it.text("format") == StoreCatalog.first { it.id==store }.formats().first() }
    private fun target(store: String, track: String) = buildJsonObject {
        put("store",store); put("track",track); put("id",UUID.randomUUID().toString())
        put("destination",storeTrack(store,track,if(track=="closed") "team-qa" else ""))
        put("buildId",build(store).text("id"))
    }
    private fun permitFile(target: JsonObject) =
        Files.createDirectories(root.resolve(org).resolve(target.text("store"))).resolve(target.text("id")+".json")
    private fun authorize(target: JsonObject, snapshot: String = sha, level: String = "PRODUCTION_READY",
                          expiry: Instant = Instant.now().plusSeconds(600)): Path {
        val grant = PublishPermit(level,level,"service","evidence-1",snapshot,expiry.toString(),key,
            listOf("41"),"build42","dest1","1")
        return Files.writeString(permitFile(target),codec.encodeToString(grant))
    }
    private fun submission(store: String, channel: String): Submission {
        val item = target(store,channel)
        authorize(item)
        val release = buildJsonObject { put("version","2.1"); put("notes","Fixes") }
        val intent = planTarget(ws,app,release,item,sha,permissions)
        return Submission(org,release,intent,build(store),permissions.permit(ws,item,sha)!!)
    }

    @Test fun everyDestinationRequiresSpecificAuthorizationAndVerifiedArtifact() {
        assertEquals(8,stores.size)
        for (store in StoreCatalog) for (channel in store.releaseChannels()) {
            val item = target(store.id,channel)
            val empty = buildJsonObject {}
            val plan = planTarget(ws,app,empty,item,sha,permissions)
            assertEquals("MANUAL",plan.text("mode"))
            assertEquals(store.console,plan.text("console"))
            assertTrue(plan.getValue("manual").jsonArray.isNotEmpty())
            authorize(item)
            val expected = store.id in setOf(play,apple) || store.id == galaxy && channel == "production"
            val allowed = planTarget(ws,app,empty,item,sha,permissions)
            assertEquals(expected,allowed.text("mode")=="API")
            assertFalse(allowed.toString().contains(key))
            val mismatch = ws.with("files" to JsonArray(listOf(build(store.id).with("identifier" to JsonPrimitive("other.app")))))
            assertEquals("MANUAL",planTarget(mismatch,app,empty,item,sha,permissions).text("mode"))
            val unknown = ws.with("files" to JsonArray(listOf(build(store.id).with("inspection" to JsonPrimitive("STRUCTURE_ONLY")))))
            assertEquals("MANUAL",planTarget(unknown,app,empty,item,sha,permissions).text("mode"))
            assertNull(Publishing(root,emptySet()).permit(ws,item,sha))
            assertNull(permissions.permit(ws,item,"changed"))
            authorize(item,level="VERIFIED_TEST")
            if (channel=="production") assertNull(permissions.permit(ws,item,sha))
            authorize(item,expiry=Instant.EPOCH)
            assertNull(permissions.permit(ws,item,sha))
        }
    }

    @Test fun closedTrackCannotSelectAnyOtherDestination() {
        for (invalid in listOf("","qa","internal","BETA","production","../production","team/one","wear:production")) {
            assertEquals("TRACK_NAME",assertFailsWith<Problem> { storeTrack(play,"closed",invalid) }.code)
        }
        assertFailsWith<Problem> { storeTrack(apple,"production","custom") }
        assertEquals("qa",storeTrack(play,"internal"))
        assertEquals("beta",storeTrack(play,"open"))
        assertEquals("production",storeTrack(play,"production"))
        assertEquals("Team_1",storeTrack(play,"closed","Team_1"))
    }

    private fun saveObject(file: JsonObject, content: String = "synthetic-build") {
        val tempFile = objects.temp()
        Files.writeString(tempFile,content)
        objects.put(org,checkedUuid(file.text("id")),tempFile,"application/zip",false)
    }

    @Test fun playUsesAnEditPerChannelAndValidatesBeforeCommit() {
        saveObject(build(play))
        for (channel in listOf("closed","open","production","internal")) {
            val input = submission(play,channel)
            val track = input.intent.text("destination")
            val calls = mutableListOf<String>()
            val publisher = StorePublisher(objects) { r ->
                assertEquals("androidpublisher.googleapis.com",r.uri().host)
                assertEquals("Bearer $key",r.headers().firstValue("Authorization").get())
                calls.add(r.method()+" "+r.uri().path.substringAfter("/applications/$pkg/"))
                200 to when {
                    r.uri().path.endsWith("bundles") -> """{"versionCode":42,"sha256":"$sha"}"""
                    r.method()=="GET" -> """{"track":"$track","releases":[{"status":"completed","versionCodes":["41"]}]}"""
                    r.method()=="PUT" -> """{"track":"$track","releases":[{"status":"completed","versionCodes":["42"]}]}"""
                    else -> """{"id":"e1"}"""
                }
            }
            val checkpoints = mutableListOf<String>()
            assertEquals("SUBMITTED",publisher.submit(input) { phase,_ -> checkpoints.add(phase) }.state)
            assertEquals(listOf("POST edits","GET edits/e1/tracks/$track","POST edits/e1/bundles",
                "PUT edits/e1/tracks/$track","POST edits/e1:validate","POST edits/e1:commit"),calls)
            assertEquals(listOf("OPEN_EDIT","CHECK_TRACK","UPLOAD","UPDATE_TRACK","VALIDATE","COMMIT"),checkpoints)
        }
    }

    @Test fun playNeverOverwritesAnUnexpectedReleaseOrSendsModifiedBytes() {
        val input = submission(play,"production")
        var calls = 0
        val publisher = StorePublisher(objects) { r ->
            calls++
            if (r.method()=="GET") 200 to """{"track":"production","releases":[{"status":"inProgress","versionCodes":["41"]}]}"""
            else 200 to """{"id":"e1"}"""
        }
        saveObject(input.build,"changed")
        assertFails { publisher.submit(input) { _,_ -> } }
        assertEquals(0,calls)
        saveObject(input.build)
        assertFails { publisher.submit(input) { _,_ -> } }
        assertEquals(2,calls)
    }

    private fun appleResponse(request: HttpRequest, internal: Boolean): Pair<Int,String> {
        assertEquals("api.appstoreconnect.apple.com",request.uri().host)
        val appLink = """"app":{"data":{"id":"98765"}}"""
        return when (request.uri().path) {
            "/v1/builds/build42" -> 200 to """{"data":{"id":"build42","attributes":{"version":"42","expired":false,"processingState":"VALID"},
                "relationships":{$appLink,"preReleaseVersion":{"data":{"id":"ver1"}}}},
                "included":[{"type":"apps","id":"98765","attributes":{"bundleId":"$pkg"}},
                {"type":"preReleaseVersions","id":"ver1","attributes":{"version":"2.1","platform":"IOS"}}]}"""
            "/v1/betaGroups/dest1" -> 200 to """{"data":{"id":"dest1","relationships":{$appLink},"attributes":{"isInternalGroup":$internal}}}"""
            "/v1/betaGroups/dest1/relationships/builds" -> { assertEquals("POST",request.method()); 204 to "" }
            "/v1/reviewSubmissions/dest1" -> {
                val state = if (request.method()=="PATCH") "WAITING_FOR_REVIEW" else "READY_FOR_REVIEW"
                200 to """{"data":{"id":"dest1","relationships":{$appLink},"attributes":{"platform":"IOS","state":"$state"}}}"""
            }
            "/v1/reviewSubmissions/dest1/items" -> 200 to """{"data":[{"attributes":{"state":"READY_FOR_REVIEW"},
                "relationships":{"appStoreVersion":{"data":{"id":"v21"}}}}],
                "included":[{"type":"appStoreVersions","id":"v21","attributes":{"platform":"IOS","versionString":"2.1"}}]}"""
            "/v1/appStoreVersions/v21/build" -> 200 to """{"data":{"id":"build42"}}"""
            else -> error("Unexpected URL")
        }
    }

    @Test fun testFlightAndAppReviewAreDistinctAndWrongGroupsAreDenied() {
        for (channel in listOf("internal","external","production")) {
            val publisher = StorePublisher(objects) { appleResponse(it,channel=="internal") }
            val receipt = publisher.submit(submission(apple,channel)) { _,_ -> }
            assertEquals(if (channel=="production") "SUBMITTED" else "ASSIGNED",receipt.state)
        }
        var writes = 0
        val wrongGroup = StorePublisher(objects) { appleResponse(it,true) }
        assertFails { wrongGroup.submit(submission(apple,"external")) { _,_ -> writes++ } }
        assertEquals(0,writes)
    }

    private fun samsung(request: HttpRequest): Pair<Int,String> {
        assertEquals("devapi.samsungapps.com",request.uri().host)
        assertEquals("service",request.headers().firstValue("service-account-id").get())
        return if (request.method()=="GET") 200 to """[{"contentId":"000012345678","contentStatus":"REGISTERING",
            "binaryList":[{"binarySeq":"1","versionCode":42,"versionName":"2.1","packageName":"$pkg"}]}]"""
        else {
            assertEquals("/seller/contentSubmit",request.uri().path)
            204 to ""
        }
    }

    @Test fun galaxySubmitChecksTheExactStagedBinary() {
        val publisher = StorePublisher(objects,::samsung)
        val input = submission(galaxy,"production")
        assertEquals("SUBMITTED",publisher.submit(input) { _,_ -> }.state)
        assertFails { publisher.submit(input.copy(build=input.build.with("versionCode" to JsonPrimitive("43")))) { _,_ -> } }
    }

    private fun database(block: (Pg,Settings) -> Unit) {
        val url = System.getenv("MOBIMARKT_TEST_DATABASE_URL")
        assumeTrue(!url.isNullOrBlank())
        val schema = "publish_" + UUID.randomUUID().toString().replace("-","")
        val base = Settings(url!!,"https://console.example",8180,"127.0.0.1",false,root)
        Pg(base).use { db ->
            db.transaction { it.execute("CREATE SCHEMA $schema") }
            try {
                val settings = base.copy(databaseUrl=url + (if ('?' in url) "&" else "?") + "currentSchema=$schema")
                Pg(settings).use { pg ->
                    pg.migrate()
                    pg.transaction {
                        it.execute("INSERT INTO workspaces(id,slug,data) VALUES (?,'test',?::jsonb)",checkedUuid(org),ws.toString())
                        it.execute("""INSERT INTO sessions(token_hash,subject,name,email,demo,expires,mfa_at)
                            VALUES (?,?,'Test','test@example.org',false,now()+interval '1 hour',now())""",digest(cookie),subject)
                    }
                    block(pg,settings)
                }
            } finally { db.transaction { it.execute("DROP SCHEMA $schema CASCADE") } }
        }
    }

    @Test fun allEightAppSetupFlowsReturnOfficialInstructionsAndRejectWrongChannels() = database { pg,settings ->
        val projects = WebProjects(pg,settings)
        val releases = WebReleases(pg,settings,permissions)
        for (store in StoreCatalog) {
            val manual = projects.mapping("test",cookie,null,project,1,StoreMapping(store.id,"","CREATE")).obj("manual")
            assertEquals(pkg,manual.text("identifier"))
            assertTrue(manual.text("console").startsWith("https://"))
            assertTrue(manual.getValue("steps").jsonArray.isNotEmpty())
            val invalid = WebDraft("1",targets=listOf(WebTarget(store.id,build(store.id).text("id"),"invalid")))
            assertFailsWith<Problem> { releases.create("test",cookie,null,project,invalid) }
            val wrong = WebTarget(store.id,build(if (store.id==apple) play else apple).text("id"),"production")
            assertFailsWith<Problem> { releases.create("test",cookie,null,project,WebDraft("1",targets=listOf(wrong))) }
        }
        assertFailsWith<Problem> { projects.mapping("test",cookie,null,project,1,StoreMapping(play,"wrong.app")) }
    }

    @Test fun mixedTargetsRequirePartialConfirmationAndOnlyAuthorizedJobsRun() = database { pg,settings ->
        val web = WebReleases(pg,settings,permissions)
        val draft = web.create("test",cookie,null,project,WebDraft("2.1",targets=listOf(
            WebTarget(apple,build(apple).text("id"),"internal"),
            WebTarget(galaxy,build(galaxy).text("id"),"production"),
            WebTarget(play,build(play).text("id"),"closed","staff"),
            WebTarget("VIVO_APP_STORE",build("VIVO_APP_STORE").text("id"),"production"))))
        val release = checkedUuid(draft.text("id"))
        val targets = draft.arr("targets")
        val snapshot = web.preflight("test",cookie,null,release)
        targets.take(3).forEach { authorize(it,snapshot.text("snapshotHash")) }
        val plan = web.preflight("test",cookie,null,release)
        web.approve("test",cookie,null,release,checkedUuid(plan.text("id")),plan.text("hash"))
        val request = WebSubmit(plan.text("id"),plan.text("hash"),targets.map { it.text("id") },confirmProduction=true)
        assertEquals("INVALID_TARGET_SCOPE",assertFailsWith<Problem> {
            web.webSubmit(cookie,null,"test",release,"key",request)
        }.code)
        val subset = request.copy(targetIds=request.targetIds.take(3))
        assertEquals("PARTIAL_ACK_REQUIRED",assertFailsWith<Problem> {
            web.webSubmit(cookie,null,"test",release,"key",subset)
        }.code)
        web.webSubmit(cookie,null,"test",release,"key",subset.copy(partial=true))
        assertEquals("IDEMPOTENCY_CONFLICT",assertFailsWith<Problem> {
            web.webSubmit(cookie,null,"test",release,"key",request)
        }.code)
        saveObject(build(play))
        val publisher = StorePublisher(objects) { r ->
            when (r.uri().host) {
                "api.appstoreconnect.apple.com" -> appleResponse(r,true)
                "devapi.samsungapps.com" -> samsung(r)
                "androidpublisher.googleapis.com" -> 401 to ""
                else -> error("Unexpected host")
            }
        }
        ConsoleWorker(pg,false,permissions,publisher).cycle()
        val saved = pg.transaction { it.workspace(org).find("releases",release) }
        assertEquals(listOf("ASSIGNED","SUBMITTED","MANUAL_ACTION_REQUIRED","MANUAL_ACTION_REQUIRED"),
            saved.arr("targets").map { it.text("state") })
        assertFalse(saved.toString().contains(key))
        assertEquals(3,pg.transaction { it.query("SELECT * FROM deployment_jobs WHERE state='DONE'"){1}.size })
    }

    @Test fun changedListingInvalidatesApprovedTargetBeforeAnyStoreRequest() = database { pg,settings ->
        val web = WebReleases(pg,settings,permissions)
        val draft = web.create("test",cookie,null,project,WebDraft("2.1",targets=listOf(
            WebTarget(apple,build(apple).text("id"),"external"))))
        val release = checkedUuid(draft.text("id"))
        val target = draft.arr("targets").single()
        authorize(target,web.preflight("test",cookie,null,release).text("snapshotHash"))
        val plan = web.preflight("test",cookie,null,release)
        web.approve("test",cookie,null,release,checkedUuid(plan.text("id")),plan.text("hash"))
        web.webSubmit(cookie,null,"test",release,"key",WebSubmit(plan.text("id"),plan.text("hash"),listOf(target.text("id"))))
        WebProjects(pg,settings).listing("test",cookie,null,project,1,WebListingEdit("en-US",fields=mapOf("title" to "Updated")))
        var calls = 0
        ConsoleWorker(pg,false,permissions,StorePublisher(objects) { calls++; 500 to "" }).cycle()
        assertEquals(0,calls)
        assertEquals("BLOCKED",pg.transaction { it.workspace(org).find("releases",release).arr("targets").single().text("state") })
    }

    @Test fun queueRevalidatesPermitsAndNeverRepeatsAnAmbiguousSubmission() = database { pg,settings ->
        val web = WebReleases(pg,settings,permissions)
        fun queue(): Pair<UUID,Path> {
            val draft = web.create("test",cookie,null,project,WebDraft("2.1",targets=listOf(
                WebTarget(galaxy,build(galaxy).text("id"),"production"))))
            val release = checkedUuid(draft.text("id"))
            val target = draft.arr("targets").single()
            val snapshot = web.preflight("test",cookie,null,release)
            assertEquals("MANUAL",snapshot.arr("targets").single().text("mode"))
            val path = authorize(target,snapshot.text("snapshotHash"))
            val plan = web.preflight("test",cookie,null,release)
            assertFalse(plan.toString().contains(key))
            web.approve("test",cookie,null,release,checkedUuid(plan.text("id")),plan.text("hash"))
            val request = WebSubmit(plan.text("id"),plan.text("hash"),listOf(target.text("id")))
            assertEquals("CONFIRM_PRODUCTION",assertFailsWith<Problem> {
                web.webSubmit(cookie,null,"test",release,"key",request)
            }.code)
            web.webSubmit(cookie,null,"test",release,"key",request.copy(confirmProduction=true))
            return release to path
        }
        var calls = 0
        val publisher = StorePublisher(objects) { request ->
            calls++
            if (request.method()=="POST") throw java.io.IOException("synthetic timeout")
            samsung(request)
        }
        val worker = ConsoleWorker(pg,false,permissions,publisher)
        fun target(id: UUID) = pg.transaction { it.workspace(org).find("releases",id).arr("targets").single() }
        val (revoked,path) = queue()
        Files.delete(path)
        worker.cycle()
        assertEquals("MANUAL_ACTION_REQUIRED",target(revoked).text("state"))
        assertEquals(0,calls)
        val (first,_) = queue()
        worker.cycle()
        assertEquals(2,calls)
        assertEquals("MANUAL_ACTION_REQUIRED",target(first).text("state"))
        assertTrue(target(first).text("note").contains("GALAXY_REVIEW"))
        pg.transaction { it.execute("UPDATE deployment_jobs SET state='RUNNING',lease_until=now()-interval '1 minute' WHERE release_id=?",first) }
        worker.cycle()
        val (second,_) = queue()
        worker.cycle()
        assertEquals("MANUAL_ACTION_REQUIRED",target(second).text("state"))
        assertEquals(2,calls)
    }
}
