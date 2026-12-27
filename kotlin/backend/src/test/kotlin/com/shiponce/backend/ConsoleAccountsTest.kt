package com.shiponce.backend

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
import java.nio.file.Path
import java.time.Instant
import java.util.Date
import java.util.UUID
import kotlin.test.*
import org.junit.Assume.assumeTrue

class ConsoleAccountsTest {
    private val options = LoginOptions("https://identity.example/realm", "shiponce", "fixture",
        "https://shiponce.github.io")
    private val key by lazy { RSAKeyGenerator(2048).keyID("fixture").generate() }
    private var proof = listOf("pwd", "otp")
    private var verified = true
    private var subject = "one"
    private var nonce = ""
    private var secondsAgo = 0L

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
        val dbUrl = System.getenv("SHIPONCE_TEST_DATABASE_URL")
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
            application { shiponce(settings,MobileService(pg,settings),WebReleases(pg,settings),WebProjects(pg,settings),pg,auth) }
            val http = createClient { followRedirects = false }
            suspend fun start(origin:String=options.pages, action:String="login") = http.post("/auth/start") {
                header(HttpHeaders.Origin,origin)
                contentType(ContentType.Application.FormUrlEncoded)
                setBody("action=$action")
            }
            assertEquals(404,http.get("/auth/login").status.value)
            assertEquals(403,start("https://other.github.io").status.value)
            assertEquals(400,start(action="").status.value)
            assertEquals(400,start(action="unknown").status.value)
            assertTrue(pg.transaction { it.query("SELECT state_hash FROM oidc_attempts"){1}.isEmpty() })
            val response = start()
            assertEquals(200,response.status.value)
            val cookie = response.setCookie().single()
            assertTrue(cookie.httpOnly && cookie.secure && cookie.name=="shiponce_oidc")
            assertEquals(0,pg.transaction { it.query("SELECT * FROM sessions"){1}.size })
            val redirect = response.bodyAsText().substringAfter("url=").substringBefore("\"").replace("&amp;","&")
            val query = parseQueryString(URI(redirect).rawQuery)
            nonce = query["nonce"]!!
            val callback = "/auth/callback?state=" + query["state"] + "&code=fixture"
            val login = http.get(callback) { cookie(cookie.name,cookie.value) }
            assertTrue(login.headers[HttpHeaders.Location].orEmpty().endsWith("/projects"))
            val session = login.setCookie().single { it.name == "shiponce_session" }
            assertTrue(session.httpOnly && session.secure)
            val replay = http.get(callback) { cookie(cookie.name,cookie.value) }
            assertTrue(replay.setCookie().none { it.name == "shiponce_session" })
            assertEquals(1,pg.transaction { it.query("SELECT * FROM sessions"){1}.size })
        }
    }

    @Test fun loginAndRegistrationShareAPerPeerLimit() = database { pg,_,auth ->
        repeat(30) { auth.begin(options.pages,"/workspace","login","192.0.2.1") }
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
        reject("REGISTERED",attempt(auth,"register"))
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
        assertEquals("REGISTERED",assertFailsWith<Problem>{auth.callback(state,state,"code")}.code)
        val data = ConsoleData(pg, settings, auth)
        fun profile(who:String):String {
            subject = who
            val login = attempt(auth)
            val session = data.session(auth.callback(login,login,"code").first,null)
            return session.obj("profile").text("company")
        }
        assertEquals("",profile("other"))
        assertEquals("Example Studio",profile("one"))
        assertEquals("Example Studio",profile("one"))
    }

    @Test fun personalListingsPersistWithoutCrossAccountAccessEvenWithEqualEmails() = database { pg,settings,auth ->
        val data=ConsoleData(pg,settings,auth)
        val projects=WebProjects(pg,settings)
        fun login(user:String,destination:String="https://other.example/"):Pair<String,String>{
            subject=user
            val state=attempt(auth,next=destination)
            return auth.callback(state,state,"code")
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
