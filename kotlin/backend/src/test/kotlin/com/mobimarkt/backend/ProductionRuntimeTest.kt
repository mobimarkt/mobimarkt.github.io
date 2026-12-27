package com.mobimarkt.backend

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlinx.serialization.json.jsonObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class ProductionRuntimeTest {
    @get:Rule val temporaryFiles = TemporaryFolder()

    @Test fun hostedIdentityHasOneCanonicalOrigin() {
        assertEquals("https://test.onrender.com/realms/mobimarkt", configuredIssuer("https://test.onrender.com/",null,true))
        assertEquals("https://id.example", configuredIssuer(null,"https://id.example/",false))
        for (origin in listOf(null, "", "http://test.example", "https://test.example/path"))
            assertFailsWith<IllegalArgumentException> { configuredIssuer(origin,null,true) }
        assertFailsWith<IllegalArgumentException> { configuredIssuer("https://test.example","https://id.example",true) }
    }

    @Test fun concurrentStartupUpgradesExistingDataOnce() = withDatabase { settings, pg ->
        val existingId = UUID.randomUUID()
        pg.transaction { db ->
            val original = requireNotNull(javaClass.getResourceAsStream("/001_initial.sql"))
                .bufferedReader().use { it.readText() }
            db.createStatement().use { it.execute(original) }
            db.execute("INSERT INTO workspaces VALUES (?,?,?::jsonb)", existingId, "existing", """{"name":"Existing workspace"}""")
        }
        Pg(settings).use { other ->
            CompletableFuture.allOf(
                CompletableFuture.runAsync { pg.migrate() },
                CompletableFuture.runAsync { other.migrate() }
            ).get(20, TimeUnit.SECONDS)
        }
        val history = pg.transaction { db ->
            assertEquals("Existing workspace", db.workspace("existing").text("name"))
            db.query("SELECT version, resource, applied_at FROM mobimarkt_schema_history ORDER BY version") {
                Triple(it.getInt("version"), it.getString("resource"), it.instant("applied_at"))
            }
        }
        assertEquals(listOf("001_initial.sql", "mobile.sql", "002_console_features.sql", "003_web_sessions.sql"),
            history.take(4).map { it.second })
        pg.migrate()
        assertEquals(history, pg.transaction { db ->
            db.query("SELECT version, resource, applied_at FROM mobimarkt_schema_history ORDER BY version") {
                Triple(it.getInt("version"), it.getString("resource"), it.instant("applied_at"))
            }
        })
        pg.transaction { it.execute("UPDATE mobimarkt_schema_history SET checksum='changed' WHERE version=1") }
        assertFailsWith<IllegalStateException> { pg.migrate() }
    }

    @Test fun productionRejectsExistingDemoSessionsAndLeavesDemoJobsUnclaimed() = withDatabase { settings, pg ->
        pg.migrate()
        val demoSettings = settings.copy(demo = true)
        val demoData = ConsoleData(pg, demoSettings, ConsoleAuth(pg, demoSettings))
        val (demoCookie, slug) = pg.fixture()
        val workspace = demoData.workspace(demoCookie, slug)
        val org = checkedUuid(workspace.text("id"))
        val job = UUID.randomUUID()
        pg.transaction { db ->
            db.execute("INSERT INTO deployment_jobs(id, org_id, release_id, target_id, state) VALUES (?,?,?,?,'QUEUED')",
                job, org, UUID.randomUUID(), UUID.randomUUID())
        }
        val owner = opaque()
        pg.transaction { it.execute("""INSERT INTO sessions(token_hash,subject,name,email,demo,expires,mfa_at)
            VALUES (?, 'fixture:owner','Owner','',false,now()+interval '1 hour',now())""",digest(owner)) }
        testApplication {
            application { launchMobimarkt(settings, pg) }
            val session = client.get("/api/console/session") { cookie("mobimarkt_session", demoCookie) }
            val state = codec.parseToJsonElement(session.bodyAsText()).jsonObject
            assertEquals(HttpStatusCode.OK, session.status)
            assertFalse(state.flag("demoAvailable"))
            assertTrue(state.arr("workspaces").isEmpty())
            assertEquals(HttpStatusCode.Unauthorized, client.post("/api/console/workspaces") {
                cookie("mobimarkt_session", demoCookie)
                header(HttpHeaders.Origin, settings.origin)
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Production workspace"}""")
            }.status)
            assertEquals(HttpStatusCode.Unauthorized, client.get("/api/mobile/v1/workspaces/$org/devices") {
                cookie("mobimarkt_session", demoCookie)
            }.status)
            assertEquals(HttpStatusCode.Created, client.post("/api/console/workspaces") {
                cookie("mobimarkt_session", owner)
                header(HttpHeaders.Origin, settings.origin)
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Production workspace"}""")
            }.status)
        }
        ConsoleWorker(pg, demoEnabled = false).cycle()
        assertEquals("QUEUED" to 0, pg.transaction { db ->
            db.query("SELECT state, attempts FROM deployment_jobs WHERE id=?", job) { it.getString("state") to it.getInt("attempts") }.single()
        })
    }

    @Test fun readinessChecksWebDistributionAndDatabase() = withDatabase { settings, pg ->
        pg.migrate()
        testApplication {
            application { launchMobimarkt(settings, pg) }
            assertEquals(HttpStatusCode.OK, client.get("/healthz").status)
            assertEquals(HttpStatusCode.ServiceUnavailable, client.get("/readyz").status)

            consoleEntryFiles.forEach { Files.writeString(settings.webRoot.resolve(it), "asset") }
            val ready = client.get("/readyz")
            assertEquals(HttpStatusCode.OK, ready.status)
            assertEquals("no-store", ready.headers[HttpHeaders.CacheControl])

            pg.close()
            assertEquals(HttpStatusCode.ServiceUnavailable, client.get("/readyz").status)
            assertEquals(HttpStatusCode.OK, client.get("/healthz").status)
        }
    }

    private fun withDatabase(run: (Settings, Pg) -> Unit) {
        val url = System.getenv("MOBIMARKT_TEST_DATABASE_URL")
        assumeTrue(!url.isNullOrBlank())
        val schema = "test_" + UUID.randomUUID().toString().replace("-", "")
        val settings = Settings(url!!, "https://mobimarkt.example", 8180, "127.0.0.1", false,
            temporaryFiles.newFolder().toPath())
        Pg(settings).use { admin ->
            admin.transaction { it.execute("CREATE SCHEMA $schema") }
            val separator = if ('?' in url) "&" else "?"
            try {
                val isolated = settings.copy(databaseUrl = "$url${separator}currentSchema=$schema")
                Pg(isolated).use { run(isolated, it) }
            } finally {
                admin.transaction { it.execute("DROP SCHEMA $schema CASCADE") }
            }
        }
    }

    private fun io.ktor.server.application.Application.launchMobimarkt(settings: Settings, pg: Pg) =
        mobimarkt(settings, MobileService(pg, settings), WebReleases(pg, settings), WebProjects(pg, settings), pg)
}
