package com.example.pqcpoc.trace

import com.example.pqcpoc.model.NetworkSnapshot
import com.example.pqcpoc.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RedactorTest {
    @Test fun redactsIpLocAndUserAgentKeepsTheRest() {
        val raw = "fl=1\r\nip=203.0.113.9\r\nloc=GB\r\nuag=okhttp/4.12.0\r\ntls=TLSv1.3\r\nkex=X25519MLKEM768\r\ncolo=LHR\r\n"
        val expected = "fl=1\nip=[REDACTED]\nloc=[REDACTED]\nuag=[REDACTED]\ntls=TLSv1.3\nkex=X25519MLKEM768\ncolo=LHR"
        assertEquals(expected, Redactor.redactTrace(raw))
    }

    @Test fun nullStaysNull() {
        assertNull(Redactor.redactTrace(null))
    }

    @Test fun redactionIsCaseInsensitiveAndFailsClosed() {
        assertEquals(
            "ip=[REDACTED]\nloc=[REDACTED]\nuag=[REDACTED]\ntls=TLSv1.3",
            Redactor.redactTrace(" IP = 1.2.3.4\nLoc=GB\nUAG=x\ntls=TLSv1.3"),
        )
    }

    @Test fun labelerIsStableUnderConcurrentUse() {
        val labeler = NetworkLabeler()
        val names = (0 until 50).map { "net$it" }
        val seen = Array(8) { arrayOfNulls<String>(50) }
        val threads = List(8) { t ->
            Thread {
                names.forEachIndexed { i, name ->
                    seen[t][i] = labeler.label(NetworkSnapshot(NetworkType.WIFI, name, false), includeName = false)
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        val final = names.map { labeler.label(NetworkSnapshot(NetworkType.WIFI, it, false), includeName = false) }
        assertEquals(50, final.toSet().size)
        for (t in 0 until 8) for (i in 0 until 50) assertEquals(final[i], seen[t][i])
    }

    @Test fun wifiNameShownWhenIncluded() {
        val l = NetworkLabeler()
        assertEquals("Wi-Fi \"Office\"", l.label(NetworkSnapshot(NetworkType.WIFI, "Office", false), includeName = true))
    }

    @Test fun wifiNameAnonymisedWithStableNumbers() {
        val l = NetworkLabeler()
        val office = NetworkSnapshot(NetworkType.WIFI, "Office", false)
        val home = NetworkSnapshot(NetworkType.WIFI, "Home", false)
        assertEquals("Wi-Fi #1", l.label(office, includeName = false))
        assertEquals("Wi-Fi #2", l.label(home, includeName = false))
        assertEquals("Wi-Fi #1", l.label(office, includeName = false))
    }

    @Test fun otherNetworkLabels() {
        val l = NetworkLabeler()
        assertEquals("Wi-Fi (name unavailable)", l.label(NetworkSnapshot(NetworkType.WIFI, null, false), true))
        assertEquals("Mobile: Vodafone", l.label(NetworkSnapshot(NetworkType.MOBILE, "Vodafone", false), false))
        assertEquals("Mobile: unknown carrier", l.label(NetworkSnapshot(NetworkType.MOBILE, null, false), true))
        assertEquals("No network", l.label(NetworkSnapshot(NetworkType.NONE, null, false), true))
        assertEquals("Wi-Fi \"Office\" [VPN/proxy]", l.label(NetworkSnapshot(NetworkType.WIFI, "Office", true), true))
    }

    @Test fun userTypedLabelDoesNotLookLikeASsid() {
        val n = NetworkSnapshot(NetworkType.WIFI, "Office", false, userLabel = true)
        assertEquals("Wi-Fi \"Office\" (user label)", NetworkLabeler().label(n, includeName = true))
        assertEquals("Wi-Fi #1", NetworkLabeler().label(n, includeName = false))
        assertEquals(n.key, n.copy(userLabel = false).key)
    }
}
