package com.mobimarkt.backend

import com.nimbusds.jose.*
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import java.net.URI
import java.net.http.HttpRequest
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.util.Date
import java.util.UUID
import kotlin.test.*
import org.junit.Assume.assumeTrue

class ConsoleAccountsTest {
    private val options = LoginOptions("https://identity.example/realm", "mobimarkt", "fixture",
        "https://mobimarkt.github.io")
    private val key by lazy { RSAKeyGenerator(2048).keyID("fixture").generate() }
    private var proof = listOf("pwd", "otp")
    private var verified = true
    private var subject = "one"
    private var nonce = ""
    private var secondsAgo = 0L

    @Test fun importedRealmRequiresEnrollmentAndTwoFreshFactors() {
        val realm = codec.parseToJsonElement(Files.readString(
            Path.of("../../deploy/identity/mobimarkt-realm.json"))).jsonObject
        assertTrue(realm.flag("verifyEmail"))
        assertEquals("totp",realm.text("otpPolicyType"))
        assertEquals("false",realm.text("otpPolicyCodeReusable"))
        val actions = realm.arr("requiredActions").filter { it.flag("enabled") && it.flag("defaultAction") }
        assertTrue(actions.map { it.text("providerId") }.containsAll(listOf("VERIFY_EMAIL","CONFIGURE_TOTP")))
        val browser = realm.arr("authenticationFlows").single { it.text("alias") == realm.text("browserFlow") }
        val steps = browser.arr("authenticationExecutions")
        assertTrue(steps.all { it.text("requirement") == "REQUIRED" })
        assertEquals(listOf("auth-username-password-form","auth-otp-form"),steps.map { it.text("authenticator") })
        val methods = steps.map { step -> realm.arr("authenticatorConfig").single {
            it.text("alias") == step.text("authenticatorConfig")
        }.obj("config").text("default.reference.value") }
        assertEquals(listOf("pwd","otp"),methods)
    }

    // Synthetic upstream responses. Signature verification, PostgreSQL and session lookup are real.
    private fun provider(request: HttpRequest): Pair<Int, String> {
        val issuer = options.issuer
        return 200 to when (request.uri().toString()) {
            "$issuer/.well-known/openid-configuration" -> """{"issuer":"$issuer","authorization_endpoint":"$issuer/authorize",
               "token_endpoint":"$issuer/token","jwks_uri":"$issuer/keys"}"""
            "$issuer/keys" -> JWKSet(key.toPublicJWK()).toString()
            "$issuer/token" -> {
                val now = Instant.now()
                val claims = JWTClaimsSet.Builder().issuer(issuer).audience(options.client).subject(subject)
                    .expirationTime(Date.from(now.plusSeconds(60))).issueTime(Date.from(now)).claim("nonce",nonce)
                    .claim("email_verified",verified).claim("email","test@example.org").claim("name","Test")
                    .claim("amr",proof).claim("auth_time",now.epochSecond-secondsAgo).build()
                val jwt = SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.keyID).build(), claims)
                jwt.sign(RSASSASigner(key))
                """{"id_token":"${jwt.serialize()}"}"""
            }
            else -> error("Unexpected network request")
        }
    }

    private fun database(block: (Pg,Settings,ConsoleAuth)->Unit) {
        val dbUrl = System.getenv("MOBIMARKT_TEST_DATABASE_URL")
        assumeTrue(!dbUrl.isNullOrBlank())
        val schema = "account_" + UUID.randomUUID().toString().replace("-", "")
        val base = Settings(dbUrl!!,"https://console.example",8180,"127.0.0.1",false,Path.of("unused"))
        Pg(base).use { admin ->
            admin.transaction { it.execute("CREATE SCHEMA $schema") }
            try {
                val settings = base.copy(databaseUrl=dbUrl + (if ('?' in dbUrl) "&" else "?") + "currentSchema=$schema")
                Pg(settings).use { pg ->
                    pg.migrate()
                    block(pg,settings,ConsoleAuth(pg,settings,options,::provider))
                }
            } finally {
                admin.transaction { it.execute("DROP SCHEMA $schema CASCADE") }
            }
        }
    }

    private fun attempt(auth:ConsoleAuth, action:String="login", next:String="/workspace"):String {
        val (state,url) = auth.begin(options.pages,next,action,"127.0.0.1", "test@example.org", "individual", "Test User")
        val query = parseQueryString(URI(url).rawQuery)
        assertEquals(if (action == "register") "create" else "login",query["prompt"])
        assertEquals("0",query["max_age"])
        assertEquals("S256",query["code_challenge_method"])
        nonce = query["nonce"]!!
        return state
    }

    @Test fun onlyTrustedFormsCanStartLoginAndCallbacksAreSingleUse() = database { pg,settings,auth ->
        testApplication {
            application { mobimarkt(settings,MobileService(pg,settings),WebReleases(pg,settings),WebProjects(pg,settings),pg,auth) }
            val http = createClient { followRedirects = false }
            suspend fun start(origin:String=options.pages, action:String="login") = http.post("/auth/start") {
                header(HttpHeaders.Origin,origin)
                contentType(ContentType.Application.FormUrlEncoded)
                setBody("action=$action&email=test%40example.org&accountType=individual&fullName=Test")
            }
            assertEquals(404,http.get("/auth/login").status.value)
            assertEquals(403,start("https://other.github.io").status.value)
            assertEquals(400,start(action="").status.value)
            assertEquals(400,start(action="unknown").status.value)
            assertTrue(pg.transaction { it.query("SELECT state_hash FROM oidc_attempts"){1}.isEmpty() })
            val response = start(action="resume")
            assertEquals(200,response.status.value)
            val cookie = response.setCookie().single()
            assertTrue(cookie.httpOnly && cookie.secure && cookie.name=="mobimarkt_oidc")
            assertEquals(0,pg.transaction { it.query("SELECT * FROM sessions"){1}.size })
            val redirect = response.bodyAsText().substringAfter("url=").substringBefore("\"").replace("&amp;","&")
            val query = parseQueryString(URI(redirect).rawQuery)
            nonce = query["nonce"]!!
            val callback = "/auth/callback?state=" + query["state"] + "&code=fixture"
            val login = http.get(callback) { cookie(cookie.name,cookie.value) }
            assertTrue(login.headers[HttpHeaders.Location].orEmpty().endsWith("/projects"))
            val session = login.setCookie().single { it.name == "mobimarkt_session" }
            assertTrue(session.httpOnly && session.secure)
            val replay = http.get(callback) { cookie(cookie.name,cookie.value) }
            assertTrue(replay.setCookie().none { it.name == "mobimarkt_session" })
            assertEquals(1,pg.transaction { it.query("SELECT * FROM sessions"){1}.size })
        }
    }

    @Test fun localLoginAndSignupStayBoundToTheRequestedEmailAndDestination() = database { pg,settings,auth ->
        assertEquals("EMAIL",assertFailsWith<Problem>{
            auth.begin(settings.origin,"/workspace","login","localhost")
        }.code)
        val (state, url) = auth.begin(settings.origin,"/mobile/connect","login","localhost","other@example.org")
        nonce = parseQueryString(URI(url).rawQuery)["nonce"]!!
        val failure = assertFailsWith<LoginNotice> { auth.callback(state,state,"code") }
        assertEquals("PROFILE_MISMATCH",failure.code)
        assertTrue(failure.mobile)
        assertTrue(pg.transaction { it.query("SELECT * FROM sessions"){1}.isEmpty() })
        val login = attempt(auth,next="/mobile/connect")
        proof = listOf("pwd")
        val missing = assertFailsWith<LoginNotice>{auth.callback(login,login,"code")}
        assertEquals("MFA_REQUIRED",missing.code)
        assertTrue(missing.mobile)
    }

    @Test fun enrollmentExpiryAndOriginChecksApplyToBothForms() = database { pg,settings,auth ->
        val state = attempt(auth,"register")
        assertFailsWith<Problem> { auth.callback(state,"unrelated","code") }
        pg.transaction { it.execute("UPDATE oidc_attempts SET expires=now()-interval '1 minute'") }
        assertEquals("LOGIN_EXPIRED",assertFailsWith<Problem> { auth.callback(state,state,"code") }.code)
        for (origin in listOf(null,"null","https://other.example",settings.origin+".example"))
            assertEquals(403,assertFailsWith<Problem>{
                auth.begin(origin,"/workspace","register","peer","test@example.org","individual","Test User")
            }.status)
        assertTrue(pg.transaction { it.query("SELECT * FROM pending_profiles"){1}.isEmpty() })
    }

    @Test fun loginAndRegistrationShareAPerPeerLimit() = database { pg,_,auth ->
        repeat(30) { auth.begin(options.pages,"/workspace","login","192.0.2.1","test@example.org") }
        assertEquals(429, assertFailsWith<Problem> {
            auth.begin(options.pages,"/workspace","register","192.0.2.1","test@example.org","individual","Test")
        }.status)
        auth.begin(options.pages,"/workspace","register","192.0.2.2","test@example.org","individual","Test")
        assertEquals(31, pg.transaction { it.query("SELECT state_hash FROM oidc_attempts"){1}.size })
    }

    @Test fun registrationPasswordOnlyStaleAndReplayedProofNeverCreateSessions() = database { pg,_,auth ->
        fun reject(reason:String, state:String=attempt(auth)) {
            assertEquals(reason,assertFailsWith<Problem>{ auth.callback(state,state,"code") }.code)
            assertEquals("LOGIN_EXPIRED",assertFailsWith<Problem>{ auth.callback(state,state,"code") }.code)
        }
        val registering = attempt(auth,"register")
        val challenge = assertIs<VerifyRegistration>(auth.callback(registering,registering,"code"))
        assertTrue(auth.pending(challenge.state))
        assertFalse(auth.pending(registering))
        reject("LOGIN_EXPIRED", registering)
        proof = listOf("pwd")
        reject("MFA_REQUIRED")
        proof = listOf("otp")
        reject("MFA_REQUIRED")
        proof = listOf("pwd","otp")
        secondsAgo=3600
        reject("MFA_REQUIRED")
        secondsAgo=0
        verified=false
        reject("EMAIL_REQUIRED")
        verified=true
        val state=attempt(auth)
        nonce="invalid"
        reject("TOKEN_CLAIMS",state)
        assertTrue(pg.transaction { it.query("SELECT * FROM sessions"){1}.isEmpty() })
        assertTrue(pg.transaction { it.query("SELECT * FROM console_accounts"){1}.isEmpty() })
    }

    @Test fun companyIsBoundToVerifiedSubjectAndRequiresFreshMfa() = database { pg,settings,auth ->
        fun register(company: String) = auth.begin(options.pages,"/workspace","register","127.0.0.1",
            "test@example.org","company","Ada Test",company)
        assertEquals("PROFILE", assertFailsWith<Problem>{register("")}.code)
        val (state, url) = register("Example Studio")
        val params = parseQueryString(URI(url).rawQuery)
        nonce = params["nonce"]!!
        assertEquals("test@example.org", params["login_hint"])
        val verify = assertIs<VerifyRegistration>(auth.callback(state,state,"code"))
        val second = parseQueryString(URI(verify.url).rawQuery)
        assertEquals("login", second["prompt"])
        assertNotEquals(params["nonce"],second["nonce"])
        assertNotEquals(params["code_challenge"],second["code_challenge"])
        assertNotEquals(state,verify.state)
        assertNoAccounts(pg)
        val data = ConsoleData(pg, settings, auth)
        nonce = second["nonce"]!!
        val verified = assertIs<SignedIn>(auth.callback(verify.state, verify.state, "code"))
        assertFalse(auth.pending(verify.state))
        assertEquals("Example Studio",data.session(verified.token,null).obj("profile").text("company"))
        val login = attempt(auth)
        val again = assertIs<SignedIn>(auth.callback(login,login,"code"))
        assertEquals("Example Studio",data.session(again.token,null).obj("profile").text("company"))
    }

    private fun assertNoAccounts(pg: Pg) {
        pg.transaction { db ->
            for (table in listOf("console_accounts","workspaces","sessions","pending_profiles","mobile_grants"))
                assertEquals(0, db.query("SELECT COUNT(*) FROM $table"){it.getInt(1)}.single(), table)
        }
    }

    @Test fun failedEnrollmentIsConsumedAndLoginCannotProvisionAnAccount() = database { pg,_,auth ->
        for (methods in listOf(listOf("pwd"),listOf("otp"),emptyList(),listOf("pwd","sms"))) {
            val first = attempt(auth, "register")
            val verify = assertIs<VerifyRegistration>(auth.callback(first,first,"code"))
            nonce = parseQueryString(URI(verify.url).rawQuery)["nonce"]!!
            proof = methods
            assertEquals("SETUP_INCOMPLETE",assertFailsWith<LoginNotice>{
                auth.callback(verify.state,verify.state,"code")
            }.code)
            assertFalse(auth.pending(verify.state))
            proof = listOf("pwd","otp")
            assertEquals("LOGIN_EXPIRED",assertFailsWith<Problem>{
                auth.callback(verify.state,verify.state,"code")
            }.code)
            assertNoAccounts(pg)
        }
        val login = attempt(auth)
        assertEquals("SETUP_INCOMPLETE",assertFailsWith<LoginNotice>{auth.callback(login,login,"code")}.code)
        assertNoAccounts(pg)
    }

    @Test fun anotherIdentityWithTheSameEmailCannotCompleteEnrollment() = database { pg,_,auth ->
        val start = attempt(auth,"register")
        val verify = assertIs<VerifyRegistration>(auth.callback(start,start,"code"))
        nonce = parseQueryString(URI(verify.url).rawQuery)["nonce"]!!
        subject = "different"
        assertEquals("PROFILE_MISMATCH", assertFailsWith<LoginNotice>{
            auth.callback(verify.state,verify.state,"code")
        }.code)
        assertNoAccounts(pg)
    }

    @Test fun cancellationAndExpiryRemoveEnrollmentData() = database { pg,settings,auth ->
        val canceled = attempt(auth, "register")
        assertEquals("CANCELED", assertFailsWith<LoginNotice>{ auth.callback(canceled,canceled,null) }.code)
        assertFalse(auth.pending(canceled))
        val state = attempt(auth,"register")
        testApplication {
            application { mobimarkt(settings,MobileService(pg,settings),WebReleases(pg,settings),WebProjects(pg,settings),pg,auth) }
            val http = createClient { followRedirects = false }
            suspend fun cancel(origin: String) = http.post("/auth/cancel") {
                header(HttpHeaders.Origin, origin)
                cookie("mobimarkt_oidc", state)
            }
            assertEquals(403,cancel("https://other.example").status.value)
            assertTrue(auth.pending(state))
            val response = cancel(settings.origin)
            assertEquals(303,response.status.value)
            assertEquals("/sign-in?notice=canceled",response.headers[HttpHeaders.Location])
            assertFalse(auth.pending(state))
        }
        val stale = attempt(auth,"register")
        pg.transaction { it.execute("UPDATE oidc_attempts SET expires=now()-interval '1 second'") }
        auth.expireAttempts()
        assertFalse(auth.pending(stale))
        assertTrue(pg.transaction { it.query("SELECT 1 FROM oidc_attempts"){1}.isEmpty() })
        assertNoAccounts(pg)
    }

    @Test fun inventoryIsIsolatedAndRelinkingPreservesListingEdits() = database { pg,settings,auth ->
        val data=ConsoleData(pg,settings,auth)
        fun signIn(who: String):String {
            subject = who
            val state = attempt(auth,"resume")
            return assertIs<SignedIn>(auth.callback(state,state,"code")).token
        }
        val owner = signIn("owner")
        val other = signIn("other")
        val home = data.session(owner,null).text("home")
        val play = "GOOGLE_PLAY"
        val galaxy = "SAMSUNG_GALAXY"
        val pkg = "org.example.notes"
        val app = StoreApp(pkg,"Notes",pkg,"DRAFT",mapOf("closed" to "20"))
        val list = StoreImport(listOf(app))
        assertFailsWith<Problem> { data.importInventory(owner,home,play,list) }
        data.connection(owner,home,play,"Team")
        assertFailsWith<Problem> { data.importInventory(other,home,play,list) }
        assertEquals(1,data.importInventory(owner,home,play,list).number("count"))
        assertFailsWith<Problem> { data.importInventory(owner,home,play,StoreImport(listOf(app,app))) }
        assertFailsWith<Problem> { validateApps(play,listOf(app.copy(channels=mapOf("external" to "")))) }
        val selected = InventorySelection(play,pkg)
        assertFailsWith<Problem> { data.inventoryProject(other,home,selected) }
        val project = data.inventoryProject(owner,home,selected)
        assertFailsWith<Problem> { data.inventoryProject(owner,home,selected) }
        WebProjects(pg,settings).listing(home,owner,null,checkedUuid(project.text("id")),1,
            WebListingEdit("en-US",fields=mapOf("title" to "Edited notes")))
        data.connection(owner,home,galaxy,"Team")
        data.importInventory(owner,home,galaxy,StoreImport(listOf(StoreApp("001","Android notes",""))))
        assertFailsWith<Problem> { data.inventoryProject(owner,home,InventorySelection(galaxy,"001")) }
        val linked = data.inventoryProject(owner,home,InventorySelection(galaxy,"001",pkg))
        assertEquals(project.text("id"),linked.text("id"))
        assertEquals("Edited notes",linked.obj("listing").obj("en-US").text("title"))
        assertEquals(2,linked.obj("storeApps").size)
        data.connection(owner,home,play,"Another account")
        val ws = data.workspace(owner,home)
        assertEquals(setOf(galaxy),ws.obj("inventory").keys)
        assertEquals(1,ws.arr("projects").size)
    }

    @Test fun personalListingsPersistWithoutCrossAccountAccessEvenWithEqualEmails() = database { pg,settings,auth ->
        val data=ConsoleData(pg,settings,auth)
        val projects=WebProjects(pg,settings)
        fun login(user:String,destination:String="https://other.example/"):Pair<String,String>{
            subject=user
            val state=attempt(auth,"resume",next=destination)
            val result=assertIs<SignedIn>(auth.callback(state,state,"code"))
            return result.token to result.destination
        }
        val (cookie,redirect) = login("one")
        val home=data.session(cookie,null).text("home")
        assertTrue(home.isNotBlank())
        assertEquals("/w/$home/projects",redirect)
        assertTrue(data.workspace(cookie,home).arr("projects").isEmpty())
        val id=checkedUuid(projects.create(home,cookie,null,ProjectEdit("My app","org.example.app")).text("id"))
        projects.listing(home,cookie,null,id,1,WebListingEdit("en-US",store="GOOGLE_PLAY",overrides=mapOf("title" to "Private title")))
        val (other,_) = login("two")
        assertNotEquals(home,data.session(other,null).text("home"))
        assertFailsWith<Problem>{data.workspace(other,home)}
        assertFailsWith<Problem>{projects.listing(home,other,null,id,2,WebListingEdit("en-US",fields=emptyMap()))}
        auth.logout(cookie)
        assertEquals(401,assertFailsWith<Problem>{data.workspace(cookie,home)}.status)
        val (again,mobile) = login("one","/mobile/connect")
        assertEquals("/mobile/connect",mobile)
        assertEquals(home,data.session(again,null).text("home"))
        assertEquals("Private title",data.workspace(again,home).arr("projects").single().obj("overrides").obj("GOOGLE_PLAY/en-US").text("title"))
    }
}
