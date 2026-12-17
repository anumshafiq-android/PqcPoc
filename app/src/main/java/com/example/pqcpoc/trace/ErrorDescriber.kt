package com.example.pqcpoc.trace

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
            t is UnknownHostException -> "DNS/network unavailable"
            t is SocketTimeoutException -> "Timeout"
            isCertificateFailure(t) -> CERT_FAILED // checked before SSLHandshakeException: cert errors are wrapped in it
            t is SSLHandshakeException -> "TLS handshake failed"
            else -> "Request failed"
        }
        return "$summary: ${t.message ?: t.javaClass.simpleName}"
    }

    private fun isCertificateFailure(t: Throwable): Boolean {
        var c: Throwable? = t
        while (c != null) {
            if (c is SSLPeerUnverifiedException || c is CertificateException || c is CertPathValidatorException) return true
            c = c.cause
        }
        return false
    }
}
