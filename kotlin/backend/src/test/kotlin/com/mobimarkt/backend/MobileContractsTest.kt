package com.mobimarkt.backend

import com.mobimarkt.contracts.ListingEdit
import com.mobimarkt.contracts.MobileSubmit
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class MobileContractsTest {
    @Test fun mobileInputRejectsUnknownFields() {
        assertFailsWith<SerializationException> { codec.decodeFromString<ListingEdit>("""{"description":"Edit","title":"Restricted"}""") }
        assertFailsWith<SerializationException> { codec.decodeFromString<MobileSubmit>("""{"planId":"id","planHash":"hash","targetIds":[],"buildId":"restricted"}""") }
    }

    @Test fun canonicalPlanIgnoresObjectKeyOrderButKeepsArrayOrder() {
        val plan = Json.parseToJsonElement("""{"targets":["second","first"],"id":"example","scope":{"b":1,"a":2}}""")
        assertEquals("""{"id":"example","scope":{"a":2,"b":1},"targets":["second","first"]}""", canonical(plan))
    }

    @Test fun rejectNonCanonicalIdsAndInvalidRequestKeys() {
        val uuid = UUID.randomUUID()
        assertEquals(uuid, checkedUuid(uuid.toString()))
        assertFailsWith<Problem> { checkedUuid("1-1-1-1-1") }
        assertFailsWith<Problem> { validateKey("id with spaces") }
    }
}
