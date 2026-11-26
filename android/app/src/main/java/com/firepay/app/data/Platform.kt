package com.firepay.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.google.firebase.Firebase
import com.google.firebase.remoteconfig.remoteConfig
import com.google.firebase.remoteconfig.remoteConfigSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Online means a validated internet connection, not just a Wi-Fi association. */
object Connectivity {
    private val _online = MutableStateFlow(false)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    fun start(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        _online.value = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }?.let(::usable) == true
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                _online.value = usable(caps)
            }

            override fun onLost(network: Network) {
                _online.value = false
            }
        })
    }

    private fun usable(caps: NetworkCapabilities) =
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

/** Payment limits and model routing, tunable from Remote Config without a release. Same keys as the web app. */
object Config {
    private val defaults = mapOf(
        "offline_voucher_max_inr" to 2000L,
        "offline_daily_cap_inr" to 5000L,
        "risk_amount_multiplier" to 3L,
        "cloud_parse_model" to "gemini-3.5-flash-lite",
        "cloud_vision_model" to "gemini-3.8-flash",
        "cloud_fallback_model" to "gemini-3.5-flash-lite",
    )

    fun start() {
        val rc = Firebase.remoteConfig
        rc.setConfigSettingsAsync(remoteConfigSettings { minimumFetchIntervalInSeconds = 3600 })
        rc.setDefaultsAsync(defaults)
        rc.fetchAndActivate()
    }

    fun long(key: String): Long = Firebase.remoteConfig.getLong(key)
    fun double(key: String): Double = Firebase.remoteConfig.getDouble(key)
    fun string(key: String): String = Firebase.remoteConfig.getString(key)
}
