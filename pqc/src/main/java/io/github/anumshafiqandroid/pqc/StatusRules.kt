package io.github.anumshafiqandroid.pqc

import okhttp3.TlsVersion

internal const val HYBRID_GROUP = "X25519MLKEM768"

private val CLASSICAL_GROUPS = setOf(
    "x25519", "x448", "p-256", "p-384", "p-521", "secp256r1", "secp384r1", "secp521r1",
)

/** [tls] is null for plain HTTP. [group] is null when the TLS stack cannot report it. */
internal fun statusFor(tls: TlsVersion?, group: String?): PqcStatus = when {
    tls == null -> PqcStatus.UNKNOWN
    tls != TlsVersion.TLS_1_3 -> PqcStatus.NOT_COMPATIBLE // hybrid groups exist only in TLS 1.3
    group == null -> PqcStatus.UNKNOWN
    group.equals(HYBRID_GROUP, ignoreCase = true) -> PqcStatus.COMPATIBLE
    group.lowercase() in CLASSICAL_GROUPS -> PqcStatus.NOT_COMPATIBLE
    else -> PqcStatus.UNKNOWN
}
