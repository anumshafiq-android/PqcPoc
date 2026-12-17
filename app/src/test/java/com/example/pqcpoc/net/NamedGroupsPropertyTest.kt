package com.example.pqcpoc.net

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class NamedGroupsPropertyTest {
    private var saved: String? = null

    @Before fun save() { saved = System.getProperty(NAMED_GROUPS_PROPERTY); System.clearProperty(NAMED_GROUPS_PROPERTY) }
    @After fun restore() { saved?.let { System.setProperty(NAMED_GROUPS_PROPERTY, it) } ?: System.clearProperty(NAMED_GROUPS_PROPERTY) }

    @Test fun setsTheValueOnlyInsideTheBlockAndClearsWhenThereWasNone() {
        val seen = withNamedGroups(PQC_NAMED_GROUPS) { System.getProperty(NAMED_GROUPS_PROPERTY) }
        assertEquals("X25519MLKEM768,X25519", seen)
        assertNull(System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun restoresAPreviousValue() {
        System.setProperty(NAMED_GROUPS_PROPERTY, "P-256")
        withNamedGroups(PQC_NAMED_GROUPS) { }
        assertEquals("P-256", System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun restoresWhenTheBlockThrows() {
        System.setProperty(NAMED_GROUPS_PROPERTY, "P-256")
        try {
            withNamedGroups(PQC_NAMED_GROUPS) { throw IllegalStateException("boom") }
            fail("expected the exception to propagate")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
        assertEquals("P-256", System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun returnsTheBlockResult() {
        assertEquals(42, withNamedGroups(PQC_NAMED_GROUPS) { 42 })
    }
}
