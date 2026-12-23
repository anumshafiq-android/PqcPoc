package io.github.anumshafiqandroid.pqc

import org.conscrypt.Conscrypt
import java.net.Socket
import java.security.Provider
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** The bundled Conscrypt. Its provider is private to this library and never installed app-wide. */
internal object ConscryptTls {
    private val provider: Provider by lazy { Conscrypt.newProvider() } // loads native code

    fun socketFactory(trust: X509TrustManager, keyManagers: List<KeyManager>): SSLSocketFactory =
        SSLContext.getInstance("TLS", provider)
            .apply { init(keyManagers.takeIf { it.isNotEmpty() }?.toTypedArray(), arrayOf(trust), null) }
            .socketFactory

    fun isOurs(factory: SSLSocketFactory): Boolean = orNull { Conscrypt.isConscrypt(factory) } ?: false

    /** Negotiated group, or null if this socket is not ours or cannot say. */
    fun groupOf(socket: Socket): String? = orNull {
        (socket as? SSLSocket)?.takeIf { Conscrypt.isConscrypt(it) }?.let { Conscrypt.getGroupName(it) }
    }

    private inline fun <T> orNull(block: () -> T): T? = try {
        block()
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }
}
