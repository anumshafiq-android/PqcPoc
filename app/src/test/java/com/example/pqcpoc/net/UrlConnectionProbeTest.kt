package com.example.pqcpoc.net

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.Reuse
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket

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
        assertNotNull(raw.timings.handshakeMs)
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

    @Test fun networkChangeDropsTheWarmConnection() = runBlocking {
        val p = probe()
        assertEquals(Reuse.NO, p.run(https.url(), ConnMode.WARM).timings.reused)
        assertEquals(Reuse.YES, p.run(https.url(), ConnMode.WARM).timings.reused)
        p.onNetworkChanged()
        assertEquals(Reuse.NO, p.run(https.url(), ConnMode.WARM).timings.reused)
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

    @Test fun failedHandshakeIsAnErrorAndDoesNotWaitForTheHandshake() = runBlocking {
        https.close()
        https = HttpsTestServer { MockResponse() }
        // the handshake policy is read from peek(), not from the dispatched response
        https.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse()
            override fun peek(): MockResponse = MockResponse().setSocketPolicy(SocketPolicy.FAIL_HANDSHAKE)
        }
        val raw = probe().run(https.url(), ConnMode.FRESH)
        assertNotNull(raw.error)
        assertNull(raw.httpCode)
        assertTrue("totalMs=${raw.timings.totalMs}", raw.timings.totalMs < 1000)
    }

    @Test fun failedRunWithoutASocketReportsNoSocketClass() = runBlocking {
        val p = probe()
        assertNotNull(p.run(https.url(), ConnMode.WARM).socketClass)
        val closedPort = ServerSocket(0).use { it.localPort }
        val raw = p.run("https://localhost:$closedPort/", ConnMode.WARM)
        // on the JVM an unconnected SSL socket is created before connecting, so only the error is asserted here
        assertNotNull(raw.error)
        // a WARM factory exists for this host:port now; a plain-http URL fails without opening a socket
        val plain = p.run(https.url().replaceFirst("https://", "http://"), ConnMode.WARM)
        assertNotNull(plain.error)
        assertNull(plain.socketClass)
        assertEquals(Reuse.UNKNOWN, plain.timings.reused)
    }
}
