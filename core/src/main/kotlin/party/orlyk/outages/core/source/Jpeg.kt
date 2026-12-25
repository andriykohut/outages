package party.orlyk.outages.core.source

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The width and the height of a block of pixels, which a JPEG stores as the strengths of [BLOCK] * [BLOCK] waves. */
private const val BLOCK = 8

/** The places in a block of the values in the order of the file, which goes in diagonals from the top left corner. */
private val ZIGZAG: IntArray =
    (0 until BLOCK * BLOCK)
        .sortedWith(
            compareBy<Int> { it / BLOCK + it % BLOCK }
                .thenBy { if ((it / BLOCK + it % BLOCK) % 2 == 0) it % BLOCK else it / BLOCK },
        ).toIntArray()

/** How much the wave with the number `i % BLOCK` adds to the pixel with the number `i / BLOCK` in a row or a column. */
private val WAVES =
    DoubleArray(BLOCK * BLOCK) { i ->
        val wave = i % BLOCK
        (if (wave == 0) sqrt(0.5) else 1.0) / 2 * cos((2 * (i / BLOCK) + 1) * wave * PI / (2 * BLOCK))
    }

/**
 * Returns how bright the pixels of the picture in the file [jpeg] are, a byte for each from 0 for black to 255 for white.
 * The colours are left out.
 *
 * The JDK's own reader of pictures is missing on Android and needs libraries that the server's image does not have, so
 * this reads the usual kind of JPEG: baseline, with all colours in one scan and without restart marks.
 *
 * @param isKnownSize whether a picture can have this width and height. It is asked before there is memory for the pixels.
 * @throws ScheduleParseException if the file is damaged, or its picture is of another kind or not of a known size.
 */
internal fun readJpegBrightness(
    jpeg: ByteArray,
    isKnownSize: (width: Int, height: Int) -> Boolean,
): Picture =
    try {
        JpegReader(jpeg, isKnownSize).read()
    } catch (_: IndexOutOfBoundsException) {
        throw ScheduleParseException("the picture is damaged or cut off")
    }

private class JpegReader(
    private val file: ByteArray,
    private val isKnownSize: (width: Int, height: Int) -> Boolean,
) {
    /** One of the picture's colours, or its brightness, which comes first. A unit of the file has [across] * [down] of its blocks. */
    private class Component(
        val id: Int,
        val across: Int,
        val down: Int,
        val scale: Int,
    ) {
        var firstCodes: Codes? = null
        var otherCodes: Codes? = null

        /** The first value of the block before, from which the next one is stored as a difference. */
        var first = 0
    }

    /** Codes of 1 to 16 bits: [counts] tells how many there are of each length, and [values] what they stand for, in order. */
    private class Codes(
        val counts: IntArray,
        val values: IntArray,
    )

    private var at = 0
    private var bits = 0
    private var bitsLeft = 0

    private val scales = arrayOfNulls<IntArray>(4)
    private val firstCodes = arrayOfNulls<Codes>(4)
    private val otherCodes = arrayOfNulls<Codes>(4)
    private var width = 0
    private var height = 0
    private var components = emptyList<Component>()

    fun read(): Picture {
        if (word() != 0xFFD8) throw ScheduleParseException("the picture is not a JPEG")
        while (true) {
            val marker = word()
            val end = at + word()
            when (marker) {
                0xFFDB -> while (at < end) readScales()
                0xFFC4 -> while (at < end) readCodes()
                0xFFC0 -> readSize()
                0xFFDD -> throw ScheduleParseException("the picture has restart marks")
                0xFFDA -> return readPixels(end)
                in 0xFFC1..0xFFCF -> throw ScheduleParseException("the picture is not a baseline JPEG")
                !in 0xFF01..0xFFFE -> throw ScheduleParseException("the picture is damaged")
            }
            at = end
        }
    }

    private fun byte(): Int = file[at++].toInt() and 0xFF

    private fun word(): Int = (byte() shl 8) or byte()

    private fun readScales() {
        val number = byte()
        // The upper half of the byte is not zero for scales of two bytes.
        scales[number] = IntArray(BLOCK * BLOCK) { byte() }
    }

    private fun readCodes() {
        val kind = byte()
        val counts = IntArray(16) { byte() }
        val codes = Codes(counts, IntArray(counts.sum()) { byte() })
        (if (kind shr 4 == 0) firstCodes else otherCodes)[kind and 0xF] = codes
    }

    private fun readSize() {
        if (byte() != 8) throw ScheduleParseException("the picture does not have 8 bits for each value")
        height = word()
        width = word()
        if (!isKnownSize(width, height)) throw ScheduleParseException("the picture has an unknown size of $width by $height pixels")
        components =
            List(byte()) {
                val id = byte()
                val blocks = byte()
                Component(id, blocks shr 4, blocks and 0xF, byte())
            }
        val brightness = components.firstOrNull()
        if (brightness == null || components.any { it.across !in 1..brightness.across || it.down !in 1..brightness.down }) {
            throw ScheduleParseException("the picture has unknown components")
        }
    }

    private fun readPixels(start: Int): Picture {
        if (components.isEmpty() || byte() != components.size) throw ScheduleParseException("the picture is not in one scan")
        for (component in components) {
            if (byte() != component.id) throw ScheduleParseException("the picture has unknown components")
            val codes = byte()
            component.firstCodes = firstCodes[codes shr 4]
            component.otherCodes = otherCodes[codes and 0xF]
        }
        at = start

        val brightness = components.first()
        val unitWidth = brightness.across * BLOCK
        val unitHeight = brightness.down * BLOCK
        val unitsAcross = (width + unitWidth - 1) / unitWidth
        val units = unitsAcross * ((height + unitHeight - 1) / unitHeight)
        val pixels = ByteArray(width * height)
        for (unit in 0 until units) {
            for (component in components) {
                for (block in 0 until component.across * component.down) {
                    val values = readBlock(component)
                    if (component !== brightness) continue
                    val left = unit % unitsAcross * unitWidth + block % component.across * BLOCK
                    val top = unit / unitsAcross * unitHeight + block / component.across * BLOCK
                    draw(values, pixels, left, top)
                }
            }
        }
        if (word() != 0xFFD9) throw ScheduleParseException("the picture is damaged")
        return Picture(width, height, pixels)
    }

    private fun bit(): Int {
        if (bitsLeft == 0) {
            bits = byte()
            // A byte of 0xFF in the pixels is followed by a zero, and anything else after it is a marker.
            if (bits == 0xFF && byte() != 0) throw ScheduleParseException("the picture is damaged")
            bitsLeft = 8
        }
        bitsLeft--
        return (bits shr bitsLeft) and 1
    }

    /** Reads a number of [size] bits. Those that begin with a zero are negative. */
    private fun number(size: Int): Int {
        val number = (0 until size).fold(0) { number, _ -> (number shl 1) or bit() }
        return if (size > 0 && number shr (size - 1) == 0) number - (1 shl size) + 1 else number
    }

    private fun value(codes: Codes?): Int {
        if (codes == null) throw ScheduleParseException("the picture is damaged")
        var code = 0
        var firstOfLength = 0
        var before = 0
        for (count in codes.counts) {
            code = (code shl 1) or bit()
            if (code - firstOfLength < count) return codes.values[before + code - firstOfLength]
            before += count
            firstOfLength = (firstOfLength + count) shl 1
        }
        throw ScheduleParseException("the picture is damaged")
    }

    /** Reads the strengths of a block's waves, in rows. */
    private fun readBlock(component: Component): IntArray {
        val scale = scales[component.scale] ?: throw ScheduleParseException("the picture is damaged")
        val values = IntArray(BLOCK * BLOCK)
        component.first += number(value(component.firstCodes))
        values[0] = component.first * scale[0]
        var i = 1
        while (i < values.size) {
            val code = value(component.otherCodes)
            val zeros = code shr 4
            val size = code and 0xF
            // Without a number, the code says that only zeros are left, or that there are 16 of them.
            if (size == 0 && zeros < 15) break
            i += zeros
            if (size > 0) values[ZIGZAG[i]] = number(size) * scale[i]
            i++
        }
        return values
    }

    /** Adds up the waves with the strengths in [values], and puts what is within the picture into [pixels]. */
    private fun draw(
        values: IntArray,
        pixels: ByteArray,
        left: Int,
        top: Int,
    ) {
        val rows = DoubleArray(BLOCK * BLOCK)
        for (y in 0 until BLOCK) {
            for (x in 0 until BLOCK) {
                rows[y * BLOCK + x] = (0 until BLOCK).sumOf { values[y * BLOCK + it] * WAVES[x * BLOCK + it] }
            }
        }
        for (y in 0 until minOf(BLOCK, height - top)) {
            for (x in 0 until minOf(BLOCK, width - left)) {
                val sum = (0 until BLOCK).sumOf { rows[it * BLOCK + x] * WAVES[y * BLOCK + it] }
                pixels[(top + y) * width + left + x] = (sum + 128).roundToInt().coerceIn(0, 255).toByte()
            }
        }
    }
}
