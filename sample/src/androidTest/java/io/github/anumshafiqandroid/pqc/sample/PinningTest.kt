package io.github.anumshafiqandroid.pqc.sample

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.anumshafiqandroid.pqc.Pqc
import io.github.anumshafiqandroid.pqc.PqcStatus
import io.github.anumshafiqandroid.pqc.enablePqc
import okhttp3.CertificatePinner
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Certificate checks with enablePqc(), against a server on the phone itself. The debug network security config
 * trusts the test CA for *.pin.test and holds the right pin, a wrong pin and no pin for three host names.
 */
@RunWith(AndroidJUnit4::class)
class PinningTest {
    private val held = HeldCertificate.decode(
        javaClass.classLoader!!.getResource("test_server.pem")!!.readText(),
    )
    private val server = MockWebServer()
    private val loopback = object : Dns {
        override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
    }

    @Before fun setUp() {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory(), false)
        server.enqueue(MockResponse())
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After fun tearDown() = server.shutdown()

    private fun get(host: String, pinner: CertificatePinner = CertificatePinner.DEFAULT): Int {
        val client = OkHttpClient.Builder().dns(loopback).certificatePinner(pinner).enablePqc().build()
        return client.newCall(Request.Builder().url("https://$host:${server.port}/").build()).execute().use { it.code }
    }

    private fun assertRejected(type: Class<out Throwable>, host: String, pinner: CertificatePinner = CertificatePinner.DEFAULT) {
        assertThrows(type) { get(host, pinner) }
        assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf(host, server.port))
    }

    @Test fun configPinThatMatchesIsAccepted() = assertEquals(200, get("right.pin.test"))

    @Test fun configPinThatDiffersIsRejected() = assertRejected(SSLHandshakeException::class.java, "wrong.pin.test")

    @Test fun okHttpPinThatMatchesIsAccepted() {
        val pin = CertificatePinner.pin(held.certificate)
        assertEquals(200, get("right.pin.test", CertificatePinner.Builder().add("right.pin.test", pin).build()))
    }

    @Test fun okHttpPinThatDiffersIsRejected() {
        val pin = "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        assertRejected(
            SSLPeerUnverifiedException::class.java, "right.pin.test",
            CertificatePinner.Builder().add("right.pin.test", pin).build(),
        )
    }

    @Test fun certificateForAnotherHostIsRejected() =
        assertRejected(SSLPeerUnverifiedException::class.java, "nopin.pin.test")

    @Test fun untrustedIssuerIsRejected() = assertRejected(SSLHandshakeException::class.java, "untrusted.example")
}
