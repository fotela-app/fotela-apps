package app.fotela.android.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import app.fotela.sync.Hold
import app.fotela.sync.SyncSettings
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** What the phone says against sending just now. */
class Holds(private val context: Context) {
    /** While the app is open: battery saver does not count, the person is looking. */
    fun whileOpen(settings: Flow<SyncSettings>): Flow<Hold?> =
        combine(network(), hot(), settings.map { it.mobileData }.distinctUntilChanged()) { network, hot, mobileData ->
            when {
                network == null -> Hold.NoNetwork
                !network && !mobileData -> Hold.WaitingForWifi
                hot -> Hold.Hot
                else -> null
            }
        }.distinctUntilChanged()

    /**
     * Whether the network in use costs nothing by the amount; null with none. Whether it reaches
     * the internet does not matter: the server may be on a network at home that does not.
     */
    private fun network(): Flow<Boolean?> = callbackFlow {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, has: NetworkCapabilities) {
                trySend(has.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            }

            override fun onLost(network: Network) {
                trySend(null)
            }
        }
        // The callback says nothing at all while there is no network.
        if (manager.activeNetwork == null) trySend(null)
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    /** Android 9 does not say how hot the phone is. */
    private fun hot(): Flow<Boolean> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return flowOf(false)
        val power = context.getSystemService(PowerManager::class.java)
        return callbackFlow {
            val listener = PowerManager.OnThermalStatusChangedListener { trySend(it >= PowerManager.THERMAL_STATUS_SEVERE) }
            trySend(power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE)
            power.addThermalStatusListener(listener)
            awaitClose { power.removeThermalStatusListener(listener) }
        }.distinctUntilChanged()
    }
}
