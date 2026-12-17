package com.example.pqcpoc.trace

import com.example.pqcpoc.net.CronetUnavailable
import com.example.pqcpoc.net.PlayServicesTlsUnavailable
import org.chromium.net.CronetException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

object ErrorDescriber {
    const val CERT_FAILED = "Certificate validation failed"

    fun describe(t: Throwable): String {
        val summary = when {
            t is PlayServicesTlsUnavailable -> "Play services TLS unavailable"
            t is CronetUnavailable -> "Cronet unavailable"
            t is UnknownHostException -> "DNS/network unavailable"
            t is SocketTimeoutException -> "Timeout"
            t is InterruptedIOException && t.message == "timeout" -> "Timeout" // OkHttp callTimeout
            isCertificateFailure(t) -> CERT_FAILED // checked before SSLHandshakeException: cert errors are wrapped in it
            t is SSLHandshakeException -> "TLS handshake failed"
            else -> "Request failed"
        }
        return "$summary: ${scrub(t.message ?: t.javaClass.simpleName)}"
    }

    private val LOCAL_ADDRESS = Regex("""from /\S+ \(port \d+\)""")
    private val IPV4 = Regex("""\b\d{1,3}(\.\d{1,3}){3}\b""")
    // "::" form, or full form with at least 3 colons; plain times like 12:30 have only one colon.
    private val IPV6 = Regex("""(?<![0-9A-Fa-f:])(?:(?:[0-9A-Fa-f]{1,4}:){3,7}[0-9A-Fa-f]{0,4}|(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4})*)?::(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4})*)?)(?![0-9A-Fa-f:])""")

    /** Exception messages can carry the device's own IP ("from /10.0.0.5 (port 1234)"); never export it. */
    internal fun scrub(message: String): String = message
        .replace(LOCAL_ADDRESS, "from [REDACTED]")
        .replace(IPV4, "[REDACTED]")
        .replace(IPV6, "[REDACTED]")

    /** Chromium net error names that mean the certificate (or its pin) was rejected. */
    private val CRONET_CERT_ERRORS = listOf("ERR_CERT_", "ERR_CERTIFICATE_", "ERR_SSL_PINNED_KEY_NOT_IN_CERT_CHAIN")

    private fun isCertificateFailure(t: Throwable): Boolean {
        var c: Throwable? = t
        while (c != null) {
            if (c is SSLPeerUnverifiedException || c is CertificateException || c is CertPathValidatorException) return true
            if (c is CronetException && c.message?.let { m -> CRONET_CERT_ERRORS.any { it in m } } == true) return true
            c = c.cause
        }
        return false
    }
}
