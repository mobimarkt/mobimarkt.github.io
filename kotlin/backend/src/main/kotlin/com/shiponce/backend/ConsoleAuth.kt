package com.shiponce.backend

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jwt.SignedJWT
import kotlinx.serialization.json.*
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.sql.Connection
import java.time.Duration
import java.time.Instant
import java.util.Base64

internal val network = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
    .connectTimeout(Duration.ofSeconds(10)).build()

internal data class Browser(val subject: String, val name: String, val demo: Boolean, val email: String)

private val browserTokenPattern = Regex("^[A-Za-z0-9_-]{43}$")

internal fun Connection.browserOrNull(raw: String?, settings: Settings): Browser? {
    if (raw == null || !browserTokenPattern.matches(raw)) return null
    return query(
        """SELECT subject,name,demo,email FROM sessions WHERE token_hash=? AND expires>now()
            AND ((NOT demo AND mfa_at IS NOT NULL) OR (demo AND ?))""",
        digest(raw), settings.demo
    ) {
        Browser(it.getString("subject"), it.getString("name"), it.getBoolean("demo"), it.getString("email"))
    }.firstOrNull()
}

internal fun Connection.browser(raw: String?, settings: Settings): Browser =
    browserOrNull(raw, settings) ?: throw Problem(401, "UNAUTHENTICATED", "Sign in to your workspace.")

internal fun form(values: Map<String, String>) = values.entries.joinToString("&") { (key, value) ->
    URLEncoder.encode(key, Charsets.UTF_8) + "=" + URLEncoder.encode(value, Charsets.UTF_8)
}

internal fun boundedResponse(request: HttpRequest, bytes: Int = 1024 * 1024): Pair<Int, String> {
    val response = network.send(request, HttpResponse.BodyHandlers.ofInputStream())
    return response.body().use {
        val chunks = it.readNBytes(bytes + 1)
        demand(chunks.size <= bytes, 502, "UPSTREAM_SIZE", "The upstream response was too large.")
        response.statusCode() to chunks.toString(Charsets.UTF_8)
    }
}

internal class LoginOptions(
    val issuer: String = System.getenv("OIDC_ISSUER").orEmpty().trimEnd('/'),
    val client: String = System.getenv("OIDC_CLIENT_ID").orEmpty(),
    val secret: String = System.getenv("OIDC_CLIENT_SECRET").orEmpty(),
    val siteKey: String = System.getenv("TURNSTILE_SITE_KEY").orEmpty(),
    val turnstileSecret: String = System.getenv("TURNSTILE_SECRET_KEY").orEmpty(),
    val pages: String = System.getenv("SHIPONCE_PAGES_ORIGIN").orEmpty().trimEnd('/')
)

private data class Attempt(val nonce:String, val verifier:String, val destination:String,
                           val started:Instant, val registration:Boolean)

internal class ConsoleAuth(
    private val pg: Pg, private val settings: Settings,
    val options: LoginOptions = LoginOptions(),
    private val send: (HttpRequest) -> Pair<Int, String> = { boundedResponse(it) }
) {
    private val issuer = options.issuer
    private val client = options.client
    private val secret = options.secret
    val loginOrigin = options.pages.ifBlank { settings.origin }
    val enabled = !settings.demo && issuer.startsWith("https://") && client.isNotBlank() && secret.isNotBlank() &&
        settings.origin.startsWith("https://") && originPattern.matches(loginOrigin) &&
        options.siteKey.isNotBlank() && options.turnstileSecret.isNotBlank()
    @Volatile
    private var configuration: Pair<Instant, JsonObject>? = null

    private fun discovery(): JsonObject {
        demand(enabled, 503, "OIDC_DISABLED", "Configure the workspace identity provider.")
        configuration?.takeIf { it.first.isAfter(Instant.now()) }?.let { return it.second }
        val (status, text) = send(HttpRequest.newBuilder(URI("$issuer/.well-known/openid-configuration"))
            .timeout(Duration.ofSeconds(12)).GET().build())
        demand(status == 200, 502, "IDENTITY_UNAVAILABLE", "The identity provider configuration could not be loaded.")
        val result = codec.parseToJsonElement(text).jsonObject
        demand(result.text("issuer").trimEnd('/') == issuer, 502, "IDENTITY_ISSUER", "The identity issuer did not match.")
        for (key in listOf("authorization_endpoint", "token_endpoint", "jwks_uri")) {
            val uri = URI(result.text(key))
            demand(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.fragment == null,
                502, "IDENTITY_ENDPOINT", "The identity provider endpoint was invalid.")
        }
        configuration = Instant.now().plusSeconds(3600) to result
        return result
    }

    fun begin(origin: String?, destination: String, action: String, response: String): Pair<String, String> {
        demand(enabled, 503, "LOGIN_DISABLED", "Console sign-in is not configured.")
        demand(origin == loginOrigin, 403, "ORIGIN_DENIED", "Open the console sign-in page.")
        demand(action in setOf("login", "register") && response.length in 1..2048 && response.isNotBlank(),
            400, "CHALLENGE_REQUIRED", "Complete the security check and try again.")
        val (checkStatus, checkBody) = send(HttpRequest.newBuilder(URI("https://challenges.cloudflare.com/turnstile/v0/siteverify"))
            .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form(mapOf("secret" to options.turnstileSecret, "response" to response)))).build())
        val check = runCatching { codec.parseToJsonElement(checkBody).jsonObject }.getOrNull()
        demand(checkStatus == 200 && check != null && check["success"] == JsonPrimitive(true) &&
            check.text("hostname") == URI(loginOrigin).host && check.text("action") == action,
            403, "CHALLENGE_FAILED", "Refresh the page and complete the security check again.")
        val info = discovery()
        val state = opaque()
        val verifier = opaque()
        val nonce = opaque()
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        pg.transaction { db ->
            db.execute("DELETE FROM oidc_attempts WHERE expires<now()")
            db.execute("""INSERT INTO oidc_attempts(state_hash,nonce,verifier,destination,expires,registration)
                VALUES (?,?,?,?,now()+interval '10 minutes',?)""", digest(state), nonce, verifier,
                if (destination == "/mobile/connect") destination else "/workspace", action == "register")
        }
        val query = form(mapOf("response_type" to "code", "client_id" to client, "scope" to "openid profile email",
            "prompt" to (if (action == "register") "create" else "login"), "max_age" to "0",
            "redirect_uri" to settings.origin + "/auth/callback", "code_challenge_method" to "S256", "code_challenge" to challenge,
            "state" to state, "nonce" to nonce))
        val authorization = info.text("authorization_endpoint")
        return state to (authorization + if ('?' in authorization) "&$query" else "?$query")
    }

    fun callback(state: String?, stateCookie: String?, code: String?): Pair<String, String> {
        demand(!state.isNullOrBlank() && state.length <= 100 && state == stateCookie && !code.isNullOrBlank() && code.length <= 5000,
            400, "LOGIN_STATE", "Start sign-in again.")
        val settingsDoc = discovery()
        val attempt = pg.transaction { db ->
            db.query("""DELETE FROM oidc_attempts WHERE state_hash=? AND expires>now()
                RETURNING nonce,verifier,destination,started_at,registration""", digest(state!!)) {
                Attempt(it.getString("nonce"),it.getString("verifier"),it.getString("destination"),
                    it.instant("started_at"), it.getBoolean("registration"))
            }.firstOrNull()
        } ?: throw Problem(400,"LOGIN_EXPIRED","Start sign-in again.")
        val values=mapOf("grant_type" to "authorization_code","code" to code!!,"client_id" to client,"redirect_uri" to settings.origin+"/auth/callback",
            "code_verifier" to attempt.verifier)
        val body=values+("client_secret" to secret)
        val (status,json)=send(HttpRequest.newBuilder(URI(settingsDoc.text("token_endpoint"))).timeout(Duration.ofSeconds(18))
            .header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form(body))).build())
        demand(status==200,401,"TOKEN_EXCHANGE","The identity server declined sign-in.")
        val idToken=codec.parseToJsonElement(json).jsonObject.text("id_token")
        val token=SignedJWT.parse(idToken)
        val (keyStatus,keyJson)=send(HttpRequest.newBuilder(URI(settingsDoc.text("jwks_uri"))).timeout(Duration.ofSeconds(12)).GET().build())
        demand(keyStatus==200&&token.header.algorithm==JWSAlgorithm.RS256&&!token.header.keyID.isNullOrBlank(),401,"TOKEN_SIGNATURE","The identity token could not be verified.")
        val key=JWKSet.parse(keyJson).getKeyByKeyId(token.header.keyID) as? RSAKey
        demand(key!=null&&token.verify(RSASSAVerifier(key)),401,"TOKEN_SIGNATURE","The identity token could not be verified.")
        val claims=token.jwtClaimsSet
        val at=Instant.now()
        val audiences=claims.audience.orEmpty()
        val azp=claims.getStringClaim("azp")
        demand(claims.issuer==settingsDoc.text("issuer")&&client in audiences&&(audiences.size==1||azp==client)&&(azp==null||azp==client)&&
            !claims.subject.isNullOrBlank()&&claims.expirationTime?.toInstant()?.isAfter(at)==true&&
            claims.issueTime?.toInstant()?.isBefore(at.plusSeconds(30))==true&&claims.getStringClaim("nonce")==attempt.nonce&&
            claims.notBeforeTime?.toInstant()?.isAfter(at.plusSeconds(30))!=true,
            401,"TOKEN_CLAIMS","The identity token claims were invalid.")
        val email=claims.getStringClaim("email").orEmpty()
        demand(claims.getClaim("email_verified")==true && email.isNotBlank() && email.length<=320,
            403,"EMAIL_REQUIRED","Verify your email before signing in.")
        // Registration and factor setup are not proof of an interactive two-factor login.
        val methods = (claims.getClaim("amr") as? List<*>)?.filterIsInstance<String>().orEmpty()
        val authenticated = claims.getDateClaim("auth_time")?.toInstant()
        demand(!attempt.registration && "pwd" in methods && "otp" in methods &&
            authenticated != null && !authenticated.isBefore(attempt.started.minusSeconds(5)) && !authenticated.isAfter(at.plusSeconds(30)),
            403, if (attempt.registration) "REGISTERED" else "MFA_REQUIRED", "Sign in again with your password and authenticator code.")
        val subject = claims.issuer+"|"+claims.subject
        val name = claims.getStringClaim("name").orEmpty().ifBlank { email }.take(100)
        val sessionId = opaque()
        val slug = pg.transaction { db ->
            db.execute("DELETE FROM sessions WHERE expires<=now()")
            val home = db.personalWorkspace(subject, name)
            db.execute("""INSERT INTO sessions(token_hash,subject,name,email,demo,expires,mfa_at)
                VALUES (?,?,?,?,false,now()+interval '12 hours',?)""",
                digest(sessionId), subject, name, email, java.sql.Timestamp.from(authenticated))
            home
        }
        return sessionId to if (attempt.destination == "/mobile/connect") attempt.destination else "/w/$slug/projects"
    }

    fun demoSession(subject:String):String {
        check(settings.demo && subject.startsWith("demo:"))
        val token=opaque()
        pg.transaction { it.execute("""INSERT INTO sessions(token_hash,subject,name,email,demo,expires)
            VALUES (?,?, 'Demo operator','',true,now()+interval '12 hours')""",digest(token),subject) }
        return token
    }

    fun logout(value:String?) {
        if(value!=null)pg.transaction { it.execute("DELETE FROM sessions WHERE token_hash=?",digest(value)) }
    }
}
