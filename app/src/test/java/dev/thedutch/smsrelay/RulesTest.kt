package dev.thedutch.smsrelay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private fun reason(
        enabled: Boolean = true,
        allowed: Boolean = true,
        number: String = "+31600000000",
        sentToday: Int = 0,
        dailyLimit: Int = 5,
    ) = Rules.blockReason(enabled, allowed, number, sentToday, dailyLimit)

    @Test
    fun sendsWhenEverythingIsInOrder() {
        assertNull(reason())
        assertNull(reason(sentToday = 4))
    }

    @Test
    fun blocksChatsThatAreNotOnTheWhitelist() {
        assertEquals(Outcome.NOT_ALLOWED, reason(allowed = false))
        // The whitelist is reported first: it is the reason the user can act on per chat.
        assertEquals(Outcome.NOT_ALLOWED, reason(allowed = false, enabled = false, number = ""))
    }

    @Test
    fun blocksWhenPausedOrWithoutNumber() {
        assertEquals(Outcome.PAUSED, reason(enabled = false))
        assertEquals(Outcome.NO_NUMBER, reason(number = "  "))
    }

    @Test
    fun stopsAtTheDailyLimit() {
        assertEquals(Outcome.LIMIT_REACHED, reason(sentToday = 5))
        assertEquals(Outcome.LIMIT_REACHED, reason(sentToday = 9))
        assertEquals(Outcome.LIMIT_REACHED, reason(dailyLimit = 0))
    }

    @Test
    fun stripsTheUnreadCountFromATitle() {
        assertEquals("Family", Rules.cleanTitle("Family (3 messages)"))
        assertEquals("Family", Rules.cleanTitle("Family (12 berichten)"))
        assertEquals("Team (Utrecht)", Rules.cleanTitle("Team (Utrecht)"))
        assertEquals("Anna", Rules.cleanTitle(" Anna "))
    }

    @Test
    fun namesTheSenderOnlyInGroups() {
        assertEquals(
            "[WhatsApp] Family / Anna: Dinner at six",
            Rules.smsBody("WhatsApp", "Family", true, "Anna", "Dinner at six"),
        )
        assertEquals(
            "[Signal] Anna: Dinner at six",
            Rules.smsBody("Signal", "Anna", false, "Anna", "Dinner at six"),
        )
    }

    @Test
    fun shortensNamesToFirstNameAndInitial() {
        assertEquals("Anna V.", Rules.shortName("Anna Visser"))
        assertEquals("Anna d.V.", Rules.shortName("Anna de Vries"))
        assertEquals("Jan v.d.B.", Rules.shortName("  Jan van den   Berg "))
        assertEquals("Maria G.L.", Rules.shortName("Maria Garcia Lopez"))
        assertEquals("Anna", Rules.shortName("Anna"))
        assertEquals("Anna", Rules.shortName("Anna \u2764\uFE0F"))
        assertEquals("Anna V.", Rules.shortName("Anna Visser \uD83C\uDF89"))
    }

    @Test
    fun keepsOnlyTheEndOfAPhoneNumber() {
        assertEquals("...5678", Rules.shortName("+31 6 1234 5678"))
        assertEquals("...5678", Rules.shortName("0612345678"))
    }

    @Test
    fun shortensPeopleButNotGroupTitlesInTheSms() {
        assertEquals(
            "[WhatsApp] Family Visser / Anna V.: Hi",
            Rules.smsBody("WhatsApp", "Family Visser", true, "Anna Visser", "Hi"),
        )
        assertEquals(
            "[Signal] Anna V.: Hi",
            Rules.smsBody("Signal", "Anna Visser", false, "Anna Visser", "Hi"),
        )
    }

    @Test
    fun filtersOnTextInTitleOrBodyIgnoringCase() {
        val filters = listOf("nieuwsbrief", "Reclame ")
        assertEquals("nieuwsbrief", Rules.filterHit(filters, "School", "De Nieuwsbrief van week 12"))
        assertEquals("Reclame ", Rules.filterHit(filters, "RECLAME", "Nu korting"))
        assertNull(Rules.filterHit(filters, "School", "Juf Anna is ziek"))
        assertNull(Rules.filterHit(emptyList(), "School", "Nieuwsbrief"))
        assertNull(Rules.filterHit(listOf(" "), "School", "Nieuwsbrief"))
        // A filter wins over everything except the whitelist.
        assertEquals(Outcome.FILTERED, Rules.blockReason(false, true, "", 9, 5, filtered = true))
        assertEquals(Outcome.NOT_ALLOWED, Rules.blockReason(true, false, "+316", 0, 5, filtered = true))
    }

    @Test
    fun offersTheLongerWordsOfANotificationOnce() {
        assertEquals(
            listOf("School", "Nieuwsbrief", "week", "staat", "klaar"),
            Rules.filterWords("School: Nieuwsbrief week 12 staat klaar, de nieuwsbrief!"),
        )
    }

    @Test
    fun appNotificationCarriesAppTitleAndText() {
        assertEquals("[School] Rooster: Les 3 vervalt", Rules.appBody("School", "Rooster", "Les 3 vervalt"))
        assertEquals("[School] Les 3 vervalt", Rules.appBody("School", "", "Les 3 vervalt"))
    }

    @Test
    fun findsTheAppBehindAWhitelistKey() {
        assertEquals("nl.school.app", Rules.packageOf("app:nl.school.app"))
        assertEquals("com.whatsapp", Rules.packageOf("com.whatsapp:31612345678@s.whatsapp.net"))
        assertEquals("", Rules.packageOf(""))
    }

    @Test
    fun arrivingSwitchesOnAndLeavingUndoesOnlyThat() {
        val off = Rules.AreaState(enabled = false, auto = false, inside = false)
        val arrived = Rules.areaEvent(off, entering = true)
        assertEquals(Rules.AreaState(enabled = true, auto = true, inside = true), arrived)
        assertEquals(off, Rules.areaEvent(arrived, entering = false))
        // A repeated arrival changes nothing.
        assertEquals(arrived, Rules.areaEvent(arrived, entering = true))
    }

    @Test
    fun aChoiceMadeByHandStands() {
        // Switched on by hand, then in and out of the area: it stays on.
        val onByHand = Rules.AreaState(enabled = true, auto = false, inside = false)
        val inside = Rules.areaEvent(onByHand, entering = true)
        assertEquals(onByHand.copy(inside = true), inside)
        assertEquals(onByHand, Rules.areaEvent(inside, entering = false))
        // Switched off by hand while inside: leaving does not switch it on or off.
        val offByHand = Rules.AreaState(enabled = false, auto = false, inside = true)
        assertEquals(offByHand.copy(inside = false), Rules.areaEvent(offByHand, entering = false))
    }

    @Test
    fun missedCallKeepsTheFullNumberToCallBack() {
        assertEquals(
            "[Call] Missed call 14:02 from Anna V. +31612345678",
            Rules.missedCallBody("Anna Visser", "+31612345678", "14:02"),
        )
        assertEquals(
            "[Call] Missed call 14:02 from +31612345678",
            Rules.missedCallBody("", "+31612345678", "14:02"),
        )
        assertEquals(
            "[Call] Missed call 14:02 from a private number",
            Rules.missedCallBody("", "", "14:02"),
        )
        assertEquals(
            "[Oproep] Gemiste oproep om 14:02 van Anna V. +31612345678",
            Rules.missedCallBody(
                "Anna Visser", "+31612345678", "14:02",
                "[Oproep] Gemiste oproep om %1\$s van %2\$s", "een anoniem nummer",
            ),
        )
    }

    @Test
    fun shortTextIsSentAsItIs() {
        assertEquals("[bunq] \uD83D\uDCB8 Incasso betaald", Rules.fitOneSms("[bunq] \uD83D\uDCB8 Incasso betaald"))
        assertEquals("€ 4,62 [x]", Rules.fitOneSms("€ 4,62 [x]"))
    }

    @Test
    fun longPlainTextIsCutTo160() {
        val cut = Rules.fitOneSms("a".repeat(200))
        assertEquals(160, cut.length)
        assertTrue(cut.endsWith("..."))
    }

    @Test
    fun euroSignCountsDouble() {
        assertEquals(true, Rules.fitsOneSms("€".repeat(80)))
        assertEquals(false, Rules.fitsOneSms("€".repeat(81)))
    }

    @Test
    fun longTextWithEmojiIsCutTo70() {
        val body = "[bunq] \uD83D\uDCB0 Betaling ontvangen: € 13,99 van een energiebedrijf voor een kortingsfactuur"
        val cut = Rules.fitOneSms(body)
        assertTrue(cut, cut.length <= 70)
        assertTrue(cut.endsWith("..."))
        assertTrue(cut.startsWith("[bunq] \uD83D\uDCB0"))
    }

    @Test
    fun emojiIsNotCutInHalf() {
        val cut = Rules.fitOneSms("x".repeat(65) + "\uD83D\uDCB0".repeat(10))
        assertTrue(!cut.removeSuffix("...").last().isHighSurrogate())
    }

    @Test
    fun findsAChatByTheNameThatWasTyped() {
        assertTrue(Rules.sameName("Piano teacher", "Piano teacher"))
        assertTrue(Rules.sameName(" piano  teacher ", "Piano Teacher"))
        // Accents, emoji and punctuation are hard to type the same way twice.
        assertTrue(Rules.sameName("jose", "José \uD83C\uDFB9"))
        assertTrue(Rules.sameName("Jan-Willem de Vries", "Jan Willem de Vries"))
        // A sender who is not a contact shows as a number, however the app spaces it.
        assertTrue(Rules.sameName("+31612345678", "+31 6 12345678"))
    }

    @Test
    fun aDifferentNameIsNotTheSameChat() {
        assertFalse(Rules.sameName("Anna", "Anna Visser"))
        assertFalse(Rules.sameName("Anna Visser", "Anna"))
        assertFalse(Rules.sameName("", "Anna"))
        assertFalse(Rules.sameName("  ", ""))
    }

    @Test
    fun aNameOfOnlyEmojiHasToMatchAsTyped() {
        assertTrue(Rules.sameName("\u2764\uFE0F", " \u2764\uFE0F "))
        assertFalse(Rules.sameName("\u2764\uFE0F", "\uD83C\uDFB9"))
        assertFalse(Rules.sameName("\u2764\uFE0F", "Anna"))
    }

    // Emoji are written as escapes: U+1F4B0 money bag, U+1F600 grinning, U+1F602 tears of joy,
    // U+2764 U+FE0F red heart, U+1F44D thumbs up, U+1F389 party popper.

    @Test
    fun anEmojiNoLongerCostsNinetyCharacters() {
        val body = "[bunq] \uD83D\uDCB0 Betaling ontvangen: \u20AC 13,99 van een energiebedrijf voor een kortingsfactuur"
        val plain = Rules.plainSms(body)
        assertEquals("[bunq] Betaling ontvangen: \u20AC 13,99 van een energiebedrijf voor een kortingsfactuur", plain)
        // It now goes out whole, where it was cut to 70 before.
        assertEquals(plain, Rules.fitOneSms(plain))
    }

    @Test
    fun wellKnownEmojiBecomeTheirTypedForm() {
        assertEquals("Thanks :D", Rules.plainSms("Thanks \uD83D\uDE00"))
        assertEquals("Love you <3", Rules.plainSms("Love you \u2764\uFE0F"))
        assertEquals("Ok (y)", Rules.plainSms("Ok\uD83D\uDC4D"))
        // A skin tone is part of the same emoji.
        assertEquals("(y)", Rules.plainSms("\uD83D\uDC4D\uD83C\uDFFD"))
        // A typed form does not run into the next word, and keeps its full stop.
        assertEquals(":D see you", Rules.plainSms("\uD83D\uDE00see you"))
        assertEquals("Great :D.", Rules.plainSms("Great \uD83D\uDE00."))
    }

    @Test
    fun repeatedEmojiAreSentOnce() {
        assertEquals("Haha :D", Rules.plainSms("Haha \uD83D\uDE02\uD83D\uDE02\uD83D\uDE02"))
        assertEquals("<3", Rules.plainSms("\u2764\uFE0F \u2764\uFE0F"))
        assertEquals(":D <3", Rules.plainSms("\uD83D\uDE00\u2764\uFE0F"))
    }

    @Test
    fun otherEmojiAreLeftOut() {
        assertEquals("Well done!", Rules.plainSms("Well done \uD83C\uDF89!"))
        assertEquals("Meet at 5", Rules.plainSms("Meet \uD83C\uDF89 at 5"))
        // A family is several emoji joined by an invisible character; a flag is two letters.
        assertEquals("Hi", Rules.plainSms("Hi \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67 \uD83C\uDDF3\uD83C\uDDF1"))
        // A digit in a box is still that digit.
        assertEquals("Step 1", Rules.plainSms("Step 1\uFE0F\u20E3"))
    }

    @Test
    fun typographyBecomesPlain() {
        assertEquals("I'm \"here\" - ok...", Rules.plainSms("I\u2019m \u201Chere\u201D \u2013 ok\u2026"))
        assertEquals("Utrecht -> Amsterdam", Rules.plainSms("Utrecht \u2192 Amsterdam"))
        assertEquals("a b", Rules.plainSms("a\u00A0\u00A0b"))
    }

    @Test
    fun accentsGoWhenThatMakesTheTextFit() {
        assertEquals("Zoe is geinteresseerd", Rules.plainSms("Zo\u00EB is ge\u00EFnteresseerd"))
        assertEquals("Francois", Rules.plainSms("Fran\u00E7ois"))
        // These letters are in the SMS alphabet and stay.
        assertEquals("\u00E9\u00E9n caf\u00E9 f\u00FCr \u00C5sa", Rules.plainSms("\u00E9\u00E9n caf\u00E9 f\u00FCr \u00C5sa"))
    }

    @Test
    fun anotherScriptKeepsItsLetters() {
        // Russian cannot fit the SMS alphabet, so nothing is gained by touching the accent.
        val russian = "\u041F\u0440\u0438\u0432\u0435\u0442 Zo\u00EB"
        assertEquals(russian, Rules.plainSms(russian))
        assertEquals("$russian :D", Rules.plainSms("$russian \uD83D\uDE00"))
    }

    @Test
    fun plainTextIsLeftAlone() {
        val text = "Dinner at six? Bring 2 kg @ \u20AC 3,50 [ok] {x} ~ #1 100%"
        assertEquals(text, Rules.plainSms(text))
        assertEquals("line one\nline two", Rules.plainSms("line one\nline two"))
    }

    private fun chatSms(text: String, chat: String = "Sophie Jansen") =
        Rules.oneSms(text) { Rules.smsBody("WhatsApp", chat, false, chat, it) }

    @Test
    fun aMessageThatFitsIsSentAsItCameIn() {
        assertEquals("[WhatsApp] Sophie J.: Thanks \uD83D\uDE00", chatSms("Thanks \uD83D\uDE00"))
        assertEquals("[WhatsApp] Sophie J.: \uD83C\uDF89\uD83C\uDF89", chatSms("\uD83C\uDF89\uD83C\uDF89"))
        assertEquals("[WhatsApp] Sophie J.: Zo\u00EB komt ook \u2764\uFE0F", chatSms("Zo\u00EB komt ook \u2764\uFE0F"))
    }

    @Test
    fun aMessageThatDoesNotFitIsRewrittenInsteadOfCut() {
        val text = "\uD83D\uDCB0 Betaling ontvangen: \u20AC 13,99 van een energiebedrijf voor een kortingsfactuur"
        assertEquals(
            "[bunq] Betaling ontvangen: \u20AC 13,99 van een energiebedrijf voor een kortingsfactuur",
            Rules.oneSms(text) { Rules.appBody("bunq", "", it) },
        )
        assertEquals(
            "[WhatsApp] Sophie J.: See you tonight at the station, I'll bring Zoe :D <3",
            chatSms("See you tonight at the station, I\u2019ll bring Zo\u00EB \uD83D\uDE00\u2764\uFE0F"),
        )
    }

    @Test
    fun aRewrittenMessageIsStillCutWhenItIsTooLong() {
        val sms = chatSms("\uD83D\uDE00 " + "word ".repeat(60))
        assertTrue(sms.startsWith("[WhatsApp] Sophie J.: :D word word"))
        assertTrue(sms.endsWith("..."))
        // Plain text gets the room of a plain SMS; the cut drops a trailing space before the dots.
        assertTrue(sms.length.toString(), sms.length in 155..160)
    }

    @Test
    fun aLongMessageOfOnlyUnknownEmojiDoesNotArriveEmpty() {
        // Each party popper counts as two characters, so thirty of them do not fit.
        assertEquals("[WhatsApp] Sophie J.: (emoji)", chatSms("\uD83C\uDF89".repeat(30)))
        assertEquals("[WhatsApp] Sophie J.: (y)", chatSms("\uD83D\uDC4D".repeat(30)))
    }
}
