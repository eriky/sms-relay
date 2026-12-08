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

    /**
     * The text of the one SMS that a message becomes. [body] puts the app and the sender in
     * front of the message text.
     *
     * A message that fits is sent as it came in, emoji and all. One that does not fit is
     * rewritten in plain text, which leaves room for 160 characters instead of 70, and is cut
     * only if it is still too long.
     */
    fun oneSms(text: String, body: (String) -> String): String {
        val asIs = body(text)
        if (fitsOneSms(asIs)) return asIs
        // A message of only emoji that have no typed form would arrive as nothing at all.
        val plain = plainSms(text).ifBlank { if (text.isBlank()) "" else "(emoji)" }
        return fitOneSms(plainSms(body(plain)))
    }

    /**
     * Rewrites a text for SMS. A single character outside the SMS alphabet, such as an emoji,
     * leaves room for 70 characters instead of 160.
     *
     * Emoji with a well-known typed form become that form, ":)" or "<3"; other emoji are left
     * out. Curly quotes, long dashes and the like become their plain form. Accented letters
     * lose the accent, "Zoë" becomes "Zoe", but only when the whole text then fits the SMS
     * alphabet: text in another script is in the 70-character kind anyway and keeps its letters.
     */
    fun plainSms(text: String): String {
        val out = StringBuilder()
        var last = ""        // the typed form added last, so three laughing faces make one ":D"
        var glue = false     // a typed form was just added; a letter must not run into it
        var gap = false      // an emoji was left out after a space
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val typed = TYPED[cp]
            if (typed != null) {
                if (typed != last) {
                    if (out.isNotEmpty() && !out.last().isWhitespace()) out.append(' ')
                    out.append(typed)
                }
                last = typed
                glue = true
                continue
            }
            val plain = PLAIN[cp] ?: if (isEmoji(cp)) "" else String(Character.toChars(cp))
            if (plain.isEmpty()) {
                gap = gap || out.endsWith(" ")
                continue
            }
            if (glue && plain[0].isLetterOrDigit()) out.append(' ')
            // "Well done 🎉!" must not become "Well done !".
            if (gap && plain[0] in ".,!?" && out.endsWith(" ")) out.setLength(out.length - 1)
            out.append(plain)
            glue = false
            gap = false
            if (!plain.last().isWhitespace()) last = ""
        }
        val kept = out.toString().replace(SPACES, " ").trim()
        val bare = unaccent(kept)
        return if (isGsm(bare)) bare else kept
    }

    private fun unaccent(text: String): String = buildString {
        for (c in text) {
            if (c in GSM_BASIC || c in GSM_EXTENDED) {
                append(c)
                continue
            }
            // Splits a letter from its accent, "ë" into "e" and two dots, and drops the accent.
            append(
                LETTERS[c] ?: Normalizer.normalize(c.toString(), Normalizer.Form.NFKD)
                    .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
            )
        }
    }

    private fun isGsm(text: String): Boolean = text.all { it in GSM_BASIC || it in GSM_EXTENDED }

    /** Emoji, the invisible characters that join and colour them, and picture-like symbols. */
    private fun isEmoji(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2B00..0x2BFF ||
            cp in 0x2300..0x23FF || cp in 0x2190..0x21FF || cp in 0x25A0..0x25FF ||
            cp in 0x2900..0x297F || cp in 0xFE00..0xFE0F || cp in 0xE0020..0xE007F ||
            cp == 0x200D || cp == 0x20E3 || cp == 0x2139 || cp == 0x24C2 || cp == 0x3030 ||
            cp == 0x303D || cp == 0x3297 || cp == 0x3299

    private val SPACES = Regex("""[ \t]{2,}""")

    /** Emoji that people also type, by code point. */
    private val TYPED: Map<Int, String> = HashMap<Int, String>().apply {
        fun add(typed: String, vararg emoji: Int) = emoji.forEach { put(it, typed) }
        // 🙂 😊 ☺ 😇 😌 🤗
        add(":)", 0x1F642, 0x1F60A, 0x263A, 0x1F607, 0x1F60C, 0x1F917)
        // 😀 😃 😄 😁 😆 😅 😂 🤣
        add(":D", 0x1F600, 0x1F603, 0x1F604, 0x1F601, 0x1F606, 0x1F605, 0x1F602, 0x1F923)
        // 😉
        add(";)", 0x1F609)
        // 😛 😜 😝 😋 🤪
        add(":P", 0x1F61B, 0x1F61C, 0x1F61D, 0x1F60B, 0x1F92A)
        // 😘 😗 😙 😚 💋
        add(":*", 0x1F618, 0x1F617, 0x1F619, 0x1F61A, 0x1F48B)
        // 🙁 ☹ 😞 😔 😟 😩 😫 😥
        add(":(", 0x1F641, 0x2639, 0x1F61E, 0x1F614, 0x1F61F, 0x1F629, 0x1F62B, 0x1F625)
        // 😢 😭
        add(":'(", 0x1F622, 0x1F62D)
        // 😕 🫤 😒
        add(":/", 0x1F615, 0x1FAE4, 0x1F612)
        // 😮 😯 😲 😱 😳
        add(":O", 0x1F62E, 0x1F62F, 0x1F632, 0x1F631, 0x1F633)
        // 😐 😑 😶
        add(":|", 0x1F610, 0x1F611, 0x1F636)
        // 😠 😡 🤬
        add(">:(", 0x1F620, 0x1F621, 0x1F92C)
        // 😎
        add("B)", 0x1F60E)
        // ❤ ♥ ❣ 💕 💖 💗 💓 💞 💘 💝 💟 💙 💚 💛 💜 🧡 🖤 🤍 🤎 😍 🥰
        add(
            "<3", 0x2764, 0x2665, 0x2763, 0x1F495, 0x1F496, 0x1F497, 0x1F493, 0x1F49E, 0x1F498,
            0x1F49D, 0x1F49F, 0x1F499, 0x1F49A, 0x1F49B, 0x1F49C, 0x1F9E1, 0x1F5A4, 0x1F90D,
            0x1F90E, 0x1F60D, 0x1F970,
        )
        // 💔
        add("</3", 0x1F494)
        // 👍 👎
        add("(y)", 0x1F44D)
        add("(n)", 0x1F44E)
    }

    /** Characters with a plain form in the SMS alphabet, by code point. Empty means left out. */
    private val PLAIN: Map<Int, String> = HashMap<Int, String>().apply {
        fun add(plain: String, chars: String) = chars.forEach { put(it.code, plain) }
        add("'", "\u2018\u2019\u201A\u201B\u2032\u0060\u00B4")
        add("\"", "\u201C\u201D\u201E\u201F\u2033\u00AB\u00BB")
        add("-", "\u2010\u2011\u2012\u2013\u2014\u2015\u2212")
        add("...", "\u2026")
        add("*", "\u2022\u2023\u25E6\u00B7")
        add("<", "\u2039")
        add(">", "\u203A")
        add("->", "\u2192\u21D2")
        add("<-", "\u2190")
        add("x", "\u00D7")
        add("!!", "\u203C")
        add("(c)", "\u00A9")
        add("(R)", "\u00AE")
        add("(TM)", "\u2122")
        // Spaces of other widths, and the tab.
        add(" ", "\u00A0\u2002\u2003\u2009\u202F\t")
        add("\n", "\u2028\u2029")
        // Invisible characters that only take up room.
        add("", "\u200B\u200C\u2060\uFEFF\u00AD")
    }

    /** Letters that do not split into a letter and an accent. */
    private val LETTERS: Map<Char, String> = mapOf(
        '\u0142' to "l", '\u0141' to "L", '\u0111' to "d", '\u0110' to "D", '\u0131' to "i",
        '\u0153' to "oe", '\u0152' to "OE", '\u00F0' to "d", '\u00FE' to "th",
    )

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
