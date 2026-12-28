package party.orlyk.outages.core.source.chernihiv

import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.model.formatRanges
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.jpeg
import java.awt.Color
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The operator's picture for [date], as Telegram has it. */
internal fun samplePicture(date: String): ByteArray =
    checkNotNull(ChernihivPictureParserTest::class.java.getResourceAsStream("/chernihiv/$date.jpg")).use { it.readBytes() }

class ChernihivPictureParserTest {
    private val day = LocalDate(2026, 12, 15)

    /** The colour of the cards. */
    private val card = Color(254, 199, 156)

    private fun hours(
        picture: ByteArray,
        date: LocalDate = day,
    ): Map<String, String> = ChernihivPictureParser.parse(SIX_QUEUES, date, picture).mapValues { it.value.formatRanges() }

    /** The picture for [day] with something drawn over it. */
    private fun edited(draw: Graphics2D.(BufferedImage) -> Unit): ByteArray {
        val image = ImageIO.read(samplePicture("2026-12-15").inputStream())
        image.createGraphics().apply { draw(image) }.dispose()
        return jpeg(image)
    }

    private fun Graphics2D.fill(
        colour: Color,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ) {
        color = colour
        fillRect(x, y, width, height)
    }

    private fun assertRejected(
        reason: String,
        picture: ByteArray,
        date: LocalDate = day,
    ) {
        val message = assertFailsWith<ScheduleParseException> { hours(picture, date) }.message.orEmpty()
        assertTrue(reason in message, "message was: $message")
    }

    @Test
    fun readsUpToFourOutages() {
        assertEquals(
            mapOf(
                "1.1" to "03:00–08:00, 13:30–20:30",
                "1.2" to "03:00–05:00, 13:00–20:30",
                "2.1" to "03:00–05:00, 10:00–13:30, 17:00–24:00",
                "2.2" to "00:00–01:00, 08:00–13:30, 17:00–24:00",
                "3.1" to "03:00–04:00, 10:00–17:00, 20:30–24:00",
                "3.2" to "03:00–04:00, 10:00–17:00, 20:30–24:00",
                "4.1" to "00:00–01:00, 09:00–13:30, 17:00–24:00",
                "4.2" to "03:00–06:00, 10:00–13:30, 17:00–24:00",
                "5.1" to "00:00–03:00, 07:00–10:00, 14:00–20:30",
                "5.2" to "00:00–03:00, 07:00–10:00, 13:30–20:30",
                "6.1" to "00:00–03:00, 06:00–10:00, 13:30–17:00, 20:30–24:00",
                "6.2" to "00:00–03:00, 06:00–10:00, 13:30–17:00, 20:30–24:00",
            ),
            hours(samplePicture("2026-12-15")),
        )
    }

    @Test
    fun readsGroupsWithoutOutages() {
        assertEquals(
            mapOf(
                "1.1" to "14:00–17:00",
                "1.2" to "14:00–17:00",
                "2.1" to "14:00–17:00",
                "2.2" to "17:00–20:00",
                "3.1" to "17:00–20:30",
                "3.2" to "17:00–20:30",
                "4.1" to "20:30–22:00",
                "4.2" to "20:30–24:00",
                "5.1" to "без відключень",
                "5.2" to "без відключень",
                "6.1" to "без відключень",
                "6.2" to "без відключень",
            ),
            hours(samplePicture("2026-12-25"), LocalDate(2026, 12, 25)),
        )
    }

    @Test
    fun readsDigitsThatTouch() {
        // The 0 and the 7 of "07:00" touch in groups 1.1 and 2.2.
        assertEquals(
            mapOf(
                "1.1" to "01:00–04:00, 07:00–12:00, 16:00–21:30",
                "1.2" to "01:00–04:00, 07:00–12:00, 16:00–21:30",
                "2.1" to "01:00–04:00, 07:00–10:00, 13:30–17:00, 21:30–24:00",
                "2.2" to "01:00–04:00, 07:00–10:00, 13:30–17:00, 21:30–24:00",
                "3.1" to "01:00–04:00, 07:00–10:00, 15:00–20:30",
                "3.2" to "01:00–04:00, 07:00–10:00, 15:00–20:30",
                "4.1" to "04:00–07:00, 10:00–13:30, 17:00–21:30",
                "4.2" to "04:00–07:00, 10:00–13:30, 17:00–21:30",
                "5.1" to "04:00–07:00, 10:00–15:00, 21:30–24:00",
                "5.2" to "04:00–07:00, 10:00–15:00, 21:30–24:00",
                "6.1" to "04:00–07:00, 12:00–16:00, 20:30–24:00",
                "6.2" to "04:00–07:00, 12:00–16:00, 20:30–24:00",
            ),
            hours(samplePicture("2026-12-28"), LocalDate(2026, 12, 28)),
        )
    }

    @Test
    fun aNarrowDigitThatTouchesTheNextOneIsRead() {
        // The foot of the gap between the 1 and the 3 in the "13:30" of group 1.1, in a shade that counts as ink.
        val picture = edited { fill(Color(60, 50, 45), 51, 287, 2, 3) }
        assertEquals("03:00–08:00, 13:30–20:30", hours(picture).getValue("1.1"))
    }

    @Test
    fun aDigitThatTheGapBesideItChangesIsRejected() {
        // The foot of the gap in the "05:00" of group 2.1. With its ink the 5 looks like a 6.
        assertRejected("group 2.1: unknown times \"03:00-0?:00\"", edited { fill(Color(42, 42, 42), 408, 241, 2, 6) })
    }

    @Test
    fun aPictureForAnotherDayIsRejected() {
        assertRejected("the picture is for another day, 15", samplePicture("2026-12-15"), LocalDate(2026, 12, 16))
    }

    @Test
    fun aDayThatIsNotClearIsAccepted() {
        // A line through the title's digits.
        assertEquals("03:00–08:00, 13:30–20:30", hours(edited { fill(Color.WHITE, 165, 58, 155, 4) }).getValue("1.1"))
    }

    @Test
    fun aDigitThatIsNotClearIsRejected() {
        // The upper right stroke of the 8 in the first "08:00" of group 1.1, which a 6 does not have, in a shade between ink and card.
        assertRejected("group 1.1: unknown times \"03:00-0?:00\"", edited { fill(Color(75, 52, 40), 111, 249, 4, 3) })
    }

    @Test
    fun aTimeThatIsPartlyCoveredIsRejected() {
        assertRejected("group 1.1: unknown times", edited { fill(card, 43, 245, 12, 20) })
    }

    @Test
    fun timesInAnotherColourAreRejected() {
        for (colour in listOf(Color(230, 120, 40), Color.RED, Color.GRAY, Color(30, 60, 150))) {
            // The second line of group 1.1, with the ink in another colour.
            val picture =
                edited { image ->
                    for (y in 270..294) {
                        for (x in 43..146) if (Color(image.getRGB(x, y)).green < 120) image.setRGB(x, y, colour.rgb)
                    }
                }
            assertRejected("group 1.1", picture)
        }
    }

    @Test
    fun textThatReachesTheEdgeOfTheCardIsRejected() {
        assertRejected("group 1.1 has something besides times", edited { fill(Color.BLACK, 147, 250, 2, 10) })
    }

    @Test
    fun anEmptyCardIsRejected() {
        assertRejected("group 1.1 has an empty card", edited { fill(card, 20, 230, 129, 95) })
    }

    @Test
    fun otherWordsThanWithoutOutagesAreRejected() {
        val image = ImageIO.read(samplePicture("2026-12-25").inputStream())
        // The last letter of the last line of group 5.1.
        image.createGraphics().apply { fill(card, 429, 579, 14, 18) }.dispose()
        assertRejected("group 5.1: unknown times", jpeg(image), LocalDate(2026, 12, 25))
    }

    @Test
    fun aCardWithAnotherNumberIsRejected() {
        assertRejected(
            "the card of group 1.1 has another number",
            edited { image ->
                drawImage(image.getSubimage(170, 195, 131, 30), 19, 195, null)
            },
        )
    }

    @Test
    fun aPictureOfAnotherSizeIsRejected() {
        val message =
            assertFailsWith<ScheduleParseException> { hours(jpeg(BufferedImage(800, 420, BufferedImage.TYPE_INT_RGB))) }.message
        assertEquals("the picture has an unknown size of 800 by 420 pixels", message)
    }
}
