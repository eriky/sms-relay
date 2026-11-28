package dev.thedutch.smsrelay

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * Forwards missed calls. It reads them from the phone's call log, which has the same
 * shape on every phone, instead of from the dialer's notification, which does not.
 */
object MissedCalls {
    private val worker = Executors.newSingleThreadExecutor()
    private val clock = DateTimeFormatter.ofPattern("HH:mm")
    private var observer: ContentObserver? = null

    fun canRead(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) ==
            PackageManager.PERMISSION_GRANTED

    /** Switches the feature on from now: calls missed before this moment are not sent. */
    fun enable(context: Context) {
        val store = Store.get(context)
        store.callsSeenUntil = System.currentTimeMillis()
        store.missedCalls = true
        watch(context)
    }

    /**
     * Starts watching the call log, if the feature is on and readable. Safe to call again.
     * Called when Android starts the listener service and when the user switches the feature on.
     */
    @Synchronized
    fun watch(context: Context) {
        val app = context.applicationContext
        if (!Store.get(app).missedCalls || !canRead(app)) return
        if (observer == null) {
            val created = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = checkSoon(app)
            }
            try {
                app.contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, created)
                observer = created
            } catch (e: SecurityException) {
                return
            }
        }
        // Catch up on calls missed while the app was not running.
        checkSoon(app)
    }

    private fun checkSoon(context: Context) {
        worker.execute { runCatching { check(context) } }
    }

    private fun check(context: Context) {
        val store = Store.get(context)
        if (!store.missedCalls || !canRead(context)) return
        val since = store.callsSeenUntil
        val cursor = context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE),
            "${CallLog.Calls.TYPE} = ? AND ${CallLog.Calls.DATE} > ?",
            arrayOf(CallLog.Calls.MISSED_TYPE.toString(), since.toString()),
            "${CallLog.Calls.DATE} ASC",
        ) ?: return
        var newest = since
        cursor.use {
            while (it.moveToNext()) {
                // A hidden number is stored as an empty or negative value.
                val number = it.getString(0).orEmpty().takeIf { n -> n.any(Char::isDigit) && !n.startsWith("-") }
                val name = it.getString(1).orEmpty()
                val date = it.getLong(2)
                val time = clock.format(Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault()))
                Forwarder.missedCall(context, name, number.orEmpty(), time)
                newest = maxOf(newest, date)
            }
        }
        if (newest > since) store.callsSeenUntil = newest
    }
}
