package com.mobimarkt.tools

import com.mobimarkt.contracts.MobileJson
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.ECDSASigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.interfaces.ECPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.Date
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

private val storeHttp = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
    .connectTimeout(Duration.ofSeconds(8)).build()
private val playPackagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")
private val appleBundlePattern = Regex("[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*")

internal fun storeJson(body: String, operation: String): JsonObject {
    val json = try {
        MobileJson.parseToJsonElement(body) as? JsonObject
    } catch (_: SerializationException) {
        null
    }
    return json ?: error("$operation did not return valid JSON.")
}

internal fun sendStoreRequest(request: HttpRequest, operation: String): JsonObject {
    val response = storeHttp.send(request, HttpResponse.BodyHandlers.ofString())
    check(response.statusCode() in 200..299) { "$operation returned HTTP ${response.statusCode()}." }
    check(response.body().length <= 2_000_000) { "$operation returned an oversized response." }
    return if (response.body().isBlank()) noBody else storeJson(response.body(), operation)
}

internal fun checkStoreAccess(args: List<String>): JsonObject {
    require(args.size == 2) { "Use store-check play PACKAGE or store-check apple BUNDLE_ID." }
    val (store, app) = args
    return when (store) {
        "play" -> {
            require(app.length <= 255 && playPackagePattern.matches(app)) { "Enter a valid Android package name." }
            checkPlayApp(app, playAccessToken(), ::sendStoreRequest)
        }
        "apple" -> {
            require(app.length <= 255 && appleBundlePattern.matches(app)) { "Enter a valid Apple bundle ID." }
            val issuer = id(requiredSetting("MOBIMARKT_ASC_ISSUER_ID"))
            val keyId = requiredSetting("MOBIMARKT_ASC_KEY_ID")
            require(keyId.matches(Regex("[A-Za-z0-9]{1,64}"))) { "Enter the App Store Connect team key ID." }
            val pem = Files.readString(Path.of(requiredSetting("MOBIMARKT_ASC_KEY_FILE")))
            val encoded = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "")
                .filterNot(Char::isWhitespace)
            val privateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(encoded))) as ECPrivateKey
            val token = appleReadToken(privateKey, issuer, keyId, app, Instant.now())
            checkAppleApp(app, token, ::sendStoreRequest)
        }
        else -> error("Choose play or apple for store-check.")
    }
}

private fun requiredSetting(name: String) =
    System.getenv(name)?.takeIf(String::isNotBlank) ?: error("Set $name using the protected release environment.")

internal fun checkPlayApp(
    app: String,
    token: String,
    send: (HttpRequest, String) -> JsonObject
): JsonObject {
    val url = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/$app/tracks/internal/releases"
    val response = send(readRequest(url, token), "Google Play internal track read")
    val releases = response["releases"] ?: JsonArray(emptyList())
    check(releases is JsonArray && releases.all { it is JsonObject }) { "Google Play returned an invalid release list." }
    return buildJsonObject {
        put("store", "GOOGLE_PLAY")
        put("package", app)
        put("track", "internal")
        put("releaseCount", releases.size)
        put("state", "READ_ACCESS_VERIFIED")
    }
}

internal fun appleReadToken(
    privateKey: ECPrivateKey,
    issuer: String,
    keyId: String,
    bundleId: String,
    instant: Instant
): String {
    val header = JWSHeader.Builder(JWSAlgorithm.ES256).type(JOSEObjectType.JWT).keyID(keyId).build()
    val claims = JWTClaimsSet.Builder().issuer(issuer).audience("appstoreconnect-v1")
        .issueTime(Date.from(instant)).expirationTime(Date.from(instant.plusSeconds(300)))
        .claim("scope", listOf("GET /v1/apps?filter[bundleId]=$bundleId")).build()
    return SignedJWT(header, claims).apply { sign(ECDSASigner(privateKey)) }.serialize()
}

internal fun checkAppleApp(
    bundleId: String,
    token: String,
    send: (HttpRequest, String) -> JsonObject
): JsonObject {
    val url = "https://api.appstoreconnect.apple.com/v1/apps?filter%5BbundleId%5D=$bundleId&limit=2"
    val response = send(readRequest(url, token), "App Store Connect app lookup")
    val apps = response["data"] as? JsonArray
    val app = apps?.singleOrNull() as? JsonObject
    val attributes = app?.get("attributes") as? JsonObject
    val appId = app?.text("id").orEmpty()
    check(app?.text("type") == "apps" && attributes?.text("bundleId") == bundleId && appId.matches(Regex("[0-9]+"))) {
        "App Store Connect did not return one matching app record."
    }
    return stub("store" to "APPLE_APP_STORE", "bundleId" to bundleId, "appId" to appId, "state" to "READ_ACCESS_VERIFIED")
}

private fun readRequest(url: String, token: String) = HttpRequest.newBuilder(URI(url))
    .timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer $token").GET().build()
