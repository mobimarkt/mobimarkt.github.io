package com.mobimarkt.tools

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.crypto.ECDSAVerifier
import com.nimbusds.jwt.SignedJWT
import java.security.KeyPairGenerator
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import kotlin.test.*

class StoreCheckTest {
    @Test fun automationDoesNotSendWorkspaceTokensToThePublicSite() {
        for (origin in listOf("https://mobimarkt.github.io/", "https://MOBIMARKT.github.io.:443")) {
            assertFailsWith<IllegalArgumentException> { Platform(origin, "workspace", "md_example") }
        }
        Platform("https://workspace.example.org", "workspace", "md_example")
    }

    @Test fun playReadsInternalReleasesWithoutAnEdit() {
        val result = checkPlayApp("com.mobimarkt.android", "synthetic-play-token") { request, _ ->
            assertEquals("GET", request.method())
            assertEquals("androidpublisher.googleapis.com", request.uri().host)
            assertEquals("/androidpublisher/v3/applications/com.mobimarkt.android/tracks/internal/releases", request.uri().path)
            assertEquals("Bearer synthetic-play-token", request.headers().firstValue("Authorization").orElseThrow())
            storeJson("""{"releases":[{"name":"Synthetic release"}]}""", "Synthetic Play fixture")
        }
        assertEquals("READ_ACCESS_VERIFIED", result.text("state"))
        assertEquals("1", result.text("releaseCount"))
        val emptyTrack = checkPlayApp("com.mobimarkt.android", "synthetic-play-token") { _, _ -> noBody }
        assertEquals("0", emptyTrack.text("releaseCount"))
    }

    @Test fun appleSignsAnAppScopedReadToken() {
        val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val instant = Instant.parse("2026-01-01T12:00:00Z")
        val issuer = "00000000-0000-4000-8000-000000000001"
        val token = appleReadToken(key.private as ECPrivateKey, issuer, "FIXTURE001", "com.mobimarkt.ios", instant)
        val jwt = SignedJWT.parse(token)
        assertTrue(jwt.verify(ECDSAVerifier(key.public as ECPublicKey)))
        assertEquals(JWSAlgorithm.ES256, jwt.header.algorithm)
        assertEquals("FIXTURE001", jwt.header.keyID)
        assertEquals(issuer, jwt.jwtClaimsSet.issuer)
        assertEquals(listOf("appstoreconnect-v1"), jwt.jwtClaimsSet.audience)
        assertEquals(instant, jwt.jwtClaimsSet.issueTime.toInstant())
        assertEquals(instant.plusSeconds(300), jwt.jwtClaimsSet.expirationTime.toInstant())
        assertEquals(listOf("GET /v1/apps?filter[bundleId]=com.mobimarkt.ios"), jwt.jwtClaimsSet.getStringListClaim("scope"))
    }

    @Test fun appleRequiresAnExactAppRecord() {
        val result = checkAppleApp("com.mobimarkt.ios", "synthetic-apple-token") { request, _ ->
            assertEquals("GET", request.method())
            assertEquals("api.appstoreconnect.apple.com", request.uri().host)
            assertEquals("/v1/apps", request.uri().path)
            assertEquals("filter[bundleId]=com.mobimarkt.ios&limit=2", request.uri().query)
            storeJson("""{"data":[{"type":"apps","id":"12345","attributes":{"bundleId":"com.mobimarkt.ios"}}]}""", "Synthetic Apple fixture")
        }
        assertEquals("12345", result.text("appId"))
        assertFailsWith<IllegalStateException> {
            checkAppleApp("com.mobimarkt.ios", "synthetic-apple-token") { _, _ ->
                storeJson("""{"data":[{"type":"apps","id":"12345","attributes":{"bundleId":"com.example.other"}}]}""", "Synthetic Apple fixture")
            }
        }
    }
}
