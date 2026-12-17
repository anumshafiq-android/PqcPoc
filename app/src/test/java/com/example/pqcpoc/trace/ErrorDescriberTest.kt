package com.example.pqcpoc.trace

import com.example.pqcpoc.net.CronetUnavailable
import com.example.pqcpoc.net.PlayServicesTlsUnavailable
import org.chromium.net.CronetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class ErrorDescriberTest {
    @Test fun dns() = assertEquals("DNS/network unavailable: x", ErrorDescriber.describe(UnknownHostException("x")))

    @Test fun timeout() = assertEquals("Timeout: t", ErrorDescriber.describe(SocketTimeoutException("t")))

    @Test fun certificateFailureWrappedInHandshake() {
        val e = SSLHandshakeException("chain invalid").apply { initCause(CertificateException("expired")) }
        assertTrue(ErrorDescriber.describe(e).startsWith(ErrorDescriber.CERT_FAILED))
    }

    @Test fun peerUnverifiedIsCertificateFailure() {
        assertTrue(ErrorDescriber.describe(SSLPeerUnverifiedException("host")).startsWith(ErrorDescriber.CERT_FAILED))
    }

    @Test fun plainHandshakeFailure() =
        assertEquals("TLS handshake failed: hs", ErrorDescriber.describe(SSLHandshakeException("hs")))

    @Test fun anythingElse() = assertEquals("Request failed: io", ErrorDescriber.describe(IOException("io")))

    @Test fun callTimeoutIsATimeout() =
        assertEquals("Timeout: timeout", ErrorDescriber.describe(InterruptedIOException("timeout")))

    @Test fun otherInterruptedIoIsNotATimeout() =
        assertEquals("Request failed: interrupted", ErrorDescriber.describe(InterruptedIOException("interrupted")))

    @Test fun localIpv4IsScrubbedButHostnameKept() {
        val msg = ErrorDescriber.describe(SocketTimeoutException(
            "failed to connect to www.cloudflare.com/104.16.123.96 (port 443) from /192.168.1.23 (port 51234) after 15000ms"))
        assertFalse(msg, msg.contains("192.168.1.23"))
        assertFalse(msg, msg.contains("104.16.123.96"))
        assertTrue(msg, msg.contains("www.cloudflare.com"))
        assertTrue(msg, msg.contains("from [REDACTED]"))
    }

    @Test fun localIpv6IsScrubbed() {
        val msg = ErrorDescriber.describe(SocketTimeoutException("failed to connect to x.example from /2a02:1234:5678::1 (port 5) after 1ms"))
        assertFalse(msg, msg.contains("2a02"))
        assertTrue(msg, msg.contains("x.example"))
    }

    @Test fun bareIpv6AndTimesAreHandled() {
        val msg = ErrorDescriber.describe(IOException("peer fe80::1 and 2001:db8:0:0:0:0:0:1 at 12:30 ok"))
        assertFalse(msg, msg.contains("fe80"))
        assertFalse(msg, msg.contains("2001:db8"))
        assertTrue(msg, msg.contains("12:30"))
    }

    @Test fun playServicesUnavailableNamesTheReason() {
        assertEquals(
            "Play services TLS unavailable: Google Play services is not available (code 1)",
            ErrorDescriber.describe(PlayServicesTlsUnavailable("Google Play services is not available (code 1)")),
        )
    }

    @Test fun cronetUnavailableNamesTheReason() {
        assertEquals(
            "Cronet unavailable: App-Packaged-Cronet-Provider not available",
            ErrorDescriber.describe(CronetUnavailable("App-Packaged-Cronet-Provider not available")),
        )
    }

    @Test fun cronetCertificateErrorsAreCertificateFailures() {
        val e = object : CronetException("Exception in CronetUrlRequest: net::ERR_CERT_DATE_INVALID", null) {}
        assertTrue(ErrorDescriber.describe(e).startsWith(ErrorDescriber.CERT_FAILED))
    }

    @Test fun cronetCertificateTransparencyErrorIsCertificateFailure() {
        val e = object : CronetException("Exception in CronetUrlRequest: net::ERR_CERTIFICATE_TRANSPARENCY_REQUIRED", null) {}
        assertTrue(ErrorDescriber.describe(e).startsWith(ErrorDescriber.CERT_FAILED))
    }
}
