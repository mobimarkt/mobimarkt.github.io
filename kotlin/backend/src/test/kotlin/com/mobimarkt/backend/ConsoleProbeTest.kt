package com.mobimarkt.backend

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConsoleProbeTest {
    private val origin = "https://mobimarkt.github.io"
    private val health = codec.parseToJsonElement("""{"status":"ok","service":"mobimarkt-ktor","demo":false}""").jsonObject
    private val session = codec.parseToJsonElement("""{"oidcAvailable":true,"demoAvailable":false,
        "loginOrigin":"$origin","workspaces":[]}""").jsonObject

    @Test fun productionConsoleRequiresHealthyServices() {
        fun probe(status: JsonObject) = ConsoleProbe.ready(origin) {
            when (it) {
                "/readyz" -> status
                "/api/console/session" -> session
                else -> error("Unexpected probe path")
            }
        }
        assertTrue(probe(health))
        assertFalse(probe(health.with("demo" to JsonPrimitive(true))))
        assertFalse(probe(health.with("status" to JsonPrimitive("unavailable"))))
        assertFalse(probe(health.with("service" to JsonPrimitive("other"))))
    }

    @Test fun unconfiguredOrPrivateSessionFailsReadiness() {
        for (state in listOf(
            session.with("oidcAvailable" to JsonPrimitive(false)),
            session.with("demoAvailable" to JsonPrimitive(true)),

            session.with("loginOrigin" to JsonPrimitive("https://other.github.io")),
            session.with("email" to JsonPrimitive("user@example.org")),
            session.with("workspaces" to JsonArray(listOf(JsonPrimitive("private"))))
        )) assertFalse(ConsoleProbe.ready(origin) { if (it == "/readyz") health else state })
    }
}
