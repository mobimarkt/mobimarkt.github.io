package com.shiponce.backend

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.net.URI
import java.net.http.HttpRequest
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Semaphore

internal fun turnstileSecret(): String {
    val direct = System.getenv("TURNSTILE_SECRET_KEY").orEmpty().trim()
    val file = System.getenv("TURNSTILE_SECRET_FILE")?.takeIf(String::isNotBlank) ?: return direct
    require(direct.isBlank()) { "Configure only one Turnstile secret source." }
    return Files.readString(Path.of(file)).trim().also {
        require(it.isNotBlank() && it.none(Char::isWhitespace)) { "Expected a single Turnstile secret." }
    }
}

internal fun validTurnstileKeys(publicKey: String, privateKey: String) =
    Regex("0x[A-Za-z0-9_-]{22}").matches(publicKey) && Regex("0x[A-Za-z0-9_-]{33}").matches(privateKey)

internal class Turnstile(
    private val secret: String,
    private val host: String,
    private val send: (HttpRequest) -> Pair<Int, String>
) {
    // Do not let an outage consume all the application IO workers.
    private val capacity = Semaphore(16)
    private val endpoint = URI("https://challenges.cloudflare.com/turnstile/v0/siteverify")

    fun verify(token: String, action: String) {
        if (!capacity.tryAcquire()) throw unavailable()
        try {
            val request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(7))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(mapOf(
                    "secret" to secret, "response" to token, "idempotency_key" to UUID.randomUUID().toString()
                )))).build()
            val result = checkResponse(request)
            val timestamp = runCatching { Instant.parse(result.text("challenge_ts")) }.getOrNull()
            val current = Instant.now()
            demand(result["success"] == JsonPrimitive(true) && result["hostname"] == JsonPrimitive(host) &&
                result["action"] == JsonPrimitive(action) && timestamp != null &&
                timestamp.isAfter(current.minusSeconds(300)) && !timestamp.isAfter(current.plusSeconds(30)),
                403, "CHALLENGE_FAILED", "Complete a new security check.")
        } finally {
            capacity.release()
        }
    }

    private fun checkResponse(request: HttpRequest): JsonObject {
        // Retrying the same request retains its original idempotency key.
        repeat(2) { attempt ->
            val response = try {
                send(request)
            } catch (_: IOException) {
                if (attempt == 0) return@repeat
                throw unavailable()
            }
            val (status, body) = response
            if (status in 500..599 && attempt == 0) return@repeat
            if (status != 200) throw unavailable()
            val result = runCatching { codec.parseToJsonElement(body) as? JsonObject }.getOrNull()
                ?: throw unavailable()
            val errors = result["error-codes"] as? kotlinx.serialization.json.JsonArray
            if (errors?.contains(JsonPrimitive("internal-error")) == true && attempt == 0) return@repeat
            if (errors?.any { it in configurationErrors } == true) throw unavailable()
            return result
        }
        throw unavailable()
    }

    private fun unavailable() = Problem(503, "CHALLENGE_UNAVAILABLE",
        "Security verification is temporarily unavailable. Please try again.")

    private companion object {
        val configurationErrors = setOf("missing-input-secret", "invalid-input-secret", "internal-error").map(::JsonPrimitive)
    }
}
