package dev.thedutch.smsrelay

import android.content.Context

/**
 * An optional SMS on arriving in the area, which says who sent something while forwarding was
 * off. It names the chats and not the messages, so it fits in one SMS.
 */
object ArrivalSummary {

    /** Switches the feature on from now: what was held back before this moment is left out. */
    fun enable(context: Context) {
        val store = Store.get(context)
        store.summarySeenUntil = store.lastId()
        store.arrivalSummary = true
    }

    /** Called on every arrival. [switchedOn] is false when forwarding was on already. */
    fun arrived(context: Context, switchedOn: Boolean) {
        val store = Store.get(context)
        if (!store.arrivalSummary) return
        val names = if (switchedOn) heldBack(store) else emptyList()
        store.summarySeenUntil = store.lastId()
        if (names.isNotEmpty()) Forwarder.summary(context, names.size, overview(names))
    }

    /** The sender of each message that only stayed behind because forwarding was off. */
    private fun heldBack(store: Store): List<String> {
        val hidden = store.hidden()
        val chats = store.chats().associateBy { it.key }
        return store.log()
            .filter { it.outcome == Outcome.PAUSED && it.id > store.summarySeenUntil }
            .filter { Rules.packageOf(it.key) !in hidden }
            // A missed call has no whitelist entry. A chat may have been switched off since.
            .filter { it.key.isEmpty() || chats[it.key]?.allowed == true }
            .map {
                val chat = chats[it.key]
                if (chat != null && (chat.group || chat.app)) it.chat else Rules.shortName(it.chat)
            }
    }

    /** "Anna V. (3), Family": the most messages first, and a count only when there are more. */
    fun overview(names: List<String>): String =
        names.groupingBy { it }.eachCount().entries
            .sortedByDescending { it.value }
            .joinToString(", ") { (name, count) -> if (count > 1) "$name ($count)" else name }
}
