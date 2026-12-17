package com.example.pqcpoc.net

import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.Reuse
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.Security

/** The JVM has no Play services: SunJSSE stands in for GmsCore_OpenSSL, and the mock server is plain HTTP. */
class PlayServicesProbeTest {
    private lateinit var server: MockWebServer
    private val trace = "fl=1\nh=example\ntls=TLSv1.3\nkex=X25519MLKEM768\n"
    private val sunJsse = Security.getProvider("SunJSSE")
    @Volatile private var propertyDuringRequest: String? = "not read"

    @Before fun setUp() {
        System.clearProperty(NAMED_GROUPS_PROPERTY)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                propertyDuringRequest = System.getProperty(NAMED_GROUPS_PROPERTY) // same JVM as the client
                return MockResponse().setBody(trace)
            }
        }
        server.start()
    }

    @After fun tearDown() { server.shutdown(); System.clearProperty(NAMED_GROUPS_PROPERTY) }

    private fun url() = server.url("/cdn-cgi/trace").toString()

    private fun probe(requestPqc: Boolean, source: () -> java.security.Provider = { sunJsse }) =
        PlayServicesProbe(HttpClientFactory.create(), requestPqc, "25.0.0", source)

    @Test fun libraryAndLabelsNameThePlayServicesProvider() = runBlocking {
        val p = probe(requestPqc = false)
        assertEquals(Library.PLAY_SERVICES, p.library)
        assertTrue(p.libraryVersion, p.libraryVersion.endsWith("+ Play services 25.0.0"))
        val raw = p.run(url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertTrue(raw.tlsProvider, raw.tlsProvider!!.startsWith("SunJSSE "))
        assertTrue(raw.tlsProvider, raw.tlsProvider!!.endsWith("(Play services 25.0.0)"))
        assertNull(raw.kexLocal)
    }

    @Test fun defaultOptionDoesNotTouchTheNamedGroupsProperty() = runBlocking {
        probe(requestPqc = false).run(url(), ConnMode.FRESH)
        assertNull(propertyDuringRequest)
    }

    @Test fun pqcOptionSetsThePropertyDuringTheRequestAndRestoresIt() = runBlocking {
        System.setProperty(NAMED_GROUPS_PROPERTY, "P-256")
        val p = probe(requestPqc = true)
        assertEquals(Library.PLAY_SERVICES_PQC, p.library)
        val raw = p.run(url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertEquals(PQC_NAMED_GROUPS, propertyDuringRequest)
        assertEquals("P-256", System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun warmRunsReuseTheConnection() = runBlocking {
        val p = probe(requestPqc = false)
        p.run(url(), ConnMode.FRESH)
        assertEquals(Reuse.YES, p.run(url(), ConnMode.WARM).timings.reused)
    }

    @Test fun installFailureIsAFailedRunWithTheReason() = runBlocking {
        val raw = probe(requestPqc = false) { throw PlayServicesTlsUnavailable("Google Play services is not available (code 1)") }
            .run(url(), ConnMode.FRESH)
        assertTrue(raw.error is PlayServicesTlsUnavailable)
        assertEquals("GmsCore_OpenSSL (unavailable)", raw.tlsProvider)
        assertNull(raw.httpCode)
    }
}
