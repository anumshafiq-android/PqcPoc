package com.example.pqcpoc.net

/** Standard JSSE property Conscrypt reads for the key-exchange groups it offers. */
internal const val NAMED_GROUPS_PROPERTY = "jdk.tls.namedGroups"

/** Hybrid first, classical X25519 as fallback. */
internal const val PQC_NAMED_GROUPS = "X25519MLKEM768,X25519"

/**
 * Sets [NAMED_GROUPS_PROPERTY] to [value] while [block] runs, then restores the previous value (or clears it).
 * The property is app-wide: this is safe only because the app never runs two probes at once.
 */
internal inline fun <T> withNamedGroups(value: String, block: () -> T): T {
    val previous = System.getProperty(NAMED_GROUPS_PROPERTY)
    System.setProperty(NAMED_GROUPS_PROPERTY, value)
    try {
        return block()
    } finally {
        if (previous == null) System.clearProperty(NAMED_GROUPS_PROPERTY) else System.setProperty(NAMED_GROUPS_PROPERTY, previous)
    }
}
