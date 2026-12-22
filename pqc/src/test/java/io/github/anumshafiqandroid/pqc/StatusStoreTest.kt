package io.github.anumshafiqandroid.pqc

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusStoreTest {
    private val a = PqcHost("a.test")

    @After fun tearDown() = Pqc.store.clear()

    @Test fun latestObservationWins() {
        val store = StatusStore()
        store.record(a, PqcStatus.COMPATIBLE)
        store.record(a, PqcStatus.NOT_COMPATIBLE)
        assertEquals(mapOf(a to PqcStatus.NOT_COMPATIBLE), store.statuses.value)
    }

    @Test fun statusOfNormalisesTheHostAndDefaultsToUnknown() {
        Pqc.store.record(PqcHost("api.example.com"), PqcStatus.COMPATIBLE)
        assertEquals(PqcStatus.COMPATIBLE, Pqc.statusOf("API.Example.com"))
        assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf("api.example.com", 8443))
        assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf("other.example.com"))
        assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf("not a host"))
        assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf("api.example.com", -1))
    }
}
