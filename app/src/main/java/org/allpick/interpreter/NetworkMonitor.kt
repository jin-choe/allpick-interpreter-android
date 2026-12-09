package org.allpick.interpreter

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build

/**
 * Strict online connectivity check so offline mode cannot be used to bypass ads or server limits.
 */
object NetworkMonitor {
    @Volatile
    var forceOfflineForTests: Boolean? = null

    private fun isRobolectric(): Boolean =
        Build.FINGERPRINT.contains("robolectric", ignoreCase = true)

    fun isOnline(context: Context): Boolean {
        forceOfflineForTests?.let { return !it }
        if (isRobolectric()) return true
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            hasInternet && validated
        } catch (_: Throwable) {
            false
        }
    }
}
