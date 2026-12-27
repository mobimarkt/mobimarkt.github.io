package com.mobimarkt.backend

import java.nio.file.Files
import java.util.UUID
import kotlin.test.*
import kotlinx.serialization.json.jsonArray
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class StoreReaderTest {
    @get:Rule val credentials = TemporaryFolder()
    private val workspace = UUID.randomUUID()
    private val root get() = credentials.root.toPath()

    private fun configure(vararg stores:String) {
        val dir = Files.createDirectories(root.resolve(workspace.toString()))
        stores.forEach { Files.writeString(dir.resolve("$it.token"),"synthetic-$it") }
    }

    @Test fun reportingUsesAllPagesAndNeverGuessesPublicationState() {
        configure("GOOGLE_PLAY")
        val urls = mutableListOf<String>()
        val reader = StoreReader(root) { request ->
            assertEquals("GET",request.method())
            assertEquals("playdeveloperreporting.googleapis.com",request.uri().host)
            assertEquals("Bearer synthetic-GOOGLE_PLAY",request.headers().firstValue("Authorization").get())
            urls.add(request.uri().toString())
            if (urls.size == 1) 200 to """{"apps":[{"packageName":"org.example.first","displayName":"First"}],"nextPageToken":"a+b"}"""
            else 200 to """{"apps":[{"packageName":"org.example.second"}]}"""
        }
        assertFalse(reader.configured(UUID.randomUUID(),"GOOGLE_PLAY"))
        assertFailsWith<Problem> { reader.read(UUID.randomUUID(),"GOOGLE_PLAY") }
        val apps = reader.read(workspace,"GOOGLE_PLAY")
        assertEquals(listOf("First","org.example.second"),apps.map { it.name })
        assertEquals(2,urls.size)
        assertTrue(urls.last().endsWith("pageToken=a%2Bb"))
        assertTrue(apps.all { it.state == "UNKNOWN" })
    }

    @Test fun playReleaseSummarySeparatesPublishedEmptyAndMissingTracks() {
        configure("GOOGLE_PLAY_PUBLISHER")
        val reader = StoreReader(root) { request ->
            assertEquals("GET",request.method())
            assertEquals("androidpublisher.googleapis.com",request.uri().host)
            when (val track = request.uri().path.substringBeforeLast('/').substringAfterLast('/')) {
                "production" -> 200 to """{"releases":[{"activeArtifacts":[{"versionCode":42}],
                    "releaseLifecycleState":"RELEASE_LIFECYCLE_STATE_PUBLISHED"}]}"""
                "qa" -> 200 to "{}"
                "beta" -> 403 to ""
                "team-a" -> 200 to """{"releases":[{"releaseLifecycleState":"RELEASE_LIFECYCLE_STATE_IN_REVIEW"}]}"""
                else -> error("Unexpected track $track")
            }
        }
        val tracks = reader.playTracks(workspace,"org.example.notes","team-a").obj("tracks")
        assertEquals("LIVE",tracks.obj("production").text("state"))
        assertEquals("42",tracks.obj("production").getValue("versionCodes").jsonArray.single().toString())
        assertEquals(0,tracks.obj("internal").number("count"))
        assertTrue("internal" in tracks && "open" !in tracks)
        assertEquals("REVIEW",tracks.obj("closed").text("state"))
        assertFailsWith<Problem> { reader.playTracks(workspace,"org.example.notes","../bad") }
    }

    @Test fun appleAssociatesVersionsWithTheCorrectAppsAndPlatform() {
        configure("APPLE_APP_STORE")
        val reader = StoreReader(root) { request ->
            assertEquals("GET",request.method())
            assertEquals("api.appstoreconnect.apple.com",request.uri().host)
            200 to """{"data":[
                {"id":"12","attributes":{"bundleId":"org.example.first","name":"First"},
                 "relationships":{"appStoreVersions":{"data":[{"id":"r1"},{"id":"r2"}]}}},
                {"id":"13","attributes":{"bundleId":"org.example.second","name":"Second"},
                 "relationships":{"appStoreVersions":{"data":[{"id":"r3"}]}}}],
                "included":[{"type":"appStoreVersions","id":"r1","attributes":{"platform":"MAC_OS","appStoreState":"READY_FOR_SALE"}},
                {"type":"appStoreVersions","id":"r2","attributes":{"platform":"IOS","appStoreState":"REMOVED_FROM_SALE"}},
                {"type":"appStoreVersions","id":"r3","attributes":{"platform":"IOS","appStoreState":"IN_REVIEW"}}]}"""
        }
        assertEquals(listOf("REMOVED","REVIEW"),reader.read(workspace,"APPLE_APP_STORE").map { it.state })
    }

    @Test fun unexpectedApplePageIsRejectedBeforeForwardingCredentials() {
        configure("APPLE_APP_STORE")
        var calls = 0
        val reader = StoreReader(root) {
            calls++
            200 to """{"data":[],"links":{"next":"https://example.org/v1/apps?cursor=x"}}"""
        }
        assertEquals("PAGINATION",assertFailsWith<Problem> { reader.read(workspace,"APPLE_APP_STORE") }.code)
        assertEquals(1,calls)
    }

    @Test fun galaxyListKeepsLeadingZeroesAndCombinesActiveAndUpdatingRows() {
        configure("SAMSUNG_GALAXY","SAMSUNG_SERVICE_ACCOUNT")
        val reader = StoreReader(root) { request ->
            assertEquals("GET",request.method())
            assertEquals("https://devapi.samsungapps.com/seller/contentList",request.uri().toString())
            assertEquals("synthetic-SAMSUNG_SERVICE_ACCOUNT",request.headers().firstValue("service-account-id").get())
            200 to """[{"contentId":"012345678901","contentName":"Notes","contentStatus":"REGISTERING"},
                {"contentId":"012345678901","contentName":"Notes","contentStatus":"FOR_SALE"}]"""
        }
        val app = reader.read(workspace,"SAMSUNG_GALAXY").single()
        assertEquals("012345678901",app.id)
        assertEquals("",app.identifier)
        assertEquals("LIVE",app.state)
    }
}
