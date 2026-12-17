package com.example.pqcpoc.trace

import com.example.pqcpoc.model.Status

object KexClassifier {
    const val HYBRID_GROUP = "X25519MLKEM768"

    private val CLASSICAL = setOf(
        "x25519", "x448", "p-256", "p-384", "p-521", "secp256r1", "secp384r1", "secp521r1",
    )

    fun classify(kex: String?, error: Throwable?): Status {
        if (error != null) return Status.FAILED
        val k = kex?.trim().orEmpty()
        return when {
            k.isEmpty() -> Status.UNVERIFIED
            k.equals(HYBRID_GROUP, ignoreCase = true) -> Status.HYBRID
            k.lowercase() in CLASSICAL -> Status.CLASSICAL
            else -> Status.UNVERIFIED
        }
    }
}
