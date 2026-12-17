package com.example.pqcpoc.trace

import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.NetworkType

object Redactor {
    private val REDACTED_KEYS = setOf("ip", "loc", "uag")

    fun redactTrace(body: String?): String? = body
        ?.lineSequence()
        ?.map { it.trimEnd('\r') }
        ?.filter { it.isNotEmpty() }
        ?.joinToString("\n") { line ->
            val key = line.substringBefore('=', missingDelimiterValue = "").trim().lowercase()
            if (key in REDACTED_KEYS) "$key=[REDACTED]" else line
        }
}

/** Labels networks for display/export. Anonymous numbers are stable for this instance's lifetime. */
class NetworkLabeler {
    private val wifiIds = mutableMapOf<String, Int>()

    @Synchronized
    fun label(n: NetworkSnapshot, includeName: Boolean): String {
        val base = when (n.type) {
            NetworkType.WIFI -> when {
                n.name == null -> "Wi-Fi (name unavailable)"
                includeName -> "Wi-Fi \"${n.name}\"" + if (n.userLabel) " (user label)" else ""
                else -> "Wi-Fi #${wifiIds.getOrPut(n.name) { wifiIds.size + 1 }}"
            }
            NetworkType.MOBILE -> "Mobile: ${n.name ?: "unknown carrier"}"
            NetworkType.OTHER -> "Other network"
            NetworkType.NONE -> "No network"
        }
        return if (n.vpnOrProxy) "$base [VPN/proxy]" else base
    }
}
