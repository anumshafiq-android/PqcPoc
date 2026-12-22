package io.github.anumshafiqandroid.pqc

import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl

/** How the most recent connection to a host was protected. */
public enum class PqcStatus {
    /** Hybrid key exchange (X25519MLKEM768) was negotiated. */
    COMPATIBLE,

    /** The connection fell back to classical key exchange. */
    NOT_COMPATIBLE,

    /** Could not be determined. Never treat this as compatible. */
    UNKNOWN,
}

/** A server. In [Pqc.statuses], [host] is lower case and in punycode, as OkHttp writes it. */
public data class PqcHost(val host: String, val port: Int = 443)

/** Connection status per host, for every client set up with [enablePqc]. Kept in memory only. */
public object Pqc {
    internal val store = StatusStore()

    /** All observed hosts, updated live. A host that is absent is [PqcStatus.UNKNOWN]. */
    @JvmStatic
    public val statuses: StateFlow<Map<PqcHost, PqcStatus>> get() = store.statuses

    /** Status of one host. [PqcStatus.UNKNOWN] if it was not contacted yet or is not a valid host name. */
    @JvmStatic
    @JvmOverloads
    public fun statusOf(host: String, port: Int = 443): PqcStatus {
        val key = pqcHostOrNull(host, port) ?: return PqcStatus.UNKNOWN
        return statuses.value[key] ?: PqcStatus.UNKNOWN
    }
}

internal fun HttpUrl.toPqcHost() = PqcHost(host, port)

internal fun pqcHostOrNull(host: String, port: Int): PqcHost? = try {
    HttpUrl.Builder().scheme("https").host(host).port(port).build().toPqcHost()
} catch (_: IllegalArgumentException) {
    null
}
