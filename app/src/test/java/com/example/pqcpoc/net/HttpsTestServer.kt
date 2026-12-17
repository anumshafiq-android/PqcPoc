package com.example.pqcpoc.net

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** HTTPS MockWebServer for "localhost" with its own CA; clients trust it through [trust] / [clientSocketFactory]. */
internal class HttpsTestServer(private val respond: (RecordedRequest) -> MockResponse) : AutoCloseable {
    private val root = HeldCertificate.Builder().certificateAuthority(0).build()
    private val leaf = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").signedBy(root).build()
    private val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(root.certificate).build()

    val server = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(leaf, root.certificate).build().sslSocketFactory(), false)
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = respond(request)
        }
        start()
    }

    val trust: X509TrustManager get() = clientCerts.trustManager
    val clientSocketFactory: SSLSocketFactory get() = clientCerts.sslSocketFactory()

    fun url(): String = server.url("/cdn-cgi/trace").newBuilder().host("localhost").build().toString()

    override fun close() = server.shutdown()
}
