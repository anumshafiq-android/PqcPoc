package com.example.pqcpoc.trace

import com.example.pqcpoc.model.Status
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class KexClassifierTest {
    @Test fun hybridGroupIsHybrid() {
        assertEquals(Status.HYBRID, KexClassifier.classify("X25519MLKEM768", null))
        assertEquals(Status.HYBRID, KexClassifier.classify(" x25519mlkem768 ", null))
    }

    @Test fun classicalGroupsAreClassical() {
        listOf("X25519", "P-256", "P-384", "secp256r1", "X448").forEach {
            assertEquals(it, Status.CLASSICAL, KexClassifier.classify(it, null))
        }
    }

    @Test fun missingOrBlankKexIsUnverified() { // TC05
        assertEquals(Status.UNVERIFIED, KexClassifier.classify(null, null))
        assertEquals(Status.UNVERIFIED, KexClassifier.classify("  ", null))
    }

    @Test fun unknownKexIsUnverified() { // TC05: not PQC, not classical
        assertEquals(Status.UNVERIFIED, KexClassifier.classify("X25519Kyber768Draft00", null))
        assertEquals(Status.UNVERIFIED, KexClassifier.classify("foo", null))
    }

    @Test fun errorIsFailedEvenIfKexPresent() {
        assertEquals(Status.FAILED, KexClassifier.classify("X25519MLKEM768", IOException("x")))
    }
}
