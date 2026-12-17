package com.example.pqcpoc.net

import com.example.pqcpoc.model.Reuse
import org.chromium.net.RequestFinishedInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Date

class CronetTimingsTest {
    private fun metrics(sslStart: Date?, sslEnd: Date?, reused: Boolean) = object : RequestFinishedInfo.Metrics() {
        override fun getSslStart() = sslStart
        override fun getSslEnd() = sslEnd
        override fun getSocketReused() = reused
        override fun getReceivedByteCount(): Long? = null
        override fun getSentByteCount(): Long? = null
        override fun getTotalTimeMs(): Long? = null
        override fun getTtfbMs(): Long? = null
        override fun getConnectEnd(): Date? = null
        override fun getConnectStart(): Date? = null
        override fun getDnsEnd(): Date? = null
        override fun getDnsStart(): Date? = null
        override fun getPushEnd(): Date? = null
        override fun getPushStart(): Date? = null
        override fun getRequestEnd(): Date? = null
        override fun getRequestStart(): Date? = null
        override fun getResponseStart(): Date? = null
        override fun getSendingEnd(): Date? = null
        override fun getSendingStart(): Date? = null
    }

    @Test fun newConnectionGivesHandshakeTimeAndNoReuse() {
        val t = cronetTimings(metrics(Date(1_000), Date(1_042), reused = false), totalMs = 90)
        assertEquals(42L, t.handshakeMs)
        assertEquals(90L, t.totalMs)
        assertEquals(Reuse.NO, t.reused)
    }

    @Test fun reusedConnectionHasNoHandshake() {
        val t = cronetTimings(metrics(null, null, reused = true), totalMs = 20)
        assertNull(t.handshakeMs)
        assertEquals(Reuse.YES, t.reused)
    }

    @Test fun missingMetricsAreUnknown() {
        val t = cronetTimings(null, totalMs = 20)
        assertNull(t.handshakeMs)
        assertEquals(Reuse.UNKNOWN, t.reused)
    }
}
