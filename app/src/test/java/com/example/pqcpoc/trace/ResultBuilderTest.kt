package com.example.pqcpoc.trace

import com.example.pqcpoc.model.*
import org.junit.Assert.*
import org.junit.Test
import javax.net.ssl.SSLHandshakeException

class ResultBuilderTest {
    private val URL = "https://www.cloudflare.com/cdn-cgi/trace"
    private val net = NetworkSnapshot(NetworkType.WIFI, "Office", false)

    private fun raw(body: String?, error: Throwable? = null) = RawOutcome(
        httpCode = if (error == null) 200 else null,
        httpProtocol = if (error == null) "h2" else null,
        body = body,
        tlsVersionLocal = "TLSv1.3",
        cipherSuite = "TLS_AES_128_GCM_SHA256",
        timings = Timings(80, 200, Reuse.NO),
        error = error,
    )

    @Test fun hybridTraceBuildsFullResult() {
        val r = ResultBuilder.build(
            3, 1000L, Library.OKHTTP, "4.12.0", ConnMode.FRESH, net, URL,
            raw("ip=203.0.113.9\ntls=TLSv1.3\nkex=X25519MLKEM768\nhttp=http/2\ncolo=LHR"),
        )
        assertEquals(3, r.runId)
        assertEquals(Status.HYBRID, r.status)
        assertEquals("TLSv1.3", r.tlsVersionTrace)
        assertEquals("X25519MLKEM768", r.kex)
        assertEquals("http/2", r.httpProtocol)
        assertEquals("LHR", r.colo)
        assertEquals("TLS_AES_128_GCM_SHA256", r.cipherSuite)
        assertTrue(r.rawTraceRedacted!!.contains("ip=[REDACTED]"))
        assertFalse(r.rawTraceRedacted!!.contains("203.0.113.9"))
        assertNull(r.errorMessage)
        assertEquals(URL, r.url)
    }

    @Test fun failureKeepsErrorDetails() {
        val r = ResultBuilder.build(
            1, 0L, Library.RETROFIT, "3.0.0", ConnMode.WARM, net, URL, raw(null, SSLHandshakeException("boom")),
        )
        assertEquals(Status.FAILED, r.status)
        assertEquals("SSLHandshakeException", r.errorClass)
        assertEquals("TLS handshake failed: boom", r.errorMessage)
        assertNull(r.rawTraceRedacted)
    }

    @Test fun missingKexIsUnverified() {
        val r = ResultBuilder.build(1, 0L, Library.OKHTTP, "4.12.0", ConnMode.FRESH, net, URL, raw("tls=TLSv1.3"))
        assertEquals(Status.UNVERIFIED, r.status)
        assertNull(r.kex)
        assertEquals("h2", r.httpProtocol) // falls back to OkHttp's protocol when trace has no http=
    }

    @Test fun nonTraceBodyIsHiddenNotStored() {
        val html = "<html><head><meta charset=\"utf-8\"></head>\n<body>Your IP: 203.0.113.9</body></html>"
        val r = ResultBuilder.build(1, 0L, Library.OKHTTP, "4.12.0", ConnMode.FRESH, net, URL,
            raw(html).copy(httpCode = 403))
        assertEquals(Status.UNVERIFIED, r.status)
        assertEquals(403, r.httpCode)
        assertFalse(r.rawTraceRedacted!!.contains("203.0.113.9"))
        assertTrue(r.rawTraceRedacted!!.startsWith("[non-trace response hidden"))
    }

    @Test fun nonTraceBodyNeverYieldsKex() {
        val html = "<html>\nkex=X25519MLKEM768\ntls=TLSv1.3\n</html>"
        val r = ResultBuilder.build(1, 0L, Library.OKHTTP, "4.12.0", ConnMode.FRESH, net, URL, raw(html))
        assertNull(r.kex)
        assertNull(r.tlsVersionTrace)
        assertNotEquals(Status.HYBRID, r.status)
        assertTrue(r.rawTraceRedacted!!.startsWith(ResultBuilder.NON_TRACE_PREFIX))
    }

    @Test fun copiesTlsProviderAndLocalGroup() {
        val r = ResultBuilder.build(
            1, 0L, Library.CONSCRYPT, "4.12.0 + 2.10.0", ConnMode.FRESH, net, URL,
            raw("tls=TLSv1.3\nkex=X25519MLKEM768").copy(
                tlsProvider = "Conscrypt 2.10.0 (bundled)", kexLocal = "X25519MLKEM768",
            ),
        )
        assertEquals("Conscrypt 2.10.0 (bundled)", r.tlsProvider)
        assertEquals("X25519MLKEM768", r.kexLocal)
        assertEquals(Status.HYBRID, r.status)
    }

    @Test fun localGroupNeverDecidesStatus() {
        val classical = ResultBuilder.build(
            1, 0L, Library.CONSCRYPT, "v", ConnMode.FRESH, net, URL,
            raw("tls=TLSv1.3\nkex=X25519").copy(kexLocal = "X25519MLKEM768"),
        )
        assertEquals(Status.CLASSICAL, classical.status)
        val failed = ResultBuilder.build(
            2, 0L, Library.CONSCRYPT, "v", ConnMode.FRESH, net, URL,
            raw(null, SSLHandshakeException("boom")).copy(kexLocal = "X25519MLKEM768"),
        )
        assertEquals(Status.FAILED, failed.status)
    }

    @Test fun libraryConscryptHasReadableLabel() = assertEquals("OkHttp + Conscrypt", Library.CONSCRYPT.label)

    @Test fun socketClassIsCopiedToTheResult() {
        val raw = RawOutcome(200, "http/2", "kex=X25519\n", "TLSv1.3", null, Timings(1, 2, Reuse.NO), null,
            socketClass = "com.android.org.conscrypt.Java8EngineSocket")
        val r = ResultBuilder.build(1, 0, Library.OKHTTP, "x", ConnMode.FRESH, NetworkSnapshot(NetworkType.WIFI, "w", false), "https://h/", raw)
        assertEquals("com.android.org.conscrypt.Java8EngineSocket", r.socketClass)
    }
}
