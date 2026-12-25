package party.orlyk.outages.core.source

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.util.zip.InflaterInputStream
import kotlin.math.abs

private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

/** The kinds of pixels that can be read: [code] is the kind's number in the header of a PNG, [bytes] the size of a pixel. */
internal enum class PixelKind(
    val code: Byte,
    val bytes: Int,
) {
    /** A byte each for red, green and blue. */
    RGB(2, 3),

    /** The same and a byte for how opaque the pixel is. */
    RGBA(6, 4),
}

/**
 * The [pixels] of a picture, from left to right and from top to bottom, each as the bytes of its [PixelKind], or as one byte
 * that tells how bright it is.
 */
internal class Picture(
    val width: Int,
    val height: Int,
    val pixels: ByteArray,
) {
    private val pixelBytes = pixels.size / (width * height)

    /** Returns the bytes of a pixel in order, such as 0xRRGGBB, or how bright it is. */
    fun pixel(
        x: Int,
        y: Int,
    ): Int {
        val at = (y * width + x) * pixelBytes
        return (0 until pixelBytes).fold(0) { pixel, i -> (pixel shl 8) or (pixels[at + i].toInt() and 0xFF) }
    }

    /**
     * Makes the pixels in [columns] and [rows] zero in all their bytes and returns the colour they had, as [pixel] does.
     * Returns null if they had more than one.
     */
    fun takeColour(
        columns: IntRange,
        rows: IntRange,
    ): Int? {
        val colours = mutableSetOf<Int>()
        for (y in rows) {
            for (x in columns) {
                colours += pixel(x, y)
                val at = (y * width + x) * pixelBytes
                pixels.fill(0, at, at + pixelBytes)
            }
        }
        return colours.singleOrNull()
    }
}

/**
 * Returns the picture in the file [png], which has pixels of [kind].
 *
 * The JDK's own reader of pictures is missing on Android and needs libraries that the server's image does not have, so
 * this reads the kinds of PNG that are needed.
 *
 * @param isKnownSize whether a picture can have this width and height. It is asked before there is memory for the pixels.
 * @throws ScheduleParseException if the file is damaged, or its picture is of another kind or not of a known size.
 */
internal fun readPng(
    png: ByteArray,
    kind: PixelKind,
    isKnownSize: (width: Int, height: Int) -> Boolean,
): Picture =
    try {
        val file = DataInputStream(png.inputStream())
        val (width, height) = size(file, kind)
        if (!isKnownSize(width, height)) throw ScheduleParseException("the picture has an unknown size of $width by $height pixels")
        val stride = width * kind.bytes
        val pixels = ByteArray(height * stride)
        DataInputStream(InflaterInputStream(compressedPixels(file).inputStream())).use { rows ->
            for (y in 0 until height) {
                val filter = rows.readUnsignedByte()
                rows.readFully(pixels, y * stride, stride)
                undo(filter, pixels, y * stride, stride, kind.bytes)
            }
            // Reading to the end also checks the checksum of the data.
            if (rows.read() != -1) throw ScheduleParseException("the picture has more data than pixels")
        }
        Picture(width, height, pixels)
    } catch (e: IOException) {
        throw ScheduleParseException("the picture is damaged: ${e.message}")
    }

private class Chunk(
    val type: String,
    val content: ByteArray,
)

private fun nextChunk(file: DataInputStream): Chunk {
    val length = file.readInt()
    val type = bytes(file, 4).decodeToString()
    val content = bytes(file, length)
    file.readInt() // The checksum of the chunk.
    return Chunk(type, content)
}

private fun bytes(
    file: DataInputStream,
    count: Int,
): ByteArray {
    if (count !in 0..file.available()) throw ScheduleParseException("the picture is cut off")
    return ByteArray(count).also(file::readFully)
}

/** Reads the start of [file] and returns the width and the height of its picture. */
private fun size(
    file: DataInputStream,
    kind: PixelKind,
): Pair<Int, Int> {
    if (!bytes(file, SIGNATURE.size).contentEquals(SIGNATURE)) throw ScheduleParseException("the picture is not a PNG")
    val chunk = nextChunk(file)
    val header = DataInputStream(chunk.content.inputStream())
    val size = header.readInt() to header.readInt()
    // 8 bits for each byte of a pixel, the standard methods, not interlaced.
    val known = byteArrayOf(8, kind.code, 0, 0, 0)
    if (chunk.type != "IHDR" || !header.readBytes().contentEquals(known)) throw ScheduleParseException("the picture is not in 8-bit $kind")
    return size
}

/** Reads the rest of [file]. */
private fun compressedPixels(file: DataInputStream): ByteArray {
    val data = ByteArrayOutputStream()
    while (true) {
        val chunk = nextChunk(file)
        when (chunk.type) {
            "IDAT" -> data.write(chunk.content)
            "IEND" -> return data.toByteArray()
        }
    }
}

/**
 * Turns the row of [stride] bytes from [start] on in [pixels] from differences into colours. By [filter] these are
 * differences from the pixel to the left, the one above, the mean of both, or the one of three neighbours that is
 * closest to left + above - above left. A pixel has [pixelBytes] bytes.
 */
private fun undo(
    filter: Int,
    pixels: ByteArray,
    start: Int,
    stride: Int,
    pixelBytes: Int,
) {
    for (i in start until start + stride) {
        val hasLeft = i - start >= pixelBytes
        val left = if (hasLeft) pixels[i - pixelBytes].toInt() and 0xFF else 0
        val above = if (start > 0) pixels[i - stride].toInt() and 0xFF else 0
        val aboveLeft = if (hasLeft && start > 0) pixels[i - stride - pixelBytes].toInt() and 0xFF else 0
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
