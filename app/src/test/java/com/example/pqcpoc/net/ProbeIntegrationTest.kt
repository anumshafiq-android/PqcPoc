package com.example.pqcpoc.net

import com.example.pqcpoc.model.*
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.Socket

class ProbeIntegrationTest {
    private lateinit var server: MockWebServer
    private val trace = "fl=1\nh=example\nip=203.0.113.9\ntls=TLSv1.3\nkex=X25519MLKEM768\nhttp=http/1.1\ncolo=LHR\n"

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun url() = server.url("/cdn-cgi/trace").toString()

    @Test fun okHttpAndRetrofitReturnTheSameTrace() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody(trace)) }
        val client = HttpClientFactory.create()
        val a = OkHttpProbe(client).run(url(), ConnMode.FRESH)
        val b = RetrofitProbe(client).run(url(), ConnMode.FRESH)
        assertNull(a.error); assertNull(b.error)
        assertEquals(200, a.httpCode); assertEquals(200, b.httpCode)
        assertEquals(a.body, b.body)
        val net = NetworkSnapshot(NetworkType.WIFI, "Test", false)
        assertEquals(Status.HYBRID, ResultBuilder.build(1, 0, Library.OKHTTP, "x", ConnMode.FRESH, net, url(), a).status)
        assertEquals(Status.HYBRID, ResultBuilder.build(2, 0, Library.RETROFIT, "x", ConnMode.FRESH, net, url(), b).status)
    }

    @Test fun droppedConnectionIsAFailureNotACrashAndNotRetried() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setBody(trace)) // a silent retry would hit this and succeed
        val raw = OkHttpProbe(HttpClientFactory.create()).run(url(), ConnMode.FRESH)
        assertNotNull(raw.error) // retryOnConnectionFailure(false): exactly one attempt
        assertNull(raw.httpCode)
        assertEquals(Reuse.NO, raw.timings.reused)
    }

    @Test fun invalidUrlIsAFailureNotACrash() = runBlocking {
        val raw = RetrofitProbe(HttpClientFactory.create()).run("not a url", ConnMode.FRESH)
        assertNotNull(raw.error)
        assertTrue(raw.timings.totalMs < 5_000)
    }

    @Test fun warmSecondCallReusesTheConnection() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody(trace)) }
        val probe = OkHttpProbe(HttpClientFactory.create())
        val first = probe.run(url(), ConnMode.WARM)
        val second = probe.run(url(), ConnMode.WARM)
        assertEquals(Reuse.NO, first.timings.reused)
        assertEquals(Reuse.YES, second.timings.reused)
    }

    @Test fun freshCallsNeverReuse() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody(trace)) }
        val probe = OkHttpProbe(HttpClientFactory.create())
        probe.run(url(), ConnMode.FRESH)
        val second = probe.run(url(), ConnMode.FRESH)
        assertEquals(Reuse.NO, second.timings.reused)
    }

    @Test fun totalTimeIsRecordedAndHandshakeUnavailableWithoutTls() = runBlocking {
        server.enqueue(MockResponse().setBody(trace))
        val raw = OkHttpProbe(HttpClientFactory.create()).run(url(), ConnMode.FRESH)
        assertTrue(raw.timings.totalMs >= 0)
        assertNull(raw.timings.handshakeMs) // plain HTTP mock: no TLS handshake events
    }

    @Test fun redirectsAreReportedNotFollowed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/elsewhere"))
        server.enqueue(MockResponse().setBody(trace))
        val raw = OkHttpProbe(HttpClientFactory.create()).run(url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertEquals(302, raw.httpCode)
    }

    @Test fun bodiesAreCapped() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody("a".repeat(200_000))) }
        val client = HttpClientFactory.create()
        val a = OkHttpProbe(client).run(url(), ConnMode.FRESH)
        val b = RetrofitProbe(client).run(url(), ConnMode.FRESH)
        assertNull(a.error); assertNull(b.error)
        assertEquals(65_536, a.body!!.length)
        assertEquals(65_536, b.body!!.length)
    }

    @Test fun platformProbesRecordThePlatformProviderAndNoLocalGroup() = runBlocking {
        server.enqueue(MockResponse().setBody(trace))
        val raw = OkHttpProbe(HttpClientFactory.create()).run(url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertEquals(TlsProviders.platformLabel(), raw.tlsProvider)
        assertNull(raw.kexLocal)
    }

    @Test fun subclassHooksSetProviderCustomiseClientAndReadLocalGroup() = runBlocking {
        server.enqueue(MockResponse().setBody(trace))
        val probe = object : OkHttpBasedProbe(HttpClientFactory.create()) {
            override val library = Library.CONSCRYPT
            override val libraryVersion = "test"
            override val tlsProviderLabel: String? = "Test provider"
            override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder =
                builder.addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("X-Probe", "custom").build()) }
            override fun localGroup(socket: Socket): String? = "TEST-GROUP"
            override suspend fun execute(client: OkHttpClient, url: String) = executeGet(client, url)
        }
        val raw = probe.run(url(), ConnMode.FRESH)
        assertNull(raw.error)
        assertEquals("Test provider", raw.tlsProvider)
        assertEquals("TEST-GROUP", raw.kexLocal)
        assertEquals("custom", server.takeRequest().getHeader("X-Probe"))
    }

    @Test fun localGroupIsAlsoReadOnAWarmReusedConnection() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody(trace)) }
        val probe = object : OkHttpBasedProbe(HttpClientFactory.create()) {
            override val library = Library.CONSCRYPT
            override val libraryVersion = "test"
            override fun localGroup(socket: Socket): String? = "TEST-GROUP"
            override suspend fun execute(client: OkHttpClient, url: String) = executeGet(client, url)
        }
        probe.run(url(), ConnMode.FRESH)
        val warm = probe.run(url(), ConnMode.WARM)
        assertEquals(Reuse.YES, warm.timings.reused)
        assertEquals("TEST-GROUP", warm.kexLocal)
    }

    @Test fun clientBuildFailureIsReportedAsAnErrorNotThrown() = runBlocking {
        val probe = object : OkHttpBasedProbe(HttpClientFactory.create()) {
            override val library = Library.CONSCRYPT
            override val libraryVersion = "test"
            override fun customize(builder: OkHttpClient.Builder): OkHttpClient.Builder = throw IllegalStateException("boom")
            override suspend fun execute(client: OkHttpClient, url: String) = executeGet(client, url)
        }
        val raw = probe.run(url(), ConnMode.FRESH)
        assertNotNull(raw.error)
        assertTrue(raw.error is IllegalStateException)
    }

    @Test fun everyRunRecordsTheSocketClass() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setBody(trace)) }
        val probe = OkHttpProbe(HttpClientFactory.create())
        val fresh = probe.run(url(), ConnMode.FRESH)
        val warm = probe.run(url(), ConnMode.WARM)
        assertEquals("java.net.Socket", fresh.socketClass) // plain HTTP mock: no TLS socket
        assertEquals(Reuse.YES, warm.timings.reused)
        assertEquals("java.net.Socket", warm.socketClass) // also read on a reused connection
    }
}
