package co.ke.pharmatrack.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class XlsxTest {
    private fun xlsx(parts: Map<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> parts.forEach { (k, v) -> z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    private val ns = """xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships""""

    /** Like the PharmaTrack template: instructions first, rows on "Products". */
    private val template = mapOf(
        "[Content_Types].xml" to "<Types/>",
        "xl/workbook.xml" to """<workbook $ns><sheets><sheet name="How to fill" sheetId="1" r:id="rId1"/><sheet name="Products" sheetId="2" r:id="rId2"/></sheets></workbook>""",
        "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Target="/xl/worksheets/sheet2.xml"/></Relationships>""",
        "xl/sharedStrings.xml" to """<sst $ns><si><t>name</t></si><si><t>selling_price</t></si><si><r><t>Pana</t></r><r><t>dol &amp; co</t></r></si><si><t>expiry_date</t></si></sst>""",
        "xl/worksheets/sheet1.xml" to """<worksheet $ns><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Read me</t></is></c></row></sheetData></worksheet>""",
        "xl/worksheets/sheet2.xml" to """<worksheet $ns><sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="D1" t="s"><v>3</v></c></row>
            <row r="3"><c r="A3" t="s"><v>2</v></c><c r="B3"><v>12.5</v></c><c r="C3" t="b"><v>1</v></c><c r="D3" s="4"><v>46112</v></c></row>
            <row r="4"><c r="A4" t="str"><f>A3</f><v>Formula text</v></c><c r="B4" t="e"><v>#N/A</v></c><c r="AA4" t="inlineStr"><is><t>far</t></is></c></row>
        </sheetData></worksheet>""",
    )

    @Test fun readsTheProductsSheet() {
        val rows = Xlsx.read(ByteArrayInputStream(xlsx(template)))
        assertEquals(4, rows.size)
        assertEquals(listOf("name", "selling_price", null, "expiry_date"), rows[0].take(4))
        assertEquals(List(27) { null }, rows[1])
        assertEquals(listOf("Panadol & co", 12.5, "true", 46112.0), rows[2].take(4))
        assertEquals("Formula text", rows[3][0])
        assertEquals(null, rows[3][1])
        assertEquals("far", rows[3][26])
        // The serial date becomes the expiry the web reads.
        assertEquals("2026-03-31", ImportRows.cleanDate(rows[2][3]))
    }

    @Test fun fallsBackToTheFirstSheet() {
        val noProducts = template + ("xl/workbook.xml" to """<workbook $ns><sheets><sheet name="Stock" sheetId="1" r:id="rId2"/></sheets></workbook>""")
        assertEquals("name", Xlsx.read(ByteArrayInputStream(xlsx(noProducts)))[0][0])
    }

    @Test fun columnLetters() {
        assertEquals(0, Xlsx.columnOf("A1")); assertEquals(25, Xlsx.columnOf("Z9")); assertEquals(26, Xlsx.columnOf("AA4")); assertEquals(702, Xlsx.columnOf("AAA1"))
    }

    @Test fun notASpreadsheet() {
        assertThrows(Xlsx.Unreadable::class.java) { Xlsx.read(ByteArrayInputStream("name,price\n".toByteArray())) }
    }
}
