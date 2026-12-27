package com.mobimarkt.tools

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.interfaces.RSAPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.Date
import java.util.jar.JarFile
import kotlinx.serialization.json.*

private const val PLAY_PACKAGE="com.mobimarkt.android"
private const val PLAY_SCOPE="https://www.googleapis.com/auth/androidpublisher"
private const val TOKEN_ENDPOINT="https://oauth2.googleapis.com/token"

internal fun playInternal(args:List<String>){
    require(args.size==2&&args[1]=="--confirm-internal"){"Use play-internal SIGNED_BUNDLE --confirm-internal"}
    val bundle=Path.of(args[0])
    require(Files.isRegularFile(bundle)&&bundle.fileName.toString().endsWith(".aab")){"Choose a signed Mobimarkt AAB."}
    val signed=JarFile(bundle.toFile(),true).use{jar->
        val manifest=jar.getJarEntry("base/manifest/AndroidManifest.xml")?:error("This artifact is not an Android App Bundle.")
        jar.getInputStream(manifest).use{it.transferTo(java.io.OutputStream.nullOutputStream())}
        !manifest.certificates.isNullOrEmpty()
    }
    require(signed){"The Android App Bundle has no upload signature."}
    val token = playAccessToken()
    val base="https://androidpublisher.googleapis.com"
    val app="/androidpublisher/v3/applications/$PLAY_PACKAGE"
    fun jsonCall(path:String,method:String,body:JsonObject?=null,stage:String):JsonObject{
        val builder=HttpRequest.newBuilder(URI(base+path)).timeout(Duration.ofSeconds(30)).header("Authorization","Bearer $token")
        if(body!=null)builder.header("Content-Type","application/json")
        return sendStoreRequest(builder.method(method,body?.let{HttpRequest.BodyPublishers.ofString(it.toString())}?:HttpRequest.BodyPublishers.noBody()).build(),"Play $stage")
    }
    val edit=jsonCall("$app/edits","POST",noBody,"edit creation").text("id")
    require(edit.matches(Regex("[A-Za-z0-9_-]{1,200}"))){"Google Play did not return an edit ID."}
    val route="$app/edits/$edit"
    try {
        val track=jsonCall("$route/tracks/internal","GET",stage="internal track read")
        val releases=track["releases"] as? JsonArray?:JsonArray(emptyList())
        require(releases.isEmpty()){"The internal track already has a release. Inspect it in Play Console before replacing it."}
        val upload=sendStoreRequest(HttpRequest.newBuilder(URI(base+"/upload"+route+"/bundles?uploadType=media")).timeout(Duration.ofMinutes(5))
            .header("Authorization","Bearer $token").header("Content-Type","application/octet-stream")
            .POST(HttpRequest.BodyPublishers.ofFile(bundle)).build(),"Play bundle upload")
        val version=upload["versionCode"]?.jsonPrimitive?.content?.takeIf{it.matches(Regex("[0-9]+"))}?:error("Google Play did not return a version code.")
        jsonCall("$route/tracks/internal","PUT",buildJsonObject{
            put("track","internal");put("releases",buildJsonArray{add(buildJsonObject{
                put("status","completed");put("versionCodes",buildJsonArray{add(JsonPrimitive(version))})
            })})
        },"internal track staging")
        jsonCall("$route:validate","POST",stage="edit validation")
        jsonCall("$route:commit","POST",stage="internal edit commit")
        println(stub("package" to PLAY_PACKAGE,"track" to "internal","versionCode" to version,"state" to "committed"))
    }catch(error:Exception){
        System.err.println("Play edit $edit was opened. Inspect the internal track before another attempt.")
        throw error
    }
}

internal fun playAccessToken(): String {
    val accountFile=System.getenv("MOBIMARKT_PLAY_SERVICE_ACCOUNT_FILE")?.let(Path::of)
        ?:error("Configure the Mobimarkt Play service account file.")
    val account=storeJson(Files.readString(accountFile), "Google service account")
    require(account.text("type")=="service_account"&&account.text("client_email").contains('@')){"Use a Google service account JSON file."}
    val pem=account.text("private_key").replace("-----BEGIN PRIVATE KEY-----","").replace("-----END PRIVATE KEY-----","").filterNot(Char::isWhitespace)
    val signingKey=KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem))) as RSAPrivateKey
    val instant=Instant.now()
    val assertion=SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).build(),JWTClaimsSet.Builder().issuer(account.text("client_email"))
        .audience(TOKEN_ENDPOINT).issueTime(Date.from(instant)).expirationTime(Date.from(instant.plusSeconds(300))).claim("scope",PLAY_SCOPE).build())
    assertion.sign(RSASSASigner(signingKey))
    val token=sendStoreRequest(HttpRequest.newBuilder(URI(TOKEN_ENDPOINT)).timeout(Duration.ofSeconds(20))
        .header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(
            "grant_type="+URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer",Charsets.UTF_8)+"&assertion="+URLEncoder.encode(assertion.serialize(),Charsets.UTF_8)
        )).build(),"Play authentication").text("access_token")
    check(token.isNotBlank()) { "Google did not return a Play access token." }
    return token
}
