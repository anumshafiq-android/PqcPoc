package io.github.anumshafiqandroid.pqc.sample

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.anumshafiqandroid.pqc.enablePqc
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

/** What enablePqc() keeps from the app's own TLS setup, with the real bundled TLS library. */
@RunWith(AndroidJUnit4::class)
class EnablePqcTest {
    private val serverCert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val clientCert = HeldCertificate.Builder().commonName("client").build()
    private val clientTls = HandshakeCertificates.Builder()
        .addTrustedCertificate(serverCert.certificate).heldCertificate(clientCert).build()

    @Test fun keepsTheAppsTrustManagerAndItsOwnFactoryWhenCalledAgain() {
        val factory = clientTls.sslSocketFactory()
        val first = OkHttpClient.Builder().sslSocketFactory(factory, clientTls.trustManager).enablePqc().build()
        assertSame(clientTls.trustManager, first.x509TrustManager)
        assertNotSame("bundled TLS is in use", factory, first.sslSocketFactory)

        val second = first.newBuilder().enablePqc().build()
        assertSame("same factory, so connections are still reused", first.sslSocketFactory, second.sslSocketFactory)
    }

    @Test fun sendsTheClientCertificateFromKeyManagers() {
        val serverTls = HandshakeCertificates.Builder()
            .heldCertificate(serverCert).addTrustedCertificate(clientCert.certificate).build()
        val server = MockWebServer()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.requireClientAuth()
        server.enqueue(MockResponse())
        server.start()
        val original = clientTls.sslSocketFactory()
        val client = OkHttpClient.Builder()
            .sslSocketFactory(original, clientTls.trustManager)
            .enablePqc(listOf(clientTls.keyManager))
            .build()
        assertNotSame("bundled TLS is in use", original, client.sslSocketFactory)
        val request = Request.Builder().url("https://localhost:${server.port}/").build()
        client.newCall(request).execute().use { assertEquals(200, it.code) }
        assertEquals(clientCert.certificate, server.takeRequest().handshake!!.peerCertificates.first())
        server.shutdown()
    }
}
