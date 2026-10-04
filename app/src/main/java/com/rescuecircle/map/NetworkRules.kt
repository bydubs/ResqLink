package com.rescuecircle.map

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

object NetworkRules {
    /**
     * Whether a large download may run now. With [wifiOnly], mobile data doesn't count: the offline
     * map is tens of megabytes and shouldn't eat a prepaid data allowance without being asked.
     */
    fun connectionAllowed(ctx: Context, wifiOnly: Boolean): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return if (wifiOnly) caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        else true
    }
}
