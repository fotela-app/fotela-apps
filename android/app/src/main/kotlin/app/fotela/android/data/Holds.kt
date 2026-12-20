package app.fotela.android.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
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
    /**
     * Battery saver counts only while the app is closed, and not when Android sets the app no
     * battery limits: with it [open] the person is looking.
     */
    fun now(settings: Flow<SyncSettings>, open: Flow<Boolean>, phone: Flow<PhoneSays.State>): Flow<Hold?> {
        val saving = combine(saver(), open, phone) { saver, isOpen, says -> saver && !isOpen && !says.unlimited }
        val mobileData = settings.map { it.mobileData }.distinctUntilChanged()
        return combine(network(), hot(), mobileData, saving) { free, hot, mobile, saver ->
            when {
                free == null -> Hold.NoNetwork
                !free && !mobile -> Hold.WaitingForWifi
                hot -> Hold.Hot
                saver -> Hold.BatterySaver
                else -> null
            }
        }.distinctUntilChanged()
    }

    /** Whether photos would wait for Wi-Fi now. */
    fun waitsForWifi(settings: SyncSettings): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val has = manager.getNetworkCapabilities(manager.activeNetwork)
        return !settings.mobileData && has?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true
    }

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

    private fun saver(): Flow<Boolean> {
        val power = context.getSystemService(PowerManager::class.java)
        return callbackFlow {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    trySend(power.isPowerSaveMode)
                }
            }
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            trySend(power.isPowerSaveMode)
            awaitClose { context.unregisterReceiver(receiver) }
        }.distinctUntilChanged()
    }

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
