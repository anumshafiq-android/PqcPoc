package com.example.pqcpoc.trace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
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
}
