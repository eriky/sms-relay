package dev.thedutch.smsrelay

import android.app.Notification
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

data class Message(val sender: String, val text: String, val time: Long)

data class Incoming(
    val source: String,
    val key: String,
    val chatName: String,
    val group: Boolean,
    val messages: List<Message>,
    /** True when the times come from the messaging app, false when we only know the post time. */
    val exactTimes: Boolean,
    /** True when the entry stands for a whole app rather than one conversation. */
    val app: Boolean = false,
)

/** Android binds this service once the user grants notification access. */
class MessageListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val incoming = parse(applicationContext, sbn) ?: return
        Forwarder.handle(applicationContext, incoming)
    }

    override fun onListenerConnected() {
        // This service is the part of the app that Android keeps alive, so it hosts the call watcher.
        MissedCalls.watch(applicationContext)
        // Android forgets the area alert at every reboot.
        Area.watch(applicationContext)
        // Android does not hand over old notifications, only the ones still on screen.
        val onScreen = runCatching { activeNotifications }.getOrNull().orEmpty()
        for (sbn in onScreen) {
            parse(applicationContext, sbn)?.let { Forwarder.remember(applicationContext, it) }
        }
    }

    override fun onListenerDisconnected() {
        // Android sometimes drops the connection, for example after an app update.
        requestRebind(ComponentName(this, MessageListener::class.java))
    }

    companion object {
        /** Messaging apps with a short tag of their own. Other apps go by their name. */
        private val messengers: Map<String, String> = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp",
            "org.thoughtcrime.securesms" to "Signal",
        )

        private const val MAX_TEXT = 500

        fun parse(context: Context, sbn: StatusBarNotification): Incoming? {
            if (sbn.packageName == context.packageName) return null
            val n = sbn.notification
            // The summary repeats what the per-chat notifications already said.
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
            // Music, navigation, downloads and calls in progress update all the time.
            if (sbn.isOngoing) return null

            val extras = n.extras
            val messenger = messengers[sbn.packageName]
            val source = messenger ?: appLabel(context, sbn)
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()

            // A list of messages means a conversation, in any app: one whitelist entry per chat.
            @Suppress("DEPRECATION")
            val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (!bundles.isNullOrEmpty() || messenger != null) {
                val conversation =
                    extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
                val chatName = Rules.cleanTitle(conversation ?: title)
                if (chatName.isEmpty()) return null
                val group = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION) ||
                    conversation != null
                // The shortcut id is the app's own id for the chat; it survives a rename.
                val key = "${sbn.packageName}:${n.shortcutId ?: chatName}"

                if (!bundles.isNullOrEmpty()) {
                    val messages = bundles.filterIsInstance<Bundle>().mapNotNull { b ->
                        val text = b.getCharSequence("text")?.toString()?.trim().orEmpty()
                        // No sender means the phone's owner wrote it (a reply from the shade).
                        val sender = senderOf(b) ?: return@mapNotNull null
                        if (text.isEmpty()) null else Message(sender, text.take(MAX_TEXT), b.getLong("time"))
                    }
                    if (messages.isEmpty()) return null
                    return Incoming(source, key, chatName, group, messages, exactTimes = true)
                }

                // A messenger without a message list: only trust what it marks as a message,
                // which leaves out "Checking for new messages" and the like.
                if (n.category != Notification.CATEGORY_MESSAGE) return null
                val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
                if (text.isNullOrEmpty()) return null
                val message = Message(title.ifEmpty { chatName }, text.take(MAX_TEXT), sbn.postTime)
                return Incoming(source, key, chatName, group, listOf(message), exactTimes = false)
            }

            // Any other notification: one whitelist entry for the app as a whole.
            val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
            if (title.isEmpty() && text.isEmpty()) return null
            val message =
                if (text.isEmpty()) Message("", title.take(MAX_TEXT), sbn.postTime)
                else Message(title, text.take(MAX_TEXT), sbn.postTime)
            return Incoming(
                source = source,
                key = "app:${sbn.packageName}",
                chatName = source,
                group = false,
                messages = listOf(message),
                exactTimes = false,
                app = true,
            )
        }

        /** The app's name as the launcher shows it, or the last part of its package name. */
        private fun appLabel(context: Context, sbn: StatusBarNotification): String {
            val pm = context.packageManager
            // The notification carries the app's details, so no permission to list apps is needed.
            @Suppress("DEPRECATION")
            val info = runCatching {
                sbn.notification.extras.getParcelable<ApplicationInfo>("android.appInfo")
            }.getOrNull() ?: runCatching { pm.getApplicationInfo(sbn.packageName, 0) }.getOrNull()
            val label = info?.let { runCatching { it.loadLabel(pm).toString() }.getOrNull() }
            return label?.trim()?.takeIf { it.isNotEmpty() } ?: sbn.packageName.substringAfterLast('.')
        }

        private fun senderOf(b: Bundle): String? {
            @Suppress("DEPRECATION")
            val person = b.getParcelable<Person>("sender_person")
            return (person?.name ?: b.getCharSequence("sender"))?.toString()
        }
    }
}
