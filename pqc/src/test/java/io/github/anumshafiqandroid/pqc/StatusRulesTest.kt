package io.github.anumshafiqandroid.pqc

import okhttp3.TlsVersion
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusRulesTest {
    @Test fun onlyTheExactHybridGroupIsCompatible() {
        assertEquals(PqcStatus.COMPATIBLE, statusFor(TlsVersion.TLS_1_3, "X25519MLKEM768"))
        for (g in listOf("X25519Kyber768Draft00", "MLKEM768", "X25519MLKEM768x", "", "unknown")) {
            assertEquals(g, PqcStatus.UNKNOWN, statusFor(TlsVersion.TLS_1_3, g))
        }
    }

    @Test fun knownClassicalGroupsAreNotCompatible() {
        for (g in listOf("X25519", "x25519", "X448", "P-256", "P-384", "P-521", "secp256r1", "secp384r1", "secp521r1")) {
            assertEquals(g, PqcStatus.NOT_COMPATIBLE, statusFor(TlsVersion.TLS_1_3, g))
        }
    }

    @Test fun olderTlsIsNeverCompatible() {
        assertEquals(PqcStatus.NOT_COMPATIBLE, statusFor(TlsVersion.TLS_1_2, null))
        assertEquals(PqcStatus.NOT_COMPATIBLE, statusFor(TlsVersion.TLS_1_2, "X25519MLKEM768"))
    }

    @Test fun missingInformationIsUnknown() {
        assertEquals(PqcStatus.UNKNOWN, statusFor(TlsVersion.TLS_1_3, null))
        assertEquals(PqcStatus.UNKNOWN, statusFor(null, null))
    }
}
