package dev.thedutch.smsrelay

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The SMSes that the app writes itself. */
class OwnSmsTest {
    @Test
    fun summaryCountsPerChatWithTheBusiestFirst() {
        assertEquals("Family (2), Anna V.", ArrivalSummary.overview(listOf("Anna V.", "Family", "Family")))
        assertEquals("Anna V.", ArrivalSummary.overview(listOf("Anna V.")))
    }

    @Test
    fun noteIsOnlyAddedWhenItFitsInOneSms() {
        assertEquals("Hello [last]", Rules.withNote("Hello", "[last]"))
        // Each square bracket takes the room of two characters.
        assertEquals(158, Rules.withNote("a".repeat(151), "[last]")?.length)
        assertNull(Rules.withNote("a".repeat(152), "[last]"))
        // An emoji leaves room for 70 characters.
        assertNull(Rules.withNote("a".repeat(62) + "\uD83C\uDF89", "[last]"))
    }

    @Test
    fun fixedTextsFitOneSmsInEveryLanguage() {
        for (dir in listOf("values", "values-nl")) {
            val xml = File("src/main/res/$dir/strings.xml").readText()
            fun text(name: String) =
                Regex("""<string name="$name">(.*?)</string>""").find(xml)!!.groupValues[1]
            val notice = text("sms_limit_notice").format(100)
            assertTrue(notice, notice.length > 70 && Rules.fitsOneSms(notice))
            // A note with a character outside the SMS alphabet would hardly ever fit.
            assertTrue(Rules.fitsOneSms("a".repeat(100) + text("sms_budget").format(100, 100)))
            assertTrue(Rules.fitsOneSms(text("sms_summary").format(200, "a".repeat(80))))
        }
    }
}
