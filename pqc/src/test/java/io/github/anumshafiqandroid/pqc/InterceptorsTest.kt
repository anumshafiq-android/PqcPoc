package io.github.anumshafiqandroid.pqc

import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.TlsVersion
import okhttp3.ConnectionSpec
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.ServerSocket

/** Real TLS connections to local servers. The JVM's TLS cannot report a group, so tests supply one. */
class InterceptorsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store = StatusStore()
    private val leaf = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val server = MockWebServer()
    private val other = MockWebServer()
    private var group: String? = HYBRID_GROUP

    private val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(leaf.certificate).build()
    private val client = OkHttpClient.Builder()
        .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
        .addStatusInterceptors(store) { group }
        .build()

    @Before fun setUp() {
        val certs = HandshakeCertificates.Builder().heldCertificate(leaf).build()
        for (s in listOf(server, other)) {
            s.useHttps(certs.sslSocketFactory(), false)
            s.start()
        }
    }

    @After fun tearDown() {
        client.connectionPool.evictAll()
        server.shutdown()
        other.shutdown()
    }

    private fun url(port: Int, path: String = "/") = "https://localhost:$port$path"
    private fun get(url: String, c: OkHttpClient = client) = c.newCall(Request.Builder().url(url).build()).execute().use { it.body!!.string() }
    private fun status(port: Int) = store.statuses.value[PqcHost("localhost", port)]
    private fun freePort() = ServerSocket(0).use { it.localPort }

    @Test fun reportsTheGroupOfTheConnection() {
        server.enqueue(MockResponse())
        get(url(server.port))
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
    }

    @Test fun reusedConnectionsAreReportedAgain() {
        repeat(2) { server.enqueue(MockResponse()) }
        get(url(server.port))
        store.clear()
        get(url(server.port))
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
        server.takeRequest()
        assertEquals("connection was reused", 1, server.takeRequest().sequenceNumber)
    }

    @Test fun unreadableGroupIsUnknown() {
        group = null
        server.enqueue(MockResponse())
        get(url(server.port))
        assertEquals(PqcStatus.UNKNOWN, status(server.port))
    }

    @Test fun tls12IsNotCompatible() {
        group = null
        server.enqueue(MockResponse())
        val spec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS).tlsVersions(TlsVersion.TLS_1_2).build()
        get(url(server.port), client.newBuilder().connectionSpecs(listOf(spec)).build())
        assertEquals(PqcStatus.NOT_COMPATIBLE, status(server.port))
    }

    @Test fun plainHttpIsUnknown() {
        val plain = MockWebServer().apply { enqueue(MockResponse()); start() }
        get("http://localhost:${plain.port}/")
        assertEquals(PqcStatus.UNKNOWN, status(plain.port))
        plain.shutdown()
    }

    @Test fun failedConnectionReplacesAnEarlierStatusWithUnknown() {
        val port = freePort()
        store.record(PqcHost("localhost", port), PqcStatus.COMPATIBLE)
        assertThrows(IOException::class.java) { get(url(port)) }
        assertEquals(PqcStatus.UNKNOWN, status(port))
    }

    @Test fun rejectedCertificateIsUnknown() {
        val distrusting = OkHttpClient.Builder().addStatusInterceptors(store) { group }.build()
        assertThrows(IOException::class.java) { get(url(server.port), distrusting) }
        assertEquals(PqcStatus.UNKNOWN, status(server.port))
    }

    @Test fun eachRedirectHopIsRecordedUnderItsOwnHost() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", url(other.port)))
        other.enqueue(MockResponse())
        get(url(server.port))
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
        assertEquals(PqcStatus.COMPATIBLE, status(other.port))
    }

    @Test fun failedRedirectTargetIsUnknownAndTheFirstHopKeepsItsStatus() {
        val port = freePort()
        store.record(PqcHost("localhost", port), PqcStatus.COMPATIBLE)
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", url(port)))
        assertThrows(IOException::class.java) { get(url(server.port)) }
        assertEquals(PqcStatus.COMPATIBLE, status(server.port))
        assertEquals(PqcStatus.UNKNOWN, status(port))
    }

    @Test fun cachedResponseDoesNotChangeTheStatus() {
        val caching = client.newBuilder().cache(Cache(tmp.root, 1_000_000)).build()
        server.enqueue(MockResponse().setBody("x").setHeader("Cache-Control", "max-age=600"))
        get(url(server.port), caching)
        store.clear()
        assertEquals("x", get(url(server.port), caching))
        assertEquals(null, status(server.port))
    }

    @Test fun addingTwiceKeepsOneOfEach() {
        val twice = client.newBuilder().addStatusInterceptors(store) { group }.build()
        assertEquals(1, twice.interceptors.size)
        assertEquals(1, twice.networkInterceptors.size)
    }
}
