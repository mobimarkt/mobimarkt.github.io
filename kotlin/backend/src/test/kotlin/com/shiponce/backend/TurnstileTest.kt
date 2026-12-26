package com.shiponce.backend

import java.io.IOException
import java.net.http.HttpRequest
import java.time.Instant
import kotlin.test.*

class TurnstileTest {
    private fun proof(time: String = now()) =
        """{"success":true,"hostname":"shiponce.github.io","action":"login","challenge_ts":"$time"}"""

    private fun validate(send: (HttpRequest) -> Pair<Int, String>) =
        Turnstile("synthetic", "shiponce.github.io", send).verify("opaque-response","login")

    @Test fun testKeysAndSwappedKeysAreRejected() {
        val public = "0x" + "s".repeat(22)
        val private = "0x" + "t".repeat(33)
        assertTrue(validTurnstileKeys(public,private))
        assertFalse(validTurnstileKeys(private,public))
        assertFalse(validTurnstileKeys("1x" + "0".repeat(20) + "AA",private))
        assertFalse(validTurnstileKeys(public,"1x" + "0".repeat(31) + "AA"))
        assertFalse(validTurnstileKeys(public,""))
    }

    @Test fun invalidExpiredOrFutureProofCannotStartAuthentication() {
        val now = Instant.now()
        for (time in listOf("", "invalid", now.minusSeconds(301).toString(),now.plusSeconds(60).toString())) {
            val error = assertFailsWith<Problem> { validate { 200 to proof(time) } }
            assertEquals("CHALLENGE_FAILED",error.code)
        }
        assertEquals(403,assertFailsWith<Problem> {
            validate { 200 to """{"success":false,"error-codes":["timeout-or-duplicate"]}""" }
        }.status)
    }

    @Test fun retriesOnlyTransientErrorsWithTheSameRequest() {
        val requests = mutableListOf<HttpRequest>()
        validate {
            requests.add(it)
            if (requests.size == 1) throw IOException("synthetic network error")
            200 to proof()
        }
        assertEquals(2,requests.size)
        assertSame(requests.first(),requests.last())
        assertEquals("POST",requests.first().method())
        assertEquals("https://challenges.cloudflare.com/turnstile/v0/siteverify",requests.first().uri().toString())
        var calls=0
        assertEquals(503,assertFailsWith<Problem> { validate { calls++; 502 to "outage" } }.status)
        assertEquals(2,calls)
        calls=0
        assertEquals(503,assertFailsWith<Problem> { validate { calls++; 200 to """{"success":false,"error-codes":["invalid-input-secret"]}""" } }.status)
        assertEquals(1,calls)
        assertEquals(503,assertFailsWith<Problem> { validate { 200 to "not json" } }.status)
    }
}
