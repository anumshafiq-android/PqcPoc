package io.github.anumshafiqandroid.pqc

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.Socket

class NetworkChangeRuleTest {
    private val a = PqcHost("a.test")

    private val store = StatusStore()
    private val rule = NetworkChangeRule(store)
    private fun record() = store.record(a, PqcStatus.COMPATIBLE)
    private fun count() = store.statuses.value.size

    @After fun tearDown() {
        networkWatched = false
    }

    @Test fun changingNetworkClearsButTheFirstNetworkDoesNot() {
        record()
        rule.available("wifi")
        rule.available("wifi")
        assertEquals(1, count())
        rule.available("mobile")
        assertEquals(0, count())
    }

    @Test fun statusRecordedBetweenTwoNetworksIsCleared() {
        rule.available("wifi")
        rule.lost()
        record() // a request on a dead connection can still record here
        rule.available("mobile")
        assertEquals(0, count())
    }

    @Test fun losingAnyNetworkClears() {
        rule.available("wifi")
        rule.available("mobile") // Android 5-6: wifi is still the one in use
        record()
        rule.lost()
        assertEquals(0, count())
    }

    @Test fun groupIsReportedOnlyWhileTheNetworkIsWatched() {
        val groupOf = whileNetworkWatched { HYBRID_GROUP }
        Socket().use { socket ->
            assertNull(groupOf(socket))
            networkWatched = true
            assertEquals(HYBRID_GROUP, groupOf(socket))
        }
    }
}
