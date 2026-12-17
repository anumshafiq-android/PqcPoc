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
import org.junit.Before
import org.junit.Test
import java.security.Security

class PlatformPqcProbeTest {
    private val trace = "fl=1\nh=example\ntls=TLSv1.3\nkex=X25519MLKEM768\n"
    private val sunJsse = Security.getProvider("SunJSSE")
    private lateinit var server: MockWebServer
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

    @Test fun okHttpPqcSetsThePropertyDuringTheRequestAndRestoresIt() = runBlocking {
        System.setProperty(NAMED_GROUPS_PROPERTY, "P-256")
        val p = OkHttpProbe(HttpClientFactory.create(), requestPqc = true)
        assertEquals(Library.OKHTTP_PQC, p.library)
        assertNull(p.run(url(), ConnMode.FRESH).error)
        assertEquals(PQC_NAMED_GROUPS, propertyDuringRequest)
        assertEquals("P-256", System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun retrofitPqcSetsThePropertyDuringTheRequestAndRestoresIt() = runBlocking {
        val p = RetrofitProbe(HttpClientFactory.create(), requestPqc = true)
        assertEquals(Library.RETROFIT_PQC, p.library)
        assertNull(p.run(url(), ConnMode.FRESH).error)
        assertEquals(PQC_NAMED_GROUPS, propertyDuringRequest)
        assertNull(System.getProperty(NAMED_GROUPS_PROPERTY))
    }

    @Test fun defaultProbesDoNotTouchTheProperty() = runBlocking {
        val base = HttpClientFactory.create()
        assertNull(OkHttpProbe(base).run(url(), ConnMode.FRESH).error)
        assertNull(propertyDuringRequest)
        assertNull(RetrofitProbe(base).run(url(), ConnMode.FRESH).error)
        assertNull(propertyDuringRequest)
    }

    @Test fun pqcAndDefaultRunsDoNotShareConnections() = runBlocking {
        HttpsTestServer { MockResponse().setBody(trace) }.use { https ->
            val base = HttpClientFactory.create()
            val default = OkHttpProbe(base, requestPqc = false, pin = PlatformTlsPin(https.trust) { sunJsse })
            val pqc = OkHttpProbe(base, requestPqc = true, pin = PlatformTlsPin(https.trust) { sunJsse })
            assertNull(default.run(https.url(), ConnMode.FRESH).error)
            val first = pqc.run(https.url(), ConnMode.WARM)
            assertNull(first.error)
            assertEquals(Reuse.NO, first.timings.reused) // the default run's connection is not reused
            assertEquals(Reuse.YES, pqc.run(https.url(), ConnMode.WARM).timings.reused)
        }
    }
}
