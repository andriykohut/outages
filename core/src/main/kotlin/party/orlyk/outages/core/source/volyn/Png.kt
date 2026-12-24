package party.orlyk.outages.core.source.volyn

import party.orlyk.outages.core.source.ScheduleParseException
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.util.zip.InflaterInputStream
import kotlin.math.abs

private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

/** What follows the size in the header: 8 bits for each of red, green and blue, the standard methods, not interlaced. */
private val RGB_8 = byteArrayOf(8, 2, 0, 0, 0)
private const val PIXEL_BYTES = 3

/**
 * Returns the pixels of the picture in the file [png], from left to right and from top to bottom, as three bytes each:
 * red, green and blue.
 *
 * The JDK's own reader of pictures is missing on Android and needs libraries that the server's image does not have, so
 * this reads the one kind of PNG that is needed.
 *
 * @throws ScheduleParseException if the file is damaged, of another kind or not of [width] by [height] pixels.
 */
internal fun rgbPixels(
    png: ByteArray,
    width: Int,
    height: Int,
): ByteArray =
    try {
        val stride = width * PIXEL_BYTES
        val pixels = ByteArray(height * stride)
        DataInputStream(InflaterInputStream(compressedPixels(png, width, height).inputStream())).use { rows ->
            for (y in 0 until height) {
                val filter = rows.readUnsignedByte()
                rows.readFully(pixels, y * stride, stride)
                undo(filter, pixels, y * stride, stride)
            }
            // Reading to the end also checks the checksum of the data.
            if (rows.read() != -1) throw ScheduleParseException("the picture has more data than pixels")
        }
        pixels
    } catch (e: IOException) {
        throw ScheduleParseException("the picture is damaged: ${e.message}")
    }

private fun compressedPixels(
    png: ByteArray,
    width: Int,
    height: Int,
): ByteArray {
    val file = DataInputStream(png.inputStream())
    val data = ByteArrayOutputStream()

    fun bytes(count: Int): ByteArray {
        if (count !in 0..file.available()) throw ScheduleParseException("the picture is cut off")
        return ByteArray(count).also(file::readFully)
    }
    if (!bytes(SIGNATURE.size).contentEquals(SIGNATURE)) throw ScheduleParseException("the picture is not a PNG")
    while (true) {
        val length = file.readInt()
        val type = bytes(4).decodeToString()
        val content = bytes(length)
        file.readInt() // The checksum of the chunk.
        when (type) {
            "IHDR" -> {
                val header = DataInputStream(content.inputStream())
                if (header.readInt() != width || header.readInt() != height || !header.readBytes().contentEquals(RGB_8)) {
                    throw ScheduleParseException("the picture is not in 8-bit RGB of $width by $height pixels")
                }
            }

            "IDAT" -> {
                data.write(content)
            }

            "IEND" -> {
                return data.toByteArray()
            }
        }
    }
}

/**
 * Turns the row of [stride] bytes from [start] on in [pixels] from differences into colours. By [filter] these are
 * differences from the pixel to the left, the one above, the mean of both, or the one of three neighbours that is
 * closest to left + above - above left.
 */
private fun undo(
    filter: Int,
    pixels: ByteArray,
    start: Int,
    stride: Int,
) {
    for (i in start until start + stride) {
        val hasLeft = i - start >= PIXEL_BYTES
        val left = if (hasLeft) pixels[i - PIXEL_BYTES].toInt() and 0xFF else 0
        val above = if (start > 0) pixels[i - stride].toInt() and 0xFF else 0
        val aboveLeft = if (hasLeft && start > 0) pixels[i - stride - PIXEL_BYTES].toInt() and 0xFF else 0
        val predicted =
            when (filter) {
                0 -> 0
                1 -> left
                2 -> above
                3 -> (left + above) / 2
                4 -> listOf(left, above, aboveLeft).minBy { abs(left + above - aboveLeft - it) }
                else -> throw ScheduleParseException("the picture has an unknown filter $filter")
            }
        pixels[i] = (pixels[i] + predicted).toByte()
    }
}
