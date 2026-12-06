package ru.sodovaya.volty.data.navigation.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import ru.sodovaya.volty.domain.navigation.region.OfflineNetworkAvailability
import ru.sodovaya.volty.domain.navigation.region.OfflineNetworkStatus

internal data class AndroidDefaultNetwork(
    val handle: Long?,
    val availability: OfflineNetworkAvailability,
) {
    // Validation often arrives as a second capabilities callback for the same connection.
    fun becameUsableAfter(previous: AndroidDefaultNetwork?): Boolean =
        previous != null && availability != OfflineNetworkAvailability.OFFLINE &&
            (handle != previous.handle || previous.availability == OfflineNetworkAvailability.OFFLINE)
}

class AndroidOfflineNetworkStatus(context: Context) : OfflineNetworkStatus {
    private val connectivity = context.applicationContext
        .getSystemService(ConnectivityManager::class.java)

    override fun current(): OfflineNetworkAvailability = snapshot().availability

    private fun snapshot(): AndroidDefaultNetwork {
        val active = connectivity?.activeNetwork
        return snapshot(active, active?.let { connectivity?.getNetworkCapabilities(it) })
    }

    internal val defaultNetworks: Flow<AndroidDefaultNetwork> = callbackFlow {
        val manager = connectivity
        if (manager == null) {
            trySend(snapshot())
            close()
            return@callbackFlow
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(snapshot(network, capabilities))
            }

            override fun onLost(network: Network) {
                // This is a default-network callback. A replacement is reported by onAvailable
                // and onCapabilitiesChanged; a synchronous lookup here can still see the lost link.
                trySend(AndroidDefaultNetwork(null, OfflineNetworkAvailability.OFFLINE))
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        trySend(snapshot())
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    override val changes: Flow<OfflineNetworkAvailability> =
        defaultNetworks.map { it.availability }.distinctUntilChanged()

    private fun snapshot(network: Network?, capabilities: NetworkCapabilities?): AndroidDefaultNetwork =
        AndroidDefaultNetwork(
            handle = network?.networkHandle,
            availability = offlineNetworkAvailability(
                hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
                isValidated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
                isMetered = connectivity?.isActiveNetworkMetered == true,
            ),
        )
}

/** INTERNET is enough to attempt online services; validation can lag during reconnects. */
internal fun offlineNetworkAvailability(
    hasInternet: Boolean,
    @Suppress("UNUSED_PARAMETER") isValidated: Boolean,
    isMetered: Boolean,
): OfflineNetworkAvailability {
    if (!hasInternet) {
        return OfflineNetworkAvailability.OFFLINE
    }
    return if (isMetered) OfflineNetworkAvailability.METERED else OfflineNetworkAvailability.UNMETERED
}
