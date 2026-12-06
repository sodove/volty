package ru.sodovaya.volty.data.navigation.offline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import ru.sodovaya.volty.domain.navigation.region.OfflineNetworkAvailability

class AndroidOfflineNetworkStatusTest {
    @Test
    fun internet_without_validation_is_still_available() {
        assertEquals(
            OfflineNetworkAvailability.UNMETERED,
            offlineNetworkAvailability(
                hasInternet = true,
                isValidated = false,
                isMetered = false,
            ),
        )
    }

    @Test
    fun validated_internet_preserves_metered_classification() {
        assertEquals(
            OfflineNetworkAvailability.METERED,
            offlineNetworkAvailability(
                hasInternet = true,
                isValidated = true,
                isMetered = true,
            ),
        )
    }

    @Test
    fun defaultNetworkSwitchIsVisibleEvenWhenCostMatches() {
        val wifi = AndroidDefaultNetwork(1L, OfflineNetworkAvailability.UNMETERED)
        assertTrue(wifi.copy(handle = 2L).becameUsableAfter(wifi))
        assertFalse(wifi.becameUsableAfter(wifi))
        assertFalse(wifi.becameUsableAfter(null))
    }

    @Test
    fun reconnectCanRetryButLossOrCostChangeOnTheSameNetworkDoesNot() {
        val internet = AndroidDefaultNetwork(1L, OfflineNetworkAvailability.METERED)
        val offline = internet.copy(availability = OfflineNetworkAvailability.OFFLINE)
        assertTrue(internet.becameUsableAfter(offline))
        assertFalse(offline.becameUsableAfter(internet))
        assertFalse(internet.copy(availability = OfflineNetworkAvailability.UNMETERED).becameUsableAfter(internet))
    }
}
