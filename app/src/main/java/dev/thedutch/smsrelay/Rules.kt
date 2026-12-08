package dev.thedutch.smsrelay

import java.text.Normalizer

/** What happened to one incoming message. Stored by name in the log; the screen shows a label. */
enum class Outcome {
    SENDING,
    SENT,
    FAILED,
    NOT_ALLOWED,
    FILTERED,
    LIMIT_REACHED,
    NO_NUMBER,
    PAUSED,
    NO_PERMISSION,
    AREA_ON,
    AREA_OFF,
}

/** Plain logic with no Android types, so it runs in unit tests. */
object Rules {
    /** Returns why a message is not forwarded, or null when it should be sent. */
    fun blockReason(
        enabled: Boolean,
        allowed: Boolean,
        number: String,
        sentToday: Int,
        dailyLimit: Int,
        filtered: Boolean = false,
    ): Outcome? = when {
        !allowed -> Outcome.NOT_ALLOWED
        filtered -> Outcome.FILTERED
        !enabled -> Outcome.PAUSED
        number.isBlank() -> Outcome.NO_NUMBER
        sentToday >= dailyLimit -> Outcome.LIMIT_REACHED
        else -> null
    }

    private val unreadSuffix = Regex("""\s*\(\d+ [^()]*\)$""")

    /** WhatsApp can append an unread count to a title: "Family (3 messages)". */
    fun cleanTitle(title: String): String = title.replace(unreadSuffix, "").trim()

    /**
     * Shortens a person's name for the SMS, which travels unencrypted: the first name in full
     * and only the initial of every name after it. "Anna Visser" becomes "Anna V." and
     * "Jan van den Berg" becomes "Jan v.d.B."
     * A phone number, shown when the sender is not a contact, keeps only its last four digits.
     * Only plain characters are added: anything else would cut an SMS from 160 to 70 characters.
     */
    fun shortName(name: String): String {
        val trimmed = name.trim()
        val digits = trimmed.filter { it.isDigit() }
        if (digits.length >= 6 && trimmed.none { it.isLetter() }) return "..." + digits.takeLast(4)

        val words = trimmed.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        // Words that are not a name, such as an emoji, are left out.
        val initials = words.drop(1).filter { it.first().isLetter() }.joinToString("") { "${it.first()}." }
        return if (initials.isEmpty()) words.firstOrNull().orEmpty() else "${words.first()} $initials"
    }

    /** People's names are shortened; a group's title is not a person's name and stays as it is. */
    fun smsBody(tag: String, chat: String, group: Boolean, sender: String, text: String): String {
        val from = when {
            !group -> shortName(chat)
            sender.isNotBlank() && sender != chat -> "$chat / ${shortName(sender)}"
            else -> chat
        }
        return "[$tag] $from: $text"
    }

    /** Whether forwarding is on, whether the area switched it on, and whether the phone is inside. */
    data class AreaState(val enabled: Boolean, val auto: Boolean, val inside: Boolean)

    /**
     * Arriving switches forwarding on. Leaving switches it off, but only when arriving was what
     * switched it on and the user has not touched it since: a choice made by hand stands.
     */
    fun areaEvent(state: AreaState, entering: Boolean): AreaState = when {
        entering && state.inside -> state
        entering && !state.enabled -> AreaState(enabled = true, auto = true, inside = true)
        entering -> state.copy(inside = true)
        state.auto -> AreaState(enabled = false, auto = false, inside = false)
        else -> state.copy(inside = false)
    }

    /** A notification from an app that is not a chat: the app's name, then the title and text. */
    fun appBody(app: String, title: String, text: String): String =
        if (title.isBlank() || title == text) "[$app] $text" else "[$app] $title: $text"

    /** Returns the first filter found in the title or text, ignoring case, or null. */
    fun filterHit(filters: List<String>, title: String, text: String): String? =
        filters.firstOrNull { it.isNotBlank() && "$title\n$text".contains(it.trim(), ignoreCase = true) }

    /**
     * Whether a chat goes by the name the user typed to add it before its first message.
     * Letter case, accents, spaces, punctuation and emoji are ignored, so "jose" finds
     * "José 🎹": a near miss would go unnoticed until the message that mattered stayed behind.
     */
    fun sameName(typed: String, chatName: String): Boolean {
        val key = nameKey(typed)
        // A name of only emoji or signs has nothing left to compare, so it has to match as typed.
        if (key.isEmpty()) return typed.isNotBlank() && typed.trim() == chatName.trim()
        return key == nameKey(chatName)
    }

    private fun nameKey(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFD).filter { it.isLetterOrDigit() }.lowercase()

    /** The package of the app behind a whitelist key: "app:<package>" or "<package>:<chat id>". */
    fun packageOf(key: String): String =
        if (key.startsWith("app:")) key.removePrefix("app:") else key.substringBefore(':', "")

    private val notWord = Regex("""[^\p{L}\p{N}]+""")

    /** The words of an earlier notification that are worth offering as a filter. */
    fun filterWords(sample: String): List<String> =
        sample.split(notWord)
            .filter { it.length >= MIN_WORD }
            .distinctBy { it.lowercase() }
            .take(MAX_WORDS)

    private const val MIN_WORD = 4
    private const val MAX_WORDS = 24

    /**
     * The number is sent in full, unlike in chat messages: it is what you need to call back
     * from a phone that may not have the caller in its contacts.
     */
    fun missedCallBody(
        name: String,
        number: String,
        time: String,
        template: String = "[Call] Missed call %1\$s from %2\$s",
        privateNumber: String = "a private number",
    ): String {
        val who = listOf(shortName(name), number).filter { it.isNotBlank() }.joinToString(" ")
        return template.format(time, who.ifBlank { privateNumber })
    }

    /**
     * Cuts the text so it fits in a single SMS, so that the daily limit counts real SMSes.
     * One SMS holds 160 characters of the GSM alphabet, or 70 once it contains anything
     * else, such as an emoji.
     *
     * Counted here instead of with Android's SmsMessage.calculateLength: on Android 17 that
     * throws a SecurityException (getGroupIdLevel1) for any text with an emoji that is too
     * long for one SMS, so the message would never be sent.
     */
    fun fitOneSms(body: String): String {
        if (fitsOneSms(body)) return body
        var n = minOf(body.length, GSM_LIMIT)
        while (n > 0) {
            var cut = body.take(n)
            if (cut.last().isHighSurrogate()) cut = cut.dropLast(1)
            val candidate = cut.trimEnd() + "..."
            if (fitsOneSms(candidate)) return candidate
            n--
        }
        return "..."
    }

    fun fitsOneSms(text: String): Boolean {
        var septets = 0
        for (c in text) {
            septets += when {
                c in GSM_BASIC -> 1
                c in GSM_EXTENDED -> 2
                // Not in the GSM alphabet: the whole SMS is sent as UTF-16 instead.
                else -> return text.length <= UNICODE_LIMIT
            }
        }
        return septets <= GSM_LIMIT
    }

    private const val GSM_LIMIT = 160
    private const val UNICODE_LIMIT = 70
    private const val GSM_BASIC =
        "@£\$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?" +
            "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà"
    private const val GSM_EXTENDED = "^{}\\[~]|€\u000C"
}
