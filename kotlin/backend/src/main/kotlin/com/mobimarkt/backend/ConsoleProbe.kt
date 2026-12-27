package com.mobimarkt.backend

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.http.HttpRequest
import java.time.Duration
import kotlin.system.exitProcess

/** Container readiness check. Only the local account service can receive these requests. */
internal object ConsoleProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        val pages = System.getenv("MOBIMARKT_PAGES_ORIGIN").orEmpty().ifBlank { System.getenv("MOBIMARKT_ORIGIN").orEmpty() }
        val port = System.getenv("MOBIMARKT_KTOR_PORT")?.toIntOrNull() ?: 8180
        val healthy = runCatching {
            ready(pages.trimEnd('/')) { path ->
                val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                    .timeout(Duration.ofSeconds(3)).GET().build()
                val (status, body) = boundedResponse(request, 32768)
                check(status == 200)
                codec.parseToJsonElement(body) as JsonObject
            }
        }.getOrDefault(false)
        if (!healthy) {
            System.err.println("Mobimarkt console readiness or account configuration check failed.")
            exitProcess(1)
        }
    }

    internal fun ready(origin: String, get: (String) -> JsonObject): Boolean {
        if (!originPattern.matches(origin)) return false
        val health = get("/readyz")
        if (health.text("status") != "ok" || health.text("service") != "mobimarkt-ktor" ||
            health["demo"] != JsonPrimitive(false)) return false
        val session = get("/api/console/session")
        return session["oidcAvailable"] == JsonPrimitive(true) && session["demoAvailable"] == JsonPrimitive(false) &&
            session.text("loginOrigin") == origin &&
            session["workspaces"] == JsonArray(emptyList()) && "email" !in session
    }
}
