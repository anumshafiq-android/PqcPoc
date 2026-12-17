package com.example.pqcpoc.trace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceParserTest {
    @Test fun parsesNormalTrace() {
        val map = TraceParser.parse("fl=1\nh=www.cloudflare.com\ntls=TLSv1.3\nkex=X25519MLKEM768\n")
        assertEquals("TLSv1.3", map["tls"])
        assertEquals("X25519MLKEM768", map["kex"])
        assertEquals("www.cloudflare.com", map["h"])
    }

    @Test fun handlesWindowsLineEndingsAndBlankLines() {
        val map = TraceParser.parse("tls=TLSv1.3\r\n\r\nkex=X25519\r\n")
        assertEquals(mapOf("tls" to "TLSv1.3", "kex" to "X25519"), map)
    }

    @Test fun keepsUnknownKeysAndValuesContainingEquals() {
        val map = TraceParser.parse("newfield=yes\na=b=c")
        assertEquals("yes", map["newfield"])
        assertEquals("b=c", map["a"])
    }

    @Test fun ignoresLinesWithoutEquals() {
        assertEquals(mapOf("tls" to "TLSv1.3"), TraceParser.parse("garbage\ntls=TLSv1.3"))
    }

    @Test fun emptyOrNullBodyGivesEmptyMap() {
        assertTrue(TraceParser.parse(null).isEmpty())
        assertTrue(TraceParser.parse("").isEmpty())
        assertTrue(TraceParser.parse("   \n ").isEmpty())
    }
}
