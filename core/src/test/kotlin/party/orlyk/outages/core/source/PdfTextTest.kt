package party.orlyk.outages.core.source

import java.io.ByteArrayOutputStream
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private val LETTERS = "0123456789:-. Чергавідключень".toList().distinct()

/** Writes a page of a PDF with [text] at each place, as LibreOffice does: a code for each letter, and gaps between some. */
internal fun pdfPage(vararg texts: Triple<Double, Double, String>): String =
    texts.joinToString("") { (x, y, text) ->
        val codes = text.map { "%02X".format(LETTERS.indexOf(it) + 1) }
        val shown = if (codes.size == 1) "<${codes.single()}>Tj" else "[<${codes.first()}>-7<${codes.drop(1).joinToString("")}>]TJ"
        "q 0 0 0 rg\nBT\n$x $y Td /F1 6.298 Tf$shown\nET\nQ\n"
    }

/** Writes a PDF with [pages], each given as its drawing operators, and the font F1. */
internal fun pdf(
    vararg pages: String,
    fontMap: String =
        "1 begincodespacerange\n<00> <FF>\nendcodespacerange\n${LETTERS.size} beginbfchar\n" +
            LETTERS.withIndex().joinToString("") { (i, letter) -> "<%02X> <%04X>\n".format(i + 1, letter.code) } + "endbfchar\n",
): ByteArray {
    val file = ByteArrayOutputStream()
    val offsets = mutableListOf<Int>()

    fun write(text: String) = file.write(text.toByteArray(Charsets.ISO_8859_1))

    fun begin(dictionary: String) {
        offsets += file.size()
        write("${offsets.size} 0 obj\n<<$dictionary>>\n")
    }

    fun add(dictionary: String) {
        begin(dictionary)
        write("endobj\n\n")
    }

    fun addStream(content: String) {
        begin("/Length 1 0 R/Filter/FlateDecode")
        write("stream\n")
        file.write(
            ByteArrayOutputStream()
                .also { bytes ->
                    DeflaterOutputStream(bytes).use { it.write(content.toByteArray()) }
                }.toByteArray(),
        )
        write("\nendstream\nendobj\n\n")
    }
    write("%PDF-1.7\n")
    add("/Type/Catalog/Pages 2 0 R\n/Lang(uk-UA)\n")
    add("/Type/Pages\n/Kids[ ${pages.indices.joinToString(" ") { "${7 + 2 * it} 0 R" }} ]\n/Count ${pages.size}")
    add("\n/Font 4 0 R\n/ProcSet[/PDF/Text]\n")
    add("/F1 5 0 R\n")
    add("/Type/Font/Subtype/TrueType/BaseFont/BAAAAA+TimesNewRomanPSMT\n/ToUnicode 6 0 R\n")
    addStream(fontMap)
    pages.forEachIndexed { i, page ->
        add("/Type/Page/Parent 2 0 R/Resources 3 0 R/MediaBox[0 0 841.9 595.3]/Contents ${8 + 2 * i} 0 R")
        addStream(page)
    }
    val references = file.size()
    write("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
    offsets.forEach { write("%010d 00000 n \n".format(it)) }
    write("trailer\n<</Size ${offsets.size + 1}/Root 1 0 R\n>>\nstartxref\n$references\n%%EOF\n")
    return file.toByteArray()
}

class PdfTextTest {
    private fun assertRejected(
        reason: String,
        file: ByteArray,
    ) = assertEquals(reason, assertFailsWith<ScheduleParseException> { readPdfText(file) }.message)

    @Test
    fun readsTheTextOfEveryPage() {
        val file = pdf(pdfPage(Triple(21.656, 504.345, "00:00-03:00 "), Triple(65.23, -7.5, "1")), pdfPage(Triple(9.0, 8.0, "Черга")))

        assertEquals(
            listOf(PdfText(0, 21.656, 504.345, "00:00-03:00 "), PdfText(0, 65.23, -7.5, "1"), PdfText(1, 9.0, 8.0, "Черга")),
            readPdfText(file),
        )
    }

    @Test
    fun readsAFileOfLibreOffice() {
        val file = checkNotNull(javaClass.getResourceAsStream("/kherson/table-2026-12-21.pdf")).use { it.readBytes() }

        val texts = readPdfText(file)

        assertEquals(listOf(101, 93, 25), texts.groupBy { it.page }.map { it.value.size })
        assertEquals("Г Р А Ф І К", texts.first().text)
        assertEquals(PdfText(2, 21.656, 563.075, "15:00-18:00"), texts.single { it.page == 2 && it.text.startsWith("15:00") })
    }

    @Test
    fun emptyTextIsNoText() = assertEquals(emptyList(), readPdfText(pdf("q\nBT\nET\nQ\n")))

    @Test
    fun rejectsAFileThatIsNotAPdf() =
        assertRejected("not a PDF of a known kind: no cross-references", "<html>Just a moment...</html>".toByteArray())

    @Test
    fun rejectsAFileThatIsCutOff() {
        val file = pdf(pdfPage(Triple(1.0, 2.0, "Черга")))

        assertFailsWith<ScheduleParseException> { readPdfText(file.copyOf(file.size / 2)) }
        // The end of the file with places that are not in it.
        assertFailsWith<ScheduleParseException> { readPdfText(file.copyOfRange(file.size / 2, file.size)) }
    }

    @Test
    fun rejectsADamagedStream() {
        val file = pdf(pdfPage(Triple(1.0, 2.0, "Черга")))
        val stream = String(file, Charsets.ISO_8859_1).lastIndexOf("stream\n", file.size - 400)
        file.fill(0x55, stream + 7, stream + 20)

        assertFailsWith<ScheduleParseException> { readPdfText(file) }
    }

    @Test
    fun rejectsTextInAnotherForm() {
        assertRejected("not a PDF of a known kind: text \"1 0 0 1 5 5 Tm /F1 6 Tf<01>Tj\"", pdf("BT\n1 0 0 1 5 5 Tm /F1 6 Tf<01>Tj\nET\n"))
        assertRejected("not a PDF of a known kind: font F2", pdf("BT\n5 5 Td /F2 6 Tf<01>Tj\nET\n"))
        assertRejected("not a PDF of a known kind: no letter for FE", pdf("BT\n5 5 Td /F1 6 Tf<01FE>Tj\nET\n"))
    }

    @Test
    fun rejectsAStreamThatIsTooLarge() =
        assertRejected(
            "not a PDF of a known kind: a stream is damaged or too large",
            pdf(
                " ".repeat(3 shl 20),
            ),
        )

    @Test
    fun aMalformedPageTakesLittleTime() {
        for (fragment in listOf("BT\n", "BT\n5 5 Td /F1 6 Tf[", "<01>-7", "BT\n5 5 Td /F1 6 Tf<01>Tj\n")) {
            readMalformed(fragment) { page -> runCatching { readPdfText(pdf(page)) } }
            readMalformed(fragment, before = "BT\n5 5 Td /F1 6 Tf[", after = "]TJ\nET\n") { page -> runCatching { readPdfText(pdf(page)) } }
        }
    }
}
