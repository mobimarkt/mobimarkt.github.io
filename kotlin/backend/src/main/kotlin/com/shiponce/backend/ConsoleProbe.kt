package com.shiponce.backend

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
        val pages = System.getenv("SHIPONCE_PAGES_ORIGIN").orEmpty().ifBlank { System.getenv("SHIPONCE_ORIGIN").orEmpty() }
        val key = System.getenv("TURNSTILE_SITE_KEY").orEmpty()
        val port = System.getenv("SHIPONCE_KTOR_PORT")?.toIntOrNull() ?: 8180
        val healthy = runCatching {
            ready(pages.trimEnd('/'), key) { path ->
                val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                    .timeout(Duration.ofSeconds(3)).GET().build()
                val (status, body) = boundedResponse(request, 32768)
                check(status == 200)
                codec.parseToJsonElement(body) as JsonObject
            }
        }.getOrDefault(false)
        if (!healthy) {
            System.err.println("ShipOnce console readiness or account configuration check failed.")
            exitProcess(1)
        }
    }

    internal fun ready(origin: String, siteKey: String, get: (String) -> JsonObject): Boolean {
        if (!originPattern.matches(origin) || siteKey.isBlank()) return false
        val health = get("/readyz")
        if (health.text("status") != "ok" || health.text("service") != "shiponce-ktor" ||
            health["demo"] != JsonPrimitive(false)) return false
        val session = get("/api/console/session")
        return session["oidcAvailable"] == JsonPrimitive(true) && session["demoAvailable"] == JsonPrimitive(false) &&
            session.text("loginOrigin") == origin && session.text("turnstileSiteKey") == siteKey &&
            session["workspaces"] == JsonArray(emptyList()) && "email" !in session
    }
}
