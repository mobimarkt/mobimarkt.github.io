package com.mobimarkt.backend

import com.mobimarkt.contracts.MobileJson
import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Playwright
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration
import java.util.UUID
import java.util.regex.Pattern
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue

class PlatformSmokeTest {
    private lateinit var origin: String
    private lateinit var pg: Pg
    private var stop: () -> Unit = {}

    @org.junit.Before fun startTestServer() {
        val url = System.getenv("MOBIMARKT_TEST_DATABASE_URL")
        assumeTrue(!url.isNullOrBlank())
        val schema = "smoke_" + UUID.randomUUID().toString().replace("-", "")
        val host = "127.0.0.1"
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName(host)).use { it.localPort }
        origin = "http://$host:$port"
        val base = Settings(url!!, origin, port, host, true, Path.of("../web/build/dist/js/productionExecutable").toAbsolutePath().normalize())
        val settings = base.copy(databaseUrl=url + (if ('?' in url) "&" else "?") + "currentSchema=$schema")
        Pg(base).use { db -> db.transaction { it.execute("CREATE SCHEMA $schema") } }
        pg = Pg(settings)
        val server = io.ktor.server.engine.embeddedServer(io.ktor.server.netty.Netty, port = port, host = host) {
            mobimarkt(settings, MobileService(pg,settings), WebReleases(pg,settings), WebProjects(pg,settings), pg)
        }
        stop = {
            server.stop(100, 2000)
            pg.close()
            Pg(base).use { db -> db.transaction { it.execute("DROP SCHEMA $schema CASCADE") } }
        }
        pg.migrate()
        server.start(wait = false)
    }

    @org.junit.After fun cleanup() = stop()

    private val http=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()

    @Test fun kotlinWebClientInBrowser(){
        val edge=System.getenv("MOBIMARKT_BROWSER_EXECUTABLE")
        assumeTrue(!edge.isNullOrBlank())
        Playwright.create().use{pw->
            pw.chromium().launch(BrowserType.LaunchOptions().setExecutablePath(Path.of(edge!!)).setHeadless(true)).use{ browser->
                val context=browser.newContext(Browser.NewContextOptions().setViewportSize(390,844).setLocale("tr-TR"))
                val page=context.newPage()
                val browserErrors=mutableListOf<String>()
                page.onPageError{browserErrors.add(it)}
                page.navigate(origin+"/")
                assertThat(page.locator("h1")).hasText("Mobimarkt Console")
                assertEquals("tr",page.locator("html").getAttribute("lang"))
                assertThat(page.locator(".guest-link, a[href='/demo']")).hasCount(0)
                assertThat(page.locator(".account-submit")).isDisabled()
                assertEquals(404,call("/auth/demo","POST").statusCode())
                assertEquals(404,call("/demo").statusCode())
                assertEquals(390, (page.evaluate("document.documentElement.scrollWidth") as Number).toInt())
                page.navigate(origin+"/about")
                page.getByText("Bir kez hazırla.",com.microsoft.playwright.Page.GetByTextOptions().setExact(false)).first().waitFor()
                assertEquals("tr",page.locator("html").getAttribute("lang"))
                page.navigate(origin+"/pricing")
                page.getByText("Her yayın ekibine uygun planlar").waitFor()
                assertEquals("TRY",page.getByLabel("Para birimi").inputValue())
                page.getByLabel("Billing period").selectOption("year")
                assertThat(page.locator(".plan.highlight .amount")).containsText(Pattern.compile("2\\.?790"))
                page.getByLabel("Language").selectOption("en")
                val (token, slug) = pg.fixture()
                context.addCookies(listOf(com.microsoft.playwright.options.Cookie("mobimarkt_session", token).setUrl(origin)))
                page.navigate("$origin/w/$slug")
                page.getByRole(com.microsoft.playwright.options.AriaRole.HEADING,
                    com.microsoft.playwright.Page.GetByRoleOptions().setName("Release workspace")).waitFor()
                page.locator("aside").getByText("Projects").click()
                assertThat(page.locator(".inventory-row")).hasCount(8)
                page.locator(".store-filters").getByText("Google Play").click()
                assertThat(page.locator(".inventory-row")).hasCount(1)
                page.locator(".row-action").getByText("Releases").click()
                assertThat(page.locator(".channel")).hasCount(4)
                page.locator(".channel").nth(1).getByText("Prepare release").click()
                assertThat(page.locator(".draft-target").first().locator("select").last()).hasValue("closed")
                page.locator(".draft-editor").getByLabel("Version").fill("2.7.0")
                page.locator(".draft-target").first().locator("select").first().selectOption(
                    com.microsoft.playwright.options.SelectOption().setLabel("studio-notes.apk"))
                assertThat(page.locator(".draft-editor").getByText("Save draft")).isDisabled()
                page.getByLabel("Closed track ID").fill("qa-team")
                assertThat(page.locator(".suggest")).containsText("Samsung Galaxy Store")
                page.locator(".suggest").getByText("Samsung Galaxy Store").click()
                page.locator(".draft-editor").getByText("Save draft").click()
                page.locator(".workspace-body").getByText("closed · DRAFT").waitFor()
                page.getByText("Run preflight").click()
                assertThat(page.locator(".release-target").first()).containsText("qa-team")
                assertThat(page.locator(".release-target").first()).containsText("Simulation")
                page.getByText("Approve plan").click()
                page.getByText("Queue approved targets").waitFor()
                page.locator("aside").getByText("Projects").click()
                page.locator(".row-action").first().getByText("Overview").click()
                page.getByText("Screenshot studio",com.microsoft.playwright.Page.GetByTextOptions().setExact(true)).click()
                assertThat(page.getByLabel("Provider")).hasValue("openai")
                val upload = page.getByLabel("Upload capture")
                assertThat(upload).isEnabled()
                val saved = page.waitForResponse({ response ->
                    response.request().method() == "POST" && response.url().contains("/files?name=")
                }) {
                    upload.setInputFiles(Path.of("../web/src/jsMain/resources/brand/mobimarkt-mark.png"))
                }
                assertEquals(201, saved.status(), saved.statusText())
                page.getByText("File saved.").waitFor()
                page.getByLabel("Art direction prompt").fill("Deep violet atmospheric gradient")
                page.getByText("Generate draft",com.microsoft.playwright.Page.GetByTextOptions().setExact(true)).click()
                page.getByText("Screenshot draft generated.").waitFor()
                page.getByText("I confirm this shows the app in use.").click()
                page.getByText("Assign to slot",com.microsoft.playwright.Page.GetByTextOptions().setExact(true)).click()
                page.getByText("Screenshot assigned.").waitFor()
                assertTrue(page.getByText("Reviewed screenshots").isVisible)

                page.locator("aside").getByText("Projects").click()
                page.getByText("New project", com.microsoft.playwright.Page.GetByTextOptions().setExact(true)).click()
                page.getByLabel("Project name").fill("Store setup fixture")
                page.getByLabel("Android package").fill("com.example.storesetup")
                page.getByLabel("iOS bundle ID").fill("com.example.storesetup.ios")
                page.getByText("Create", com.microsoft.playwright.Page.GetByTextOptions().setExact(true)).click()
                page.locator(".tab-list").getByText("Publishing dashboard").click()
                assertThat(page.locator("progress")).hasAttribute("value", "0")
                page.locator(".pd-step").first().click()
                page.locator("dialog input").fill("https://example.org/privacy")
                page.locator("dialog .pd-buttons").getByText("Mark complete").click()
                assertThat(page.locator("progress")).hasAttribute("value", "1")
                page.reload()
                assertThat(page.locator("progress")).hasAttribute("value", "1")
                page.locator(".tab-list").getByText("Store mapping").click()

                val play = page.locator("article").filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("Google Play"))
                play.getByText("Set up app record").click()
                assertThat(play.getByText("com.example.storesetup", com.microsoft.playwright.Locator.GetByTextOptions().setExact(true))).isVisible()
                assertThat(play.locator("a")).hasAttribute("href", "https://play.google.com/console")
                assertThat(play.getByLabel("Provider app ID")).hasValue("")

                val apple = page.locator("article").filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("Apple App Store"))
                apple.getByText("Set up app record").click()
                assertThat(apple.getByText("com.example.storesetup.ios", com.microsoft.playwright.Locator.GetByTextOptions().setExact(true))).isVisible()
                assertThat(apple.locator("a")).hasAttribute("href", "https://appstoreconnect.apple.com/")
                assertThat(apple.getByLabel("Provider app ID")).hasValue("")
                for (name in listOf("Samsung Galaxy Store","Huawei AppGallery","Xiaomi GetApps","OPPO App Market","Vivo App Store","HONOR App Market")) {
                    val card = page.locator("article").filter(com.microsoft.playwright.Locator.FilterOptions().setHasText(name))
                    card.getByText("Set up app record").click()
                    assertThat(card.locator("code")).hasText("com.example.storesetup")
                    assertThat(card.locator("li")).hasCount(2)
                }
                assertTrue(browserErrors.isEmpty(),browserErrors.joinToString("\n"))
            }
        }
    }

    @Test fun plannerChecksOriginMembershipProjectAndRevision() {
        val (token, slug) = pg.fixture()
        val cookie = "mobimarkt_session=$token"
        val base = "/api/console/workspaces/$slug"
        val org = body(call(base, cookie = cookie))
        val project = org.arr("projects").single()
        val id = project.text("id")
        val url = "$base/projects/$id/planner"
        val answer = """{"setup":{"GOOGLE_PLAY":{"ads":{"complete":true}}}}"""
        assertEquals(401, call(url, "PUT", answer).statusCode())
        assertEquals(403, call(url, "PUT", answer, cookie, host = "https://invalid.example").statusCode())
        val other = "mobimarkt_session=" + pg.fixture().first
        assertEquals(404, call(url, "PUT", answer, other).statusCode())
        assertEquals(404, call("$base/projects/${UUID.randomUUID()}/planner", "PUT", answer, cookie).statusCode())
        assertEquals(422, call(url, "PUT", answer.replace("GOOGLE_PLAY", "UNKNOWN"), cookie).statusCode())
        assertEquals(200, call(url, "PUT", answer, cookie).statusCode())
        assertEquals(409, call(url, "PUT", answer, cookie).statusCode())
        val saved = body(call(base, cookie = cookie))
        assertEquals(1, saved.obj("planners").obj(id).number("revision"))
        assertEquals(project, saved.arr("projects").single())
        assertEquals(org["releases"], saved["releases"])
    }

    @Test fun mobilePairingAllowsOnlyTextAndWebCanQueueApprovedRelease(){
        val (session, slug) = pg.fixture()
        val cookie = "mobimarkt_session=$session"
        val org=body(call("/api/console/workspaces/$slug",cookie=cookie))
        val project=org.arr("projects").single()
        val build=org.arr("files").first{it.text("format")=="AAB"}
        val pair=body(call("/api/mobile/v1/pair/start","POST", """{"deviceName":"Android smoke fixture"}"""))
        val approvalRequest=buildJsonObject{put("workspaceId",org.text("id"));put("userCode",pair.text("userCode"))}.toString()
        assertEquals(403,call("/api/mobile/v1/pair/confirm","POST",approvalRequest,cookie,host="https://invalid.example").statusCode())
        assertEquals(200,call("/api/mobile/v1/pair/confirm","POST",approvalRequest,cookie).statusCode())
        val poll=buildJsonObject{put("deviceCode",pair.text("deviceCode"))}.toString()
        val token=body(call("/api/mobile/v1/pair/poll","POST",poll)).text("accessToken")
        assertTrue(token.startsWith("mb_"))
        assertEquals(400,call("/api/mobile/v1/pair/poll","POST",poll).statusCode())
        assertEquals(404,call("/api/mobile/v1/uploads","POST","{}",bearer=token).statusCode())
        assertEquals(401,call("/api/console/workspaces/$slug/projects/${project.text("id")}/files?name=a.apk","POST","{}",bearer=token).statusCode())
        val edit="/api/mobile/v1/projects/${project.text("id")}/listing/en-US"
        val scopes = body(call("/api/mobile/v1/session",bearer=token))["scopes"]!!.jsonArray
        assertEquals(setOf("read","metadata"),scopes.map{it.jsonPrimitive.content}.toSet())
        val rev = mapOf("If-Match" to "1")
        for (field in listOf("store","android","privacy","support","keywords","subtitle","buildId","track","storeApps")) {
            assertEquals(400,call(edit,"PATCH","""{"$field":"Forbidden"}""",bearer=token,headers=rev).statusCode())
        }
        assertEquals(422,call(edit,"PATCH","""{"title":"  "}""",bearer=token,headers=rev).statusCode())
        val saved = call(edit,"PATCH","""{"title":"New title","description":"Updated","summary":"About","notes":"Fixes"}""",bearer=token,headers=rev)
        assertEquals(200,saved.statusCode())
        assertEquals("New title",body(saved).text("title"))
        assertEquals("Updated",body(call(edit,bearer=token)).text("description"))
        assertEquals(409,call(edit,"PATCH","""{"description":"Stale"}""",bearer=token,headers=mapOf("If-Match" to "1")).statusCode())
        val web="/api/v1/organizations/$slug"
        val draft=body(call("$web/projects/${project.text("id")}/releases","POST",buildJsonObject{
            put("version","9.9.0");put("notes","Internal smoke")
            put("targets",buildJsonArray{add(buildJsonObject{put("store","GOOGLE_PLAY");put("buildId",build.text("id"));put("track","internal")})})
        }.toString(),cookie))
        val release=draft.text("id")
        val native="/api/mobile/v1/releases/$release"
        assertEquals(200,call("$native/notes","PATCH","""{"notes":"Edited on mobile"}""",bearer=token,headers=rev).statusCode())
        assertEquals(400,call("$native/notes","PATCH","""{"version":"3","notes":"no"}""",bearer=token,headers=rev).statusCode())
        val plan=body(call("$web/releases/$release/preflight","POST","{}",cookie))
        val submit=buildJsonObject{
            put("planId",plan.text("id"));put("planHash",plan.text("hash"))
            put("targetIds",JsonArray(draft.arr("targets").map{JsonPrimitive(it.text("id"))}))
        }.toString()
        val idem=mapOf("Idempotency-Key" to UUID.randomUUID().toString())
        assertEquals(404,call("$native/submit","POST",submit,bearer=token,headers=idem).statusCode())
        assertEquals(200,call("$web/releases/$release/plans/${plan.text("id")}/approve","POST",
            buildJsonObject{put("planHash",plan.text("hash"))}.toString(),cookie).statusCode())
        assertEquals(404,call("$native/submit","POST",submit,bearer=token,headers=idem).statusCode())
        val deploy = "$web/releases/$release/deploy"
        assertEquals(401,call(deploy,"POST",submit,bearer=token,headers=idem).statusCode())
        val queued=call(deploy,"POST",submit,cookie=cookie,headers=idem)
        assertEquals(202,queued.statusCode())
        assertEquals(body(queued).text("operationId"),body(call(deploy,"POST",submit,cookie=cookie,headers=idem)).text("operationId"))
        assertEquals(409,call("$native/notes","PATCH","""{"notes":"Locked"}""",bearer=token,headers=mapOf("If-Match" to "2")).statusCode())
        var submitted=false
        repeat(20){
            if(body(call(native,bearer=token)).arr("targets").first().text("state")=="SUBMITTED"){submitted=true;return@repeat}
            Thread.sleep(150)
        }
        assertTrue(submitted)
        pg.transaction { db ->
            val workspace = db.workspace(slug,true)
            val viewer = workspace.arr("members").single().with("role" to JsonPrimitive("VIEWER"))
            db.saveWorkspace(workspace.with("members" to JsonArray(listOf(viewer))))
        }
        assertEquals(JsonArray(listOf(JsonPrimitive("read"))),body(call("/api/mobile/v1/session",bearer=token))["scopes"])
        assertEquals(200,call(edit,bearer=token).statusCode())
        assertEquals(403,call(edit,"PATCH","""{"title":"Denied"}""",bearer=token,headers=mapOf("If-Match" to "2")).statusCode())
        assertEquals(403,call("$native/notes","PATCH","""{"notes":"Denied"}""",bearer=token,headers=rev).statusCode())
        val devices=MobileJson.parseToJsonElement(call("/api/mobile/v1/workspaces/${org.text("id")}/devices",cookie=cookie).body()).jsonArray
        val device=assertNotNull(devices.firstOrNull()).jsonObject.text("id")
        assertEquals(200,call("/api/mobile/v1/workspaces/${org.text("id")}/devices/$device","DELETE",cookie=cookie).statusCode())
        assertEquals(401,call("/api/mobile/v1/session",bearer=token).statusCode())
    }
    private fun body(response:HttpResponse<String>)=MobileJson.parseToJsonElement(response.body()).jsonObject
    private fun call(path:String,method:String="GET",body:String?=null,cookie:String?=null,bearer:String?=null,headers:Map<String,String> = emptyMap(),host:String?=origin):HttpResponse<String>{
        val builder=HttpRequest.newBuilder(URI(origin+path)).timeout(Duration.ofSeconds(30))
        if(host!=null)builder.header("Origin",host)
        cookie?.let{builder.header("Cookie",it)}
        bearer?.let{builder.header("Authorization","Bearer $it")}
        headers.forEach{(key,value)->builder.header(key,value)}
        if(body!=null)builder.header("Content-Type","application/json")
        builder.method(method,if(body==null)HttpRequest.BodyPublishers.noBody()else HttpRequest.BodyPublishers.ofString(body))
        return http.send(builder.build(),HttpResponse.BodyHandlers.ofString())
    }
}
