package dev.thedutch.smsrelay

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager

object Forwarder {

    /** Records every new message of a chat and sends the ones that pass the rules. */
    @Synchronized
    fun handle(context: Context, incoming: Incoming) {
        val store = Store.get(context)
        // A hidden app is ignored completely: not listed, not logged, not sent.
        if (Rules.packageOf(incoming.key) in store.hidden()) return
        val known = store.chat(incoming.key)

        // Apps post the same notification again with the older messages still in it.
        var fresh = incoming.messages
            .filter { it.time > (known?.lastTime ?: 0) }
            .sortedBy { it.time }
        if (!incoming.exactTimes && known != null) {
            fresh = fresh.filter { it.text != known.lastText }
        }
        if (fresh.isEmpty()) return

        // A chat the user added by name is switched on by its first message.
        val expected = !incoming.app && store.takeExpected(incoming.chatName)
        val allowed = expected || (known?.allowed ?: false)
        for (message in fresh) {
            deliver(
                context = context,
                store = store,
                key = incoming.key,
                source = incoming.source,
                chat = incoming.chatName,
                sender = message.sender,
                text = message.text,
                allowed = allowed,
                filter = Rules.filterHit(known?.filters.orEmpty(), message.sender, message.text),
                body = { text ->
                    if (incoming.app) {
                        Rules.appBody(incoming.source, message.sender, text)
                    } else {
                        Rules.smsBody(
                            tag = incoming.source,
                            chat = incoming.chatName,
                            group = incoming.group,
                            sender = message.sender,
                            text = text,
                        )
                    }
                },
            )
        }
        store.saveChat(seenChat(incoming, store.chat(incoming.key), expected))
    }

    /**
     * Adds a notification that was already on screen to the whitelist, switched off, without
     * logging or sending it. This fills the list when notification access is first granted.
     */
    @Synchronized
    fun remember(context: Context, incoming: Incoming) {
        val store = Store.get(context)
        if (Rules.packageOf(incoming.key) in store.hidden()) return
        // A chat that was added by name is switched on, but what is on screen is still not sent.
        val expected = !incoming.app && store.takeExpected(incoming.chatName)
        if (store.chat(incoming.key) == null) store.saveChat(seenChat(incoming, null, expected))
        else if (expected) store.setAllowed(incoming.key, true)
    }

    /** [expected] is true when the user added this chat by name and it now turns up. */
    private fun seenChat(incoming: Incoming, known: Chat?, expected: Boolean): Chat {
        val last = incoming.messages.maxBy { it.time }
        return Chat(
            key = incoming.key,
            name = incoming.chatName,
            source = incoming.source,
            group = incoming.group,
            allowed = expected || (known?.allowed ?: false),
            lastTime = maxOf(last.time, known?.lastTime ?: 0),
            lastText = last.text,
            app = incoming.app,
            filters = known?.filters.orEmpty(),
        )
    }

    /** A missed call has no whitelist: the user switched missed calls on as a whole. */
    @Synchronized
    fun missedCall(context: Context, name: String, number: String, time: String) {
        deliver(
            context = context,
            store = Store.get(context),
            key = "",
            source = SOURCE_CALL,
            chat = name.ifBlank { number.ifBlank { context.getString(R.string.private_number) } },
            sender = "",
            // The number is the entry's title when there is no name, so only repeat it under a name.
            text = context.getString(R.string.missed_call_text, time, if (name.isBlank()) "" else number).trim(),
            allowed = true,
            filter = null,
            body = {
                Rules.missedCallBody(
                    name,
                    number,
                    time,
                    context.getString(R.string.sms_missed_call),
                    context.getString(R.string.sms_private_number),
                )
            },
        )
    }

    /** Sends the summary of [count] messages that came in while forwarding was off. */
    @Synchronized
    fun summary(context: Context, count: Int, overview: String) {
        deliver(
            context = context,
            store = Store.get(context),
            key = "",
            source = SOURCE_OWN,
            chat = context.getString(R.string.summary_title),
            sender = "",
            text = overview,
            allowed = true,
            filter = null,
            body = { context.getString(R.string.sms_summary, count, it) },
        )
    }

    /** Notes in the history that the area switched forwarding on or off. */
    @Synchronized
    fun logArea(context: Context, reason: String, enabled: Boolean) {
        val store = Store.get(context)
        store.addLog(
            LogEntry(
                id = store.nextId(),
                at = System.currentTimeMillis(),
                source = SOURCE_AREA,
                chat = context.getString(R.string.area_log_chat),
                sender = "",
                text = reason,
                outcome = if (enabled) Outcome.AREA_ON else Outcome.AREA_OFF,
                detail = "",
            )
        )
    }

    /**
     * Logs one item and sends its SMS unless a rule blocks it. [body] makes the SMS from the
     * message text, which is rewritten first when it would not fit as it came in.
     */
    private fun deliver(
        context: Context,
        store: Store,
        key: String,
        source: String,
        chat: String,
        sender: String,
        text: String,
        allowed: Boolean,
        filter: String?,
        body: (String) -> String,
    ) {
        val number = store.number
        var outcome = Rules.blockReason(
            enabled = store.enabled,
            allowed = allowed,
            number = number,
            sentToday = store.sentToday(),
            dailyLimit = store.dailyLimit,
            filtered = filter != null,
        )
        if (outcome == null && !canSendSms(context)) outcome = Outcome.NO_PERMISSION

        val id = store.nextId()
        store.addLog(
            LogEntry(
                id = id,
                at = System.currentTimeMillis(),
                source = source,
                chat = chat,
                sender = sender,
                text = text,
                outcome = outcome ?: Outcome.SENDING,
                detail = if (outcome == Outcome.FILTERED) filter.orEmpty() else "",
                key = key,
            )
        )
        if (outcome == Outcome.LIMIT_REACHED) limitNotice(context, store)
        if (outcome != null) return

        var sms = Rules.oneSms(text, body)
        // The last SMS of the day shows it is the last when there is room, which saves an SMS.
        val nth = store.sentToday() + 1
        val noted = if (nth < store.dailyLimit) null
        else Rules.withNote(sms, context.getString(R.string.sms_budget, nth, store.dailyLimit))
        if (noted != null) {
            sms = noted
            store.limitNoticeGiven = true
        }
        // Counted before sending, so a burst of notifications cannot slip past the limit
        // while the radio is busy. A send that fails is taken back off the count.
        val day = store.countSms()
        ForwardTile.refresh(context)
        send(context, id, number, sms, day, notice = noted != null)
    }

    /**
     * Tells the receiver that messages are being held back, unless the last SMS already showed
     * that the budget is used up. This SMS comes on top of the daily limit.
     */
    private fun limitNotice(context: Context, store: Store) {
        // A limit of zero means that nothing should be sent at all.
        if (store.dailyLimit == 0 || store.limitNoticeGiven || !canSendSms(context)) return
        store.limitNoticeGiven = true
        val sms = context.getString(R.string.sms_limit_notice, store.dailyLimit)
        val id = store.nextId()
        store.addLog(
            LogEntry(
                id = id,
                at = System.currentTimeMillis(),
                source = SOURCE_OWN,
                chat = context.getString(R.string.app_name),
                sender = "",
                text = sms,
                outcome = Outcome.SENDING,
                detail = "",
            )
        )
        send(context, id, store.number, sms, countDay = null, notice = true)
    }

    /**
     * Hands one SMS to the radio. [countDay] is the day it was counted on, or null when it does
     * not count. [notice] is true when it tells the receiver that the limit is reached.
     */
    private fun send(context: Context, id: Long, number: String, sms: String, countDay: String?, notice: Boolean) {
        try {
            val sent = PendingIntent.getBroadcast(
                context,
                id.toInt(),
                Intent(context, SmsResultReceiver::class.java)
                    .putExtra(EXTRA_LOG_ID, id)
                    .putExtra(EXTRA_COUNT_DAY, countDay)
                    .putExtra(EXTRA_NOTICE, notice),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            smsManager(context).sendTextMessage(number, null, sms, sent, null)
        } catch (e: Exception) {
            failed(context, id, e.message ?: e.javaClass.simpleName, countDay, notice)
        }
    }

    /** Nothing went out: it does not use up the daily limit, and its notice was not received. */
    fun failed(context: Context, id: Long, detail: String, countDay: String?, notice: Boolean) {
        val store = Store.get(context)
        store.setOutcome(id, Outcome.FAILED, detail)
        countDay?.let { store.uncountSms(it) }
        if (notice) store.limitNoticeGiven = false
        ForwardTile.refresh(context)
    }

    fun canSendSms(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun smsManager(context: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)
        else SmsManager.getDefault()

    const val EXTRA_LOG_ID = "log_id"
    const val EXTRA_COUNT_DAY = "count_day"
    const val EXTRA_NOTICE = "notice"
    const val FAILURE_PREFIX = "code:"
    const val SOURCE_CALL = "Call"
    const val SOURCE_AREA = "Area"

    /** The app's own SMSes: the summary and the notice about the limit. */
    const val SOURCE_OWN = "SMS Relay"
}

/** Receives the radio's verdict on one SMS and updates its log entry. */
class SmsResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(Forwarder.EXTRA_LOG_ID, -1)
        if (id < 0) return
        if (resultCode == Activity.RESULT_OK) {
            Store.get(context).setOutcome(id, Outcome.SENT)
            return
        }
        // Stored as a code, so the screen can show the reason in the phone's language.
        Forwarder.failed(
            context,
            id,
            "${Forwarder.FAILURE_PREFIX}$resultCode",
            intent.getStringExtra(Forwarder.EXTRA_COUNT_DAY),
            intent.getBooleanExtra(Forwarder.EXTRA_NOTICE, false),
        )
    }
}
