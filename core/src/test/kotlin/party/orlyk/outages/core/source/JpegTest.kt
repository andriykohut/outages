package party.orlyk.outages.core.source

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Writes [image] as a JPEG with little loss. */
internal fun jpeg(
    image: BufferedImage,
    progressive: Boolean = false,
): ByteArray {
    val file = ByteArrayOutputStream()
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    val settings =
        writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = 0.95f
            if (progressive) progressiveMode = ImageWriteParam.MODE_DEFAULT
        }
    ImageIO.createImageOutputStream(file).use { out ->
        writer.output = out
        writer.write(null, IIOImage(image, null, null), settings)
    }
    writer.dispose()
    return file.toByteArray()
}

class JpegTest {
    /** Stripes and a slope, of a size that is not a whole number of blocks. */
    private fun image(type: Int): BufferedImage {
        val image = BufferedImage(45, 37, type)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val slope = 60 + 2 * x + y
                image.setRGB(x, y, if (x / 5 % 3 == 0) Color(250, 200, 160).rgb else Color(slope, slope, slope).rgb)
            }
        }
        return image
    }

    private fun read(jpeg: ByteArray): Picture = readJpegBrightness(jpeg) { width, height -> width == 45 && height == 37 }

    private fun assertBrightness(type: Int) {
        val file = jpeg(image(type))
        val expected = ImageIO.read(ByteArrayInputStream(file))

        val picture = read(file)

        assertEquals(45 to 37, picture.width to picture.height)
        for (y in 0 until 37) {
            for (x in 0 until 45) {
                val colour = Color(expected.getRGB(x, y))
                val brightness = 0.299 * colour.red + 0.587 * colour.green + 0.114 * colour.blue
                assertTrue(abs(brightness - picture.pixel(x, y)) < 3, "$x, $y: ${picture.pixel(x, y)} instead of $brightness")
            }
        }
    }

    @Test
    fun readsTheBrightnessOfAPictureInColour() = assertBrightness(BufferedImage.TYPE_INT_RGB)

    @Test
    fun readsAPictureInGrey() {
        val image = BufferedImage(45, 37, BufferedImage.TYPE_BYTE_GRAY)
        for (y in 0 until 37) for (x in 0 until 45) image.raster.setSample(x, y, 0, 60 + 2 * x + y)
        val file = jpeg(image)
        val expected = ImageIO.read(ByteArrayInputStream(file)).raster

        val picture = read(file)

        for (y in 0 until 37) for (x in 0 until 45) assertTrue(abs(expected.getSample(x, y, 0) - picture.pixel(x, y)) <= 1, "$x, $y")
    }

    @Test
    fun rejectsWhatItCannotRead() {
        val file = jpeg(image(BufferedImage.TYPE_INT_RGB))
        val rejected =
            mapOf(
                "not a JPEG" to "<html>".toByteArray(),
                "damaged or cut off" to file.copyOf(file.size / 2),
                "damaged or cut off " to ByteArray(0),
                "is damaged" to file.copyOf(file.size - 2) + byteArrayOf(0, 0, -1, -39),
                "not a baseline JPEG" to jpeg(image(BufferedImage.TYPE_INT_RGB), progressive = true),
            )
        for ((reason, bytes) in rejected) {
            val message = assertFailsWith<ScheduleParseException> { read(bytes) }.message.orEmpty()
            assertTrue(reason.trim() in message, "message was: $message")
        }
        val message = assertFailsWith<ScheduleParseException> { readJpegBrightness(file) { _, _ -> false } }.message
        assertEquals("the picture has an unknown size of 45 by 37 pixels", message)
    }
}
