package dev.thedutch.smsrelay

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper

/**
 * Switches forwarding on when the phone arrives in an area and off when it leaves, whatever
 * the user chose by hand before. A choice made by hand lasts until the next of these two.
 *
 * It uses Android's own proximity alerts, not Google's geofencing library, so it also works
 * on phones without Google services. Android drops the alert at a reboot and when the app is
 * force-stopped, so it is registered again whenever the listener service or the screen starts.
 */
object Area {
    val RADII = intArrayOf(200, 500, 1000)

    fun canUse(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** Without this, Android only tells the app about the area while the app is on screen. */
    fun canUseInBackground(context: Context): Boolean =
        canUse(context) && (
            Build.VERSION.SDK_INT < 29 ||
                context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            )

    fun set(context: Context, latitude: Double, longitude: Double) {
        Store.get(context).setArea(latitude, longitude)
        watch(context, force = true)
    }

    fun setRadius(context: Context, meters: Int) {
        Store.get(context).areaRadius = meters
        watch(context, force = true)
    }

    fun remove(context: Context) {
        unregister(context)
        Store.get(context).clearArea()
    }

    private fun unregister(context: Context) {
        val alert = alert(context)
        runCatching { locationManager(context).removeProximityAlert(alert) }
        alert.cancel()
    }

    /**
     * Registers the alert unless it is still registered, with the same permissions. Registering
     * again makes Android forget whether the phone is inside, so it is only done when needed.
     * The alert's PendingIntent disappears together with the alert, which shows whether it is
     * still there.
     *
     * A new alert reports an arrival if the phone is inside, but nothing if it is outside. So a
     * phone that was inside counts as having left until then. Otherwise a phone that left while there
     * was no alert, for example while it was switched off, would keep forwarding.
     */
    @SuppressLint("MissingPermission")
    fun watch(context: Context, force: Boolean = false) {
        val store = Store.get(context)
        val center = store.area() ?: return
        if (!canUse(context)) {
            // Without location access nothing would report that the phone leaves.
            unregister(context)
            if (store.areaInside) apply(context, entering = false, R.string.area_no_access)
            return
        }
        val background = canUseInBackground(context)
        if (!force && store.areaBackground == background && alertExists(context)) return

        if (store.areaInside) apply(context, entering = false, R.string.area_rechecking)
        val manager = locationManager(context)
        try {
            manager.removeProximityAlert(alert(context))
            manager.addProximityAlert(center.first, center.second, store.areaRadius.toFloat(), -1, alert(context))
        } catch (e: SecurityException) {
            return
        }
        store.areaBackground = background
    }

    /** Applies an arrival or a departure that Android reported. */
    fun handle(context: Context, entering: Boolean) =
        apply(context, entering, if (entering) R.string.area_arrived else R.string.area_left)

    /** [reason] is what the history says if this switches forwarding on or off. */
    private fun apply(context: Context, entering: Boolean, reason: Int) {
        val store = Store.get(context)
        val switched = store.enabled != entering
        store.areaInside = entering
        if (switched) {
            store.enabled = entering
            Forwarder.logArea(context, context.getString(reason), entering)
            ForwardTile.refresh(context)
        }
        if (entering) ArrivalSummary.arrived(context, switched)
    }

    /** Finds where the phone is now, once. Calls [done] with null when that fails. */
    @SuppressLint("MissingPermission")
    fun currentLocation(context: Context, done: (Location?) -> Unit) {
        val manager = locationManager(context)
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }
        val provider = providers.firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (provider == null || !canUse(context)) {
            done(null)
            return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            manager.getCurrentLocation(provider, null, context.mainExecutor) { done(it) }
            return
        }
        @Suppress("DEPRECATION")
        manager.requestSingleUpdate(
            provider,
            object : LocationListener {
                override fun onLocationChanged(location: Location) = done(location)

                // Older Android versions have no default for these.
                @Deprecated("Deprecated in Android")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            },
            Looper.getMainLooper(),
        )
    }

    private fun locationManager(context: Context): LocationManager =
        context.getSystemService(LocationManager::class.java)

    private fun alertExists(context: Context): Boolean = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AreaReceiver::class.java),
        PendingIntent.FLAG_NO_CREATE or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    ) != null

    /** Mutable: Android adds whether the phone is entering or leaving to the intent. */
    private fun alert(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AreaReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    )
}

/** Receives Android's report that the phone entered or left the area. */
class AreaReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!intent.hasExtra(LocationManager.KEY_PROXIMITY_ENTERING)) return
        Area.handle(context, intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false))
    }
}
