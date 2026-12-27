package party.orlyk.outages.core.source

import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** A piece of [text] on a page of a PDF, the first [page] being 0. It starts [x] points from the left and [y] from the bottom. */
internal data class PdfText(
    val page: Int,
    val x: Double,
    val y: Double,
    val text: String,
)

/**
 * Returns the text of a PDF that LibreOffice wrote, in the order in which it is drawn.
 *
 * It reads only what those files have: numbered objects with one table of their places, compressed pages of one level, and
 * pieces of text that each have a place of their own.
 *
 * @throws ScheduleParseException if the file is damaged, of another kind or unexpectedly large.
 */
internal fun readPdfText(pdf: ByteArray): List<PdfText> = PdfReader(pdf).texts()

private class PdfReader(
    private val bytes: ByteArray,
) {
    /** The file with a character for each byte, so that places in it are places in [bytes]. */
    private val file = bytes.toString(Charsets.ISO_8859_1)
    private val places: List<Int>
    private val root: Int

    init {
        val table = match(REFERENCES, find(REFERENCES_PLACE, file.takeLast(TAIL), "cross-references").toInt(), "cross-references")
        val count = table.groupValues[1].toInt()
        val start = table.range.last + 1
        if (start + count * ENTRY_LENGTH > file.length) unknown("cross-references that are cut off")
        places =
            List(count) { file.substring(start + it * ENTRY_LENGTH).take(PLACE_LENGTH).toIntOrNull() ?: unknown("cross-reference $it") }
        root = reference("Root", file.substring(start + count * ENTRY_LENGTH))
    }

    fun texts(): List<PdfText> {
        val kids = find(KIDS, dictionary(reference("Pages", dictionary(root))), "pages")
        val pages = REFERENCE.findAll(kids).map { dictionary(it.groupValues[1].toInt()) }.toList()
        if (pages.size > MAX_PAGES) unknown("${pages.size} pages")
        return pages.flatMapIndexed { number, page ->
            val fonts = fonts(dictionary(reference("Font", dictionary(reference("Resources", page)))))
            stream(reference("Contents", page)).between("BT\n", "ET").filter { it.isNotBlank() }.map { text(number, it.trim(), fonts) }
        }
    }

    /** The letters of each font in [names], by their codes in hexadecimal digits. */
    private fun fonts(names: String): Map<String, Map<String, String>> =
        FONT.findAll(names).associate { font ->
            val (name, number) = font.destructured
            val letters = stream(reference("ToUnicode", dictionary(number.toInt()))).between("beginbfchar", "endbfchar")
            name to letters.flatMap { LETTER.findAll(it) }.associate { it.groupValues[1] to utf16(it.groupValues[2]) }
        }

    private fun utf16(digits: String): String = digits.chunked(4) { it.toString().toInt(16).toChar() }.joinToString("")

    private fun text(
        page: Int,
        operators: String,
        fonts: Map<String, Map<String, String>>,
    ): PdfText {
        val (x, y, font, shown) = TEXT.matchEntire(operators)?.destructured ?: unknown("text \"${operators.take(100)}\"")
        val letters = fonts[font] ?: unknown("font $font")
        val codes = CODES.findAll(shown).flatMap { it.groupValues[1].chunked(2) }
        return PdfText(page, x.toDouble(), y.toDouble(), codes.joinToString("") { letters[it] ?: unknown("no letter for $it") })
    }

    /** The start of object [number] up to its stream, or the whole object if it has none. */
    private fun dictionary(number: Int): String {
        val place = places.getOrNull(number)?.takeIf { it <= file.length } ?: unknown("no object $number")
        val start = file.substring(place, minOf(place + LONGEST_DICTIONARY, file.length))
        if (!start.startsWith("$number 0 obj")) unknown("no object $number")
        return start.substringBefore("endobj").substringBefore("stream")
    }

    /** The content of the stream that is object [number], with a character for each byte. */
    private fun stream(number: Int): String {
        val dictionary = dictionary(number)
        if (FILTER !in dictionary) unknown("object $number has another compression")
        val content = match(STREAM, places[number] + dictionary.length, "stream in object $number").range.last + 1
        val inflater = Inflater()
        try {
            inflater.setInput(bytes, content, bytes.size - content)
            val inflated = ByteArray(MAX_STREAM_BYTES)
            val size = inflater.inflate(inflated)
            if (!inflater.finished()) unknown("a stream is damaged or too large")
            return String(inflated, 0, size, Charsets.ISO_8859_1)
        } catch (_: DataFormatException) {
            unknown("a stream is damaged or too large")
        } finally {
            inflater.end()
        }
    }

    private fun reference(
        name: String,
        dictionary: String,
    ): Int = find(Regex("/$name (\\d{1,6}) 0 R"), dictionary, name).toInt()

    private fun find(
        pattern: Regex,
        text: String,
        what: String,
    ): String = pattern.find(text)?.groupValues?.get(1) ?: unknown("no $what")

    private fun match(
        pattern: Regex,
        place: Int,
        what: String,
    ): MatchResult = (if (place <= file.length) pattern.matchAt(file, place) else null) ?: unknown("no $what")

    private fun unknown(what: String): Nothing = throw ScheduleParseException("not a PDF of a known kind: $what")

    private companion object {
        /** Where the end of the file says that the table of places starts. */
        val REFERENCES_PLACE = Regex("""startxref\s+(\d{1,9})\s+%%EOF""")
        const val TAIL = 64

        /** The start of the table. An entry for each object follows: ten digits of its place and what is not needed. */
        val REFERENCES = Regex("""xref\s+0 (\d{1,5})\r?\n""")
        const val ENTRY_LENGTH = 20
        const val PLACE_LENGTH = 10

        val KIDS = Regex("""/Kids\s*\[([^\]]*)]""")
        val REFERENCE = Regex("""(\d{1,6}) 0 R""")
        val FONT = Regex("""/(F\d+) (\d{1,6}) 0 R""")
        const val FILTER = "/Filter/FlateDecode>>"
        val STREAM = Regex("""stream\r?\n""")

        /** A code and its letter in UTF-16, which can be more than one character. */
        val LETTER = Regex("""<([\dA-F]{2})> <((?:[\dA-F]{4}){1,4})>""")

        /** A place, a font with its size, and codes in one piece or with gaps between them. */
        val TEXT = Regex("""(-?\d+(?:\.\d+)?) (-?\d+(?:\.\d+)?) Td /(F\d+) [\d.]+ Tf ?(\[[-\d.A-F<>]*]TJ|<[\dA-F]*>Tj)""")
        val CODES = Regex("""<([\dA-F]*)>""")

        const val LONGEST_DICTIONARY = 10_000
        const val MAX_PAGES = 20
        const val MAX_STREAM_BYTES = 2 shl 20
    }
}
