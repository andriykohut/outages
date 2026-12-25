package party.orlyk.outages.core.source

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Writes [rows], each with its filter byte first, as a PNG; [header] is what follows the size in its first chunk. */
internal fun png(
    width: Int,
    rows: List<ByteArray>,
    header: ByteArray = byteArrayOf(8, 2, 0, 0, 0),
): ByteArray {
    val file = ByteArrayOutputStream()
    val out = DataOutputStream(file)

    fun chunk(
        type: String,
        data: ByteArray,
    ) {
        out.writeInt(data.size)
        val body = type.toByteArray() + data
        out.write(body)
        out.writeInt(CRC32().apply { update(body) }.value.toInt())
    }
    out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
    val size = ByteArrayOutputStream().also { DataOutputStream(it).apply { writeInt(width) }.writeInt(rows.size) }.toByteArray()
    chunk("IHDR", size + header)
    chunk("tEXt", "Software\u0000test".toByteArray())
    val data = ByteArrayOutputStream().also { bytes -> DeflaterOutputStream(bytes).use { zip -> rows.forEach(zip::write) } }.toByteArray()
    // The pixels can be split between chunks anywhere.
    chunk("IDAT", data.copyOfRange(0, 3))
    chunk("IDAT", data.copyOfRange(3, data.size))
    chunk("IEND", ByteArray(0))
    return file.toByteArray()
}

class PngTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun undoesEveryFilter() {
        // Two pixels a row; the bytes of a filtered row are differences from the pixels to the left, above or both.
        val rows =
            listOf(
                bytes(0, 10, 20, 30, 40, 50, 60),
                bytes(1, 250, 1, 2, 10, 10, 10),
                bytes(2, 1, 1, 1, 1, 1, 1),
                bytes(3, 5, 5, 5, 5, 5, 5),
                bytes(4, 1, 1, 1, 1, 1, 1),
                bytes(0, 100, 15, 50, 100, 20, 60),
                // The second pixel is predicted from the left, from above left and from above.
                bytes(4, 10, 251, 0, 1, 1, 1),
            )

        assertContentEquals(
            bytes(
                *intArrayOf(10, 20, 30, 40, 50, 60),
                *intArrayOf(250, 1, 2, 4, 11, 12),
                *intArrayOf(251, 2, 3, 5, 12, 13),
                *intArrayOf(130, 6, 6, 72, 14, 14),
                *intArrayOf(131, 7, 7, 73, 15, 15),
                *intArrayOf(100, 15, 50, 100, 20, 60),
                *intArrayOf(110, 10, 50, 111, 16, 61),
            ),
            readPng(png(2, rows), PixelKind.RGB) { width, height -> width == 2 && height == 7 }.pixels,
        )
    }

    @Test
    fun readsPixelsOfFourBytes() {
        val rows = listOf(bytes(0, 1, 2, 3, 4, 5, 6, 7, 8), bytes(1, 9, 9, 9, 9, 1, 1, 1, 1), bytes(4, 1, 1, 1, 1, 1, 1, 1, 1))

        val picture = readPng(png(2, rows, bytes(8, 6, 0, 0, 0)), PixelKind.RGBA) { _, _ -> true }

        assertEquals(listOf(2, 3), listOf(picture.width, picture.height))
        assertContentEquals(
            bytes(
                *intArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
                *intArrayOf(9, 9, 9, 9, 10, 10, 10, 10),
                *intArrayOf(10, 10, 10, 10, 11, 11, 11, 11),
            ),
            picture.pixels,
        )
    }

    private fun read(file: ByteArray) = readPng(file, PixelKind.RGB) { width, height -> width == 1 && height == 2 }

    @Test
    fun rejectsAnythingElse() {
        val row = bytes(0, 1, 2, 3)
        val good = png(1, listOf(row, row))
        assertContentEquals(bytes(1, 2, 3, 1, 2, 3), read(good).pixels)

        for ((what, file) in mapOf(
            "empty" to ByteArray(0),
            "a web page" to "<html>Just a moment...</html>".toByteArray(),
            "another width" to png(2, listOf(row, row)),
            "another height" to png(1, listOf(row)),
            "16 bits" to png(1, listOf(row, row), bytes(16, 2, 0, 0, 0)),
            "four bytes a pixel" to png(1, listOf(row, row), bytes(8, 6, 0, 0, 0)),
            "a palette" to png(1, listOf(row, row), bytes(8, 3, 0, 0, 0)),
            "interlaced" to png(1, listOf(row, row), bytes(8, 2, 0, 0, 1)),
            "an unknown filter" to png(1, listOf(row, bytes(5, 1, 2, 3))),
            "short rows" to png(1, listOf(row, bytes(0, 1))),
            "long rows" to png(1, listOf(row, bytes(0, 1, 2, 3, 4))),
            "cut off" to good.copyOf(good.size - 20),
            "without its end" to good.copyOf(good.size - 12),
            "a changed byte" to good.copyOf().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() },
            "a chunk of negative length" to good.copyOf().also { it[33] = -1 },
        )) {
            assertFailsWith<ScheduleParseException>(what) { read(file) }
        }
    }
}
