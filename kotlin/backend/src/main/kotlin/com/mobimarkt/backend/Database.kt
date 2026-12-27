package com.mobimarkt.backend

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.*

internal class Problem(val status: Int, val code: String, override val message: String) : RuntimeException(message)

internal fun demand(condition: Boolean, status: Int, code: String, message: String) {
    if (!condition) throw Problem(status, code, message)
}

internal val codec = Json { explicitNulls = false; encodeDefaults = true }
internal val entropy = SecureRandom()
internal val originPattern = Regex("^https://[A-Za-z0-9.-]+(?::[0-9]{1,5})?$")
internal fun opaque(): String = ByteArray(32).also(entropy::nextBytes).let(Base64.getUrlEncoder().withoutPadding()::encodeToString)
internal fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
internal fun checkedUuid(value: String?) = try {
    UUID.fromString(value).also { require(it.toString() == value) }
} catch (_: Exception) {
    throw Problem(400, "INVALID_ID", "The resource identifier is invalid.")
}
internal fun now() = Instant.now().toString()
internal fun JsonObject.value(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.text(key: String): String = value(key).orEmpty()
internal fun JsonObject.arr(key: String): List<JsonObject> = (get(key) as? JsonArray)?.map { it.jsonObject }.orEmpty()
internal fun JsonObject.obj(key: String): JsonObject = get(key) as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.flag(key: String): Boolean = (get(key) as? JsonPrimitive)?.booleanOrNull ?: false
internal fun JsonObject.number(key: String): Int = (get(key) as? JsonPrimitive)?.intOrNull ?: 0
internal fun JsonObject.with(vararg pairs: Pair<String, JsonElement?>): JsonObject {
    val next = toMutableMap()
    pairs.forEach { (key, value) -> if (value == null) next.remove(key) else next[key] = value }
    return JsonObject(next)
}
internal fun canonical(data: JsonElement): String = when (data) {
    is JsonObject -> data.toSortedMap().entries.joinToString(",", "{", "}") { (key, value) ->
        JsonPrimitive(key).toString() + ":" + canonical(value)
    }
    is JsonArray -> data.joinToString(",", "[", "]", transform = ::canonical)
    is JsonPrimitive -> data.toString()
}

internal data class Settings(
    val databaseUrl: String,
    val origin: String,
    val port: Int,
    val host: String,
    val demo: Boolean,
    val webRoot: Path
) {
    companion object {
        fun environment(): Settings = Settings(
            databaseUrl = requireNotNull(System.getenv("DATABASE_URL")) { "DATABASE_URL is required" },
            origin = requireNotNull(System.getenv("MOBIMARKT_ORIGIN")) { "MOBIMARKT_ORIGIN is required" }.trimEnd('/'),
            port = System.getenv("MOBIMARKT_KTOR_PORT")?.toInt() ?: 8180,
            host = System.getenv("MOBIMARKT_KTOR_HOST") ?: "127.0.0.1",
            demo = System.getenv("MOBIMARKT_DEMO") == "1",
            webRoot = Path.of(System.getenv("MOBIMARKT_WEB_ROOT") ?: "kotlin/web/build/dist/js/productionExecutable").toAbsolutePath()
        ).also { settings ->
            require(originPattern.matches(settings.origin) ||
                settings.demo && Regex("^http://(?:localhost|127\\.0\\.0\\.1|10\\.0\\.2\\.2):[0-9]{1,5}$").matches(settings.origin)) {
                "MOBIMARKT_ORIGIN must use HTTPS outside loopback demo"
            }
        }
    }
}

internal class Pg(settings: Settings) : AutoCloseable {
    private val url = URI(settings.databaseUrl)
    private val auth = url.rawUserInfo.orEmpty().split(":", limit = 2).map { URLDecoder.decode(it, StandardCharsets.UTF_8) }
    private val data = HikariDataSource(HikariConfig().apply {
        require(url.scheme in listOf("postgres", "postgresql") && url.host != null && url.path.length > 1)
        jdbcUrl = "jdbc:postgresql://${url.host}:${if (url.port == -1) 5432 else url.port}${url.rawPath}" +
            (url.rawQuery?.let { "?$it" } ?: "")
        username = auth.firstOrNull().orEmpty()
        password = auth.getOrNull(1).orEmpty()
        maximumPoolSize = 10
        connectionTimeout = 4000
        poolName = "mobimarkt-db"
    })

    fun <T> transaction(action: (Connection) -> T): T = data.connection.use { connection ->
        connection.autoCommit = false
        try {
            action(connection).also { connection.commit() }
        } catch (error: Throwable) {
            connection.rollback()
            throw error
        }
    }

    fun migrate() = transaction { connection ->
        connection.query("SELECT pg_advisory_xact_lock(946120771)") { true }
        connection.execute(
            """CREATE TABLE IF NOT EXISTS mobimarkt_schema_history (
                version integer PRIMARY KEY, resource text NOT NULL UNIQUE,
                checksum text NOT NULL, applied_at timestamptz NOT NULL DEFAULT now()
            )"""
        )
        val applied = connection.query("SELECT version, resource, checksum FROM mobimarkt_schema_history ORDER BY version") {
            Triple(it.getInt("version"), it.getString("resource"), it.getString("checksum"))
        }
        check(applied.size <= schemaMigrations.size) { "Database schema is newer than this Mobimarkt build." }
        schemaMigrations.forEachIndexed { index, resource ->
            val version = index + 1
            val sql = requireNotNull(javaClass.getResourceAsStream("/$resource")).bufferedReader().use { it.readText() }
                .replace("\r\n", "\n")
            val checksum = digest(sql)
            val previous = applied.getOrNull(index)
            if (previous == null) {
                connection.createStatement().use { it.execute(sql) }
                connection.execute("INSERT INTO mobimarkt_schema_history(version, resource, checksum) VALUES (?,?,?)", version, resource, checksum)
            } else {
                check(previous == Triple(version, resource, checksum)) { "Database migration history differs at version $version ($resource)." }
            }
        }
    }

    fun isReady(): Boolean = try {
        data.connection.use { it.isValid(2) }
    } catch (_: SQLException) {
        false
    }

    override fun close() = data.close()
}

private val schemaMigrations = listOf("001_initial.sql", "mobile.sql", "002_console_features.sql", "003_web_sessions.sql",
    "004_console_accounts.sql", "005_registration_profiles.sql")

internal fun Connection.execute(sql: String, vararg params: Any?): Int = prepareStatement(sql).use { statement ->
    params.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
    statement.executeUpdate()
}

internal fun <T> Connection.query(sql: String, vararg params: Any?, map: (ResultSet) -> T): List<T> = prepareStatement(sql).use { statement ->
    params.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
    statement.executeQuery().use { rows -> buildList { while (rows.next()) add(map(rows)) } }
}

internal fun ResultSet.json(column: String = "data"): JsonObject = codec.parseToJsonElement(getString(column)).jsonObject
internal fun ResultSet.instant(column: String): Instant = getObject(column, OffsetDateTime::class.java).toInstant()
internal fun Connection.workspace(idOrSlug: String, lock: Boolean = false): JsonObject =
    query("SELECT data FROM workspaces WHERE slug=? OR id::text=?" + if (lock) " FOR UPDATE" else "",
        idOrSlug, idOrSlug) { it.json() }.firstOrNull() ?: throw Problem(404, "NOT_FOUND", "Workspace was not found.")

internal fun Connection.saveWorkspace(workspace: JsonObject) {
    execute("UPDATE workspaces SET data=?::jsonb WHERE id=?", workspace.toString(), checkedUuid(workspace.text("id")))
}

internal fun Connection.audit(workspace: JsonObject, actor: String, action: String, resource: String) {
    val id = UUID.randomUUID()
    val entry = buildJsonObject {
        put("id", id.toString()); put("actor", actor); put("action", action); put("resource", resource); put("at", now())
    }
    execute("INSERT INTO audit_events (id,org_id,data) VALUES (?,?,?::jsonb)", id, checkedUuid(workspace.text("id")), entry.toString())
}

internal fun Connection.limits(bucket: String, maximum: Int, seconds: Int) {
    val count = query(
        """INSERT INTO rate_limits VALUES(?,1,now()+(? * interval '1 second'))
        ON CONFLICT(key) DO UPDATE SET count=CASE WHEN rate_limits.reset<now() THEN 1 ELSE rate_limits.count+1 END,
        reset=CASE WHEN rate_limits.reset<now() THEN EXCLUDED.reset ELSE rate_limits.reset END RETURNING count""",
        digest(bucket), seconds
    ) { it.getInt("count") }.single()
    demand(count <= maximum, 429, "RATE_LIMITED", "Too many requests. Try again shortly.")
}
