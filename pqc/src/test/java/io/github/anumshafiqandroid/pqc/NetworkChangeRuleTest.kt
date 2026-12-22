package io.github.anumshafiqandroid.pqc

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkChangeRuleTest {
    private val a = PqcHost("a.test")

    @Test fun changingNetworkClearsButTheFirstNetworkDoesNot() {
        val store = StatusStore()
        val rule = NetworkChangeRule(store)
        store.record(a, PqcStatus.COMPATIBLE)
        rule.available("wifi")
        rule.available("wifi")
        assertEquals(1, store.statuses.value.size)
        rule.available("mobile")
        assertEquals(0, store.statuses.value.size)
        store.record(a, PqcStatus.COMPATIBLE)
        rule.lost("wifi") // not the current one
        assertEquals(1, store.statuses.value.size)
        rule.lost("mobile")
        assertEquals(0, store.statuses.value.size)
    }
}
