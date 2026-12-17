package com.example.pqcpoc.net

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.Reuse
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** HttpsURLConnection against an HTTPS mock server; the test trust store is injected through baseFactory. */
class UrlConnectionProbeTest {
    private val trace = "fl=1\nh=example\ntls=TLSv1.3\nkex=X25519MLKEM768\n"
    @Volatile private var propertyDuringRequest: String? = "not read"
    private lateinit var https: HttpsTestServer

    @Before fun setUp() {
        System.clearProperty(NAMED_GROUPS_PROPERTY)
        https = HttpsTestServer {
            propertyDuringRequest = System.getProperty(NAMED_GROUPS_PROPERTY)
            MockResponse().setBody(trace)
        }
    }

    @After fun tearDown() { https.close(); System.clearProperty(NAMED_GROUPS_PROPERTY) }

    private fun probe(requestPqc: Boolean = false) = UrlConnectionProbe(requestPqc) { https.clientSocketFactory }

    @Test fun getReturnsTheBodyAndRecordsTheSocket() = runBlocking {
        val p = probe()
        assertEquals(Library.URLCONNECTION, p.library)
        val raw = p.run(https.url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertEquals(200, raw.httpCode)
        assertEquals(trace, raw.body)
        assertNotNull(raw.socketClass)
        assertTrue(raw.tlsVersionLocal, raw.tlsVersionLocal!!.startsWith("TLSv1"))
        assertNotNull(raw.cipherSuite)
        assertEquals(Reuse.NO, raw.timings.reused)
    }

    @Test fun freshRunsNeverReuse() = runBlocking {
        val p = probe()
        assertNull(p.run(https.url(), ConnMode.FRESH).error)
        assertEquals(Reuse.NO, p.run(https.url(), ConnMode.FRESH).timings.reused)
    }

    @Test fun warmRunsReuseTheConnection() = runBlocking {
        val p = probe()
        assertEquals(Reuse.NO, p.run(https.url(), ConnMode.WARM).timings.reused)
        val second = p.run(https.url(), ConnMode.WARM)
        assertNull(second.error)
        assertEquals(Reuse.YES, second.timings.reused)
        assertNotNull(second.socketClass)
    }

    @Test fun pqcOptionSetsThePropertyDuringTheRequestAndRestoresIt() = runBlocking {
        System.setProperty(NAMED_GROUPS_PROPERTY, "P-256")
        val p = probe(requestPqc = true)
        assertEquals(Library.URLCONNECTION_PQC, p.library)
        assertNull(p.run(https.url(), ConnMode.FRESH).error)
        assertEquals(PQC_NAMED_GROUPS, propertyDuringRequest)
        assertEquals("P-256", System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun defaultOptionDoesNotTouchTheProperty() = runBlocking {
        assertNull(probe().run(https.url(), ConnMode.FRESH).error)
        assertNull(propertyDuringRequest)
    }

    @Test fun invalidUrlIsAFailureNotACrash() = runBlocking {
        val raw = probe().run("not a url", ConnMode.FRESH)
        assertNotNull(raw.error)
        assertNull(raw.httpCode)
        assertEquals(Reuse.UNKNOWN, raw.timings.reused)
    }
}
