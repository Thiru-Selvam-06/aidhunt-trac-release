package com.example.excel

import com.example.data.reporting.CashBalanceStatus
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * Self-contained, standards-compliant OpenXML (.xlsx) workbook writer and reader.
 *
 * Key Guarantees:
 * - Produces genuine OOXML ZIP packages (`[Content_Types].xml`, `_rels/.rels`, `xl/workbook.xml`,
 *   `xl/_rels/workbook.xml.rels`, `xl/styles.xml`, `xl/worksheets/sheetN.xml`).
 * - Writes numeric currency cells (`t="n"`, style `STYLE_CURRENCY` / `STYLE_CURRENCY_BOLD`)
 *   rounded to exact paisa precision (2 decimal places), never formatted text strings.
 * - Writes IST date and date-time cells as genuine numeric Excel 1900 serial dates (`t="n"`,
 *   styles `STYLE_DATE` / `STYLE_DATETIME`), falling back to explicit text disclosure when
 *   a timestamp is unrecorded (`<= 0L`).
 * - Protects against spreadsheet formula injection (`=`, `+`, `-`, `@`, `\t`, `\r`) on all
 *   user-supplied or text cells by prefixing a neutralizing apostrophe (`'`).
 * - Enforces Excel's 31-character worksheet name limit, strips illegal characters (`: \ / ? * [ ]`),
 *   and guarantees uniqueness across all sheets in a workbook.
 * - Supports custom column widths, wrapped headings, frozen header rows, and `<autoFilter>`.
 */
object ExcelWorkbookEngine {

    const val XLSX_MIME_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    // Style indices defined in xl/styles.xml
    const val STYLE_DEFAULT = 0
    const val STYLE_TITLE_BANNER = 1
    const val STYLE_SUBTITLE_META = 2
    const val STYLE_SECTION_HEADER = 3
    const val STYLE_TABLE_HEADER = 4
    const val STYLE_TEXT = 5
    const val STYLE_TEXT_BOLD = 6
    const val STYLE_CURRENCY = 7
    const val STYLE_CURRENCY_BOLD = 8
    const val STYLE_DATE = 9
    const val STYLE_DATETIME = 10
    const val STYLE_INTEGER = 11
    const val STYLE_INTEGER_BOLD = 12
    const val STYLE_PERCENT = 13
    const val STYLE_PERCENT_BOLD = 14
    const val STYLE_DISCLOSURE_WARNING = 15

    // Custom number format IDs in xl/styles.xml
    const val NUMFMT_CURRENCY_INR = 164
    const val NUMFMT_DATE_IST = 165
    const val NUMFMT_DATETIME_IST = 166
    const val NUMFMT_PERCENT = 167
    const val NUMFMT_INTEGER = 168

    private const val IST_OFFSET_MILLIS = 19_800_000L // UTC+05:30 (5h 30m)
    private const val MILLIS_PER_DAY = 86_400_000.0
    private const val EXCEL_EPOCH_1970_SERIAL = 25569.0

    private val istZone: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")

    fun formatIstDateText(epochMillis: Long): String {
        if (epochMillis <= 0L) return "Unverified / No Recorded Date"
        val df = SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH).apply { timeZone = istZone }
        return df.format(Date(epochMillis))
    }

    fun formatIstDateTimeText(epochMillis: Long): String {
        if (epochMillis <= 0L) return "Unverified / No Recorded Date"
        val df = SimpleDateFormat("dd MMM yyyy, hh:mm a 'IST'", Locale.ENGLISH).apply { timeZone = istZone }
        return df.format(Date(epochMillis))
    }

    /**
     * Converts epoch milliseconds to an Excel 1900 serial date number in IST (`Asia/Kolkata`).
     */
    fun epochMillisToIstExcelSerial(epochMillis: Long): Double {
        val istLocalMillis = epochMillis + IST_OFFSET_MILLIS
        val serial = EXCEL_EPOCH_1970_SERIAL + (istLocalMillis.toDouble() / MILLIS_PER_DAY)
        return BigDecimal.valueOf(serial).setScale(6, RoundingMode.HALF_UP).toDouble()
    }

    /**
     * Converts an Excel 1900 serial date in IST back to epoch milliseconds (for round-trip verification).
     */
    fun istExcelSerialToEpochMillis(serial: Double): Long {
        val istLocalMillis = ((serial - EXCEL_EPOCH_1970_SERIAL) * MILLIS_PER_DAY).toLong()
        return istLocalMillis - IST_OFFSET_MILLIS
    }

    /**
     * Rounds a double amount to exact paisa precision (2 decimal places).
     */
    fun roundToPaisa(amount: Double): BigDecimal {
        if (amount.isNaN() || amount.isInfinite()) return BigDecimal.ZERO.setScale(2)
        return BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP)
    }

    /**
     * Sanitizes any text string against spreadsheet formula injection (CSV/XLSX DDE/formula attacks).
     * If a text cell begins with `=`, `+`, `-`, `@` (ignoring leading spaces) or starts with `\t` or `\r`,
     * a single quote (`'`) is prepended to force literal text evaluation.
     */
    fun sanitizeFormulaInjection(raw: String): String {
        if (raw.isEmpty()) return raw
        val firstRaw = raw[0]
        if (firstRaw == '\t' || firstRaw == '\r') {
            return "'$raw"
        }
        val trimmed = raw.trimStart()
        if (trimmed.isNotEmpty()) {
            val firstTrimmed = trimmed[0]
            if (firstTrimmed == '=' || firstTrimmed == '+' || firstTrimmed == '-' || firstTrimmed == '@') {
                return "'$raw"
            }
        }
        return raw
    }

    fun isFormulaInjectionTrigger(raw: String): Boolean {
        if (raw.isEmpty()) return false
        val firstRaw = raw[0]
        if (firstRaw == '\t' || firstRaw == '\r') return true
        val trimmed = raw.trimStart()
        if (trimmed.isEmpty()) return false
        val firstTrimmed = trimmed[0]
        return firstTrimmed == '=' || firstTrimmed == '+' || firstTrimmed == '-' || firstTrimmed == '@'
    }

    /**
     * Sanitizes and truncates a worksheet title to comply with Excel's strict sheet naming rules:
     * - Strips `: \ / ? * [ ]` and control characters
     * - Trims leading/trailing apostrophes and whitespace
     * - Enforces max length of 31 characters
     * - Deduplicates against existing sheet names in the same workbook
     */
    fun sanitizeWorksheetName(rawName: String, usedNamesLower: MutableSet<String>): String {
        val stripped = rawName
            .replace(Regex("[:\\\\/?*\\[\\]\\r\\n\\t]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('\'')
            .ifBlank { "Sheet" }

        var candidate = if (stripped.length > 31) stripped.substring(0, 31).trim() else stripped
        if (candidate.isEmpty()) candidate = "Sheet"

        var suffix = 2
        while (!usedNamesLower.add(candidate.lowercase(Locale.ROOT))) {
            val tag = " ($suffix)"
            val maxBase = (31 - tag.length).coerceAtLeast(1)
            val base = if (stripped.length > maxBase) stripped.substring(0, maxBase).trim() else stripped
            candidate = "$base$tag"
            suffix++
        }
        return candidate
    }

    /**
     * Converts a 0-based column index to Excel column letters (`0 -> A`, `25 -> Z`, `26 -> AA`).
     */
    fun columnIndexToLetters(colIndex: Int): String {
        var n = colIndex
        val sb = StringBuilder()
        while (n >= 0) {
            sb.insert(0, ('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return sb.toString()
    }

    /**
     * Escapes XML special characters and strips invalid XML 1.0 control characters.
     */
    fun escapeXml(input: String): String {
        if (input.isEmpty()) return ""
        val sb = StringBuilder(input.length + 16)
        for (ch in input) {
            val code = ch.code
            val validXmlChar = code == 0x09 || code == 0x0A || code == 0x0D ||
                (code in 0x20..0xD7FF) || (code in 0xE000..0xFFFD)
            if (!validXmlChar) continue
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                '\r' -> sb.append("&#13;")
                '\t' -> sb.append("&#9;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Writes an [ExcelWorkbookSpec] as a valid OOXML `.xlsx` file.
     */
    fun writeWorkbookToFile(spec: ExcelWorkbookSpec, targetFile: File): ExcelWriteReport {
        targetFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
        FileOutputStream(targetFile).use { fos ->
            BufferedOutputStream(fos).use { bos ->
                return writeWorkbookToStream(spec, bos)
            }
        }
    }

    /**
     * Writes an [ExcelWorkbookSpec] as a valid OOXML `.xlsx` stream.
     */
    fun writeWorkbookToStream(spec: ExcelWorkbookSpec, outputStream: OutputStream): ExcelWriteReport {
        val rawSheets = spec.sheets.ifEmpty {
            listOf(
                ExcelSheetSpec(
                    name = "Report",
                    columnWidths = listOf(30.0, 20.0),
                    rows = listOf(
                        ExcelRowSpec(listOf(ExcelCell.Text("No records available", STYLE_TEXT)))
                    )
                )
            )
        }

        val usedSheetNames = mutableSetOf<String>()
        val sanitizedSheets = rawSheets.map { sheet ->
            sheet.copy(name = sanitizeWorksheetName(sheet.name, usedSheetNames))
        }

        var totalRowsWritten = 0
        var totalNumericCells = 0
        var totalDateCells = 0
        var sanitizedFormulaCount = 0

        ZipOutputStream(outputStream).use { zip ->
            // 1. [Content_Types].xml
            zip.putNextEntry(ZipEntry("[Content_Types].xml"))
            zip.write(buildContentTypesXml(sanitizedSheets.size).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 2. _rels/.rels
            zip.putNextEntry(ZipEntry("_rels/.rels"))
            zip.write(buildRootRelsXml().toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 3. docProps/app.xml & docProps/core.xml
            zip.putNextEntry(ZipEntry("docProps/app.xml"))
            zip.write(buildDocPropsAppXml(sanitizedSheets.map { it.name }).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("docProps/core.xml"))
            zip.write(buildDocPropsCoreXml(spec.title, spec.creator).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 4. xl/workbook.xml
            zip.putNextEntry(ZipEntry("xl/workbook.xml"))
            zip.write(buildWorkbookXml(sanitizedSheets.map { it.name }).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 5. xl/_rels/workbook.xml.rels
            zip.putNextEntry(ZipEntry("xl/_rels/workbook.xml.rels"))
            zip.write(buildWorkbookRelsXml(sanitizedSheets.size).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 6. xl/styles.xml
            zip.putNextEntry(ZipEntry("xl/styles.xml"))
            zip.write(buildStylesXml().toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            // 7. xl/worksheets/sheet1.xml .. sheetN.xml
            sanitizedSheets.forEachIndexed { idx, sheet ->
                val sheetNumber = idx + 1
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet$sheetNumber.xml"))
                val (xml, stats) = buildWorksheetXml(sheet)
                totalRowsWritten += stats.rowsWritten
                totalNumericCells += stats.numericCells
                totalDateCells += stats.dateCells
                sanitizedFormulaCount += stats.sanitizedFormulaCells
                zip.write(xml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            zip.finish()
        }

        return ExcelWriteReport(
            sheetNames = sanitizedSheets.map { it.name },
            totalRowsWritten = totalRowsWritten,
            totalNumericCells = totalNumericCells,
            totalDateCells = totalDateCells,
            sanitizedFormulaCells = sanitizedFormulaCount
        )
    }

    private data class SheetWriteStats(
        val rowsWritten: Int,
        val numericCells: Int,
        val dateCells: Int,
        val sanitizedFormulaCells: Int
    )

    private fun buildContentTypesXml(sheetCount: Int): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        append("""<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""")
        append("""<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
        append("""<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>""")
        append("""<Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>""")
        for (i in 1..sheetCount) {
            append("""<Override PartName="/xl/worksheets/sheet$i.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        }
        append("""</Types>""")
    }

    private fun buildRootRelsXml(): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        append("""<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>""")
        append("""<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>""")
        append("""<Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>""")
        append("""</Relationships>""")
    }

    private fun buildDocPropsAppXml(sheetNames: List<String>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">""")
        append("""<Application>AIDHUNT Trac Reporting Engine</Application>""")
        append("""<TitlesOfParts><vt:vector size="${sheetNames.size}" baseType="lpstr">""")
        sheetNames.forEach { name ->
            append("""<vt:lpstr>${escapeXml(name)}</vt:lpstr>""")
        }
        append("""</vt:vector></TitlesOfParts>""")
        append("""</Properties>""")
    }

    private fun buildDocPropsCoreXml(title: String, creator: String): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">""")
        append("""<dc:title>${escapeXml(title)}</dc:title>""")
        append("""<dc:creator>${escapeXml(creator)}</dc:creator>""")
        append("""</cp:coreProperties>""")
    }

    private fun buildWorkbookXml(sheetNames: List<String>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        append("""<sheets>""")
        sheetNames.forEachIndexed { idx, name ->
            val sheetId = idx + 1
            append("""<sheet name="${escapeXml(name)}" sheetId="$sheetId" r:id="rId$sheetId"/>""")
        }
        append("""</sheets>""")
        append("""</workbook>""")
    }

    private fun buildWorkbookRelsXml(sheetCount: Int): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        for (i in 1..sheetCount) {
            append("""<Relationship Id="rId$i" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$i.xml"/>""")
        }
        val stylesId = sheetCount + 1
        append("""<Relationship Id="rId$stylesId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""")
        append("""</Relationships>""")
    }

    private fun buildStylesXml(): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")

        // Custom Number Formats
        append("""<numFmts count="5">""")
        append("""<numFmt numFmtId="$NUMFMT_CURRENCY_INR" formatCode="[&gt;=10000000]&#8377;##\,##\,##\,##0.00;[&gt;=100000]&#8377;##\,##\,##0.00;&#8377;#,##0.00"/>""")
        append("""<numFmt numFmtId="$NUMFMT_DATE_IST" formatCode="dd-mmm-yyyy"/>""")
        append("""<numFmt numFmtId="$NUMFMT_DATETIME_IST" formatCode="dd-mmm-yyyy hh:mm AM/PM"/>""")
        append("""<numFmt numFmtId="$NUMFMT_PERCENT" formatCode="0.0%"/>""")
        append("""<numFmt numFmtId="$NUMFMT_INTEGER" formatCode="#,##0"/>""")
        append("""</numFmts>""")

        // Fonts (0..5)
        append("""<fonts count="6">""")
        // 0: Regular 10pt
        append("""<font><sz val="10"/><color rgb="FF0F172A"/><name val="Calibri"/></font>""")
        // 1: Bold 10pt
        append("""<font><b/><sz val="10"/><color rgb="FF0F172A"/><name val="Calibri"/></font>""")
        // 2: Title Banner Bold 13pt White
        append("""<font><b/><sz val="13"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>""")
        // 3: Table Header Bold 10pt White
        append("""<font><b/><sz val="10"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>""")
        // 4: Section Header Bold 11pt Deep Green
        append("""<font><b/><sz val="11"/><color rgb="FF166534"/><name val="Calibri"/></font>""")
        // 5: Disclosure Warning 10pt Amber
        append("""<font><b/><sz val="10"/><color rgb="FF92400E"/><name val="Calibri"/></font>""")
        append("""</fonts>""")

        // Fills (0..5; 0 and 1 are reserved by OOXML spec)
        append("""<fills count="6">""")
        append("""<fill><patternFill patternType="none"/></fill>""")
        append("""<fill><patternFill patternType="gray125"/></fill>""")
        // 2: Deep Sage Green Banner (#1E4D2B)
        append("""<fill><patternFill patternType="solid"><fgColor rgb="FF1E4D2B"/><bgColor indexed="64"/></patternFill></fill>""")
        // 3: Soft Sage Subtitle (#F3F7F2)
        append("""<fill><patternFill patternType="solid"><fgColor rgb="FFF3F7F2"/><bgColor indexed="64"/></patternFill></fill>""")
        // 4: Section Header Mint (#E2EFE0)
        append("""<fill><patternFill patternType="solid"><fgColor rgb="FFE2EFE0"/><bgColor indexed="64"/></patternFill></fill>""")
        // 5: Warning Amber Fill (#FEF3C7)
        append("""<fill><patternFill patternType="solid"><fgColor rgb="FFFEF3C7"/><bgColor indexed="64"/></patternFill></fill>""")
        append("""</fills>""")

        // Borders (0..2)
        append("""<borders count="3">""")
        append("""<border><left/><right/><top/><bottom/><diagonal/></border>""")
        // 1: Thin cell grid border
        append("""<border><left style="thin"><color rgb="FFCBD5E1"/></left><right style="thin"><color rgb="FFCBD5E1"/></right><top style="thin"><color rgb="FFCBD5E1"/></top><bottom style="thin"><color rgb="FFCBD5E1"/></bottom><diagonal/></border>""")
        // 2: Totals / Header emphasized border
        append("""<border><left style="thin"><color rgb="FF94A3B8"/></left><right style="thin"><color rgb="FF94A3B8"/></right><top style="medium"><color rgb="FF1E4D2B"/></top><bottom style="double"><color rgb="FF1E4D2B"/></bottom><diagonal/></border>""")
        append("""</borders>""")

        append("""<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""")

        // CellXfs (0..15)
        append("""<cellXfs count="16">""")
        // 0: STYLE_DEFAULT
        append("""<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>""")
        // 1: STYLE_TITLE_BANNER
        append("""<xf numFmtId="0" fontId="2" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>""")
        // 2: STYLE_SUBTITLE_META
        append("""<xf numFmtId="0" fontId="0" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>""")
        // 3: STYLE_SECTION_HEADER
        append("""<xf numFmtId="0" fontId="4" fillId="4" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>""")
        // 4: STYLE_TABLE_HEADER
        append("""<xf numFmtId="0" fontId="3" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>""")
        // 5: STYLE_TEXT
        append("""<xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyFont="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>""")
        // 6: STYLE_TEXT_BOLD
        append("""<xf numFmtId="0" fontId="1" fillId="3" borderId="2" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>""")
        // 7: STYLE_CURRENCY
        append("""<xf numFmtId="$NUMFMT_CURRENCY_INR" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>""")
        // 8: STYLE_CURRENCY_BOLD
        append("""<xf numFmtId="$NUMFMT_CURRENCY_INR" fontId="1" fillId="3" borderId="2" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>""")
        // 9: STYLE_DATE
        append("""<xf numFmtId="$NUMFMT_DATE_IST" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>""")
        // 10: STYLE_DATETIME
        append("""<xf numFmtId="$NUMFMT_DATETIME_IST" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>""")
        // 11: STYLE_INTEGER
        append("""<xf numFmtId="$NUMFMT_INTEGER" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>""")
        // 12: STYLE_INTEGER_BOLD
        append("""<xf numFmtId="$NUMFMT_INTEGER" fontId="1" fillId="3" borderId="2" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>""")
        // 13: STYLE_PERCENT
        append("""<xf numFmtId="$NUMFMT_PERCENT" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>""")
        // 14: STYLE_PERCENT_BOLD
        append("""<xf numFmtId="$NUMFMT_PERCENT" fontId="1" fillId="3" borderId="2" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>""")
        // 15: STYLE_DISCLOSURE_WARNING
        append("""<xf numFmtId="0" fontId="5" fillId="5" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>""")
        append("""</cellXfs>""")

        append("""<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>""")
        append("""</styleSheet>""")
    }

    private fun buildWorksheetXml(sheet: ExcelSheetSpec): Pair<String, SheetWriteStats> {
        var numericCount = 0
        var dateCount = 0
        var sanitizedCount = 0

        val maxCols = maxOf(
            sheet.columnWidths.size,
            sheet.rows.maxOfOrNull { it.cells.size } ?: 1,
            1
        )

        val sb = StringBuilder(4096)
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")

        // Frozen header pane if configured
        if (sheet.freezeTopRows > 0) {
            val topLeft = "A${sheet.freezeTopRows + 1}"
            sb.append("""<sheetViews><sheetView workbookViewId="0"><pane ySplit="${sheet.freezeTopRows}" topLeftCell="$topLeft" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
        } else {
            sb.append("""<sheetViews><sheetView workbookViewId="0"/></sheetViews>""")
        }

        sb.append("""<sheetFormatPr defaultRowHeight="18.0"/>""")

        // Column widths
        sb.append("""<cols>""")
        for (colIdx in 0 until maxCols) {
            val width = sheet.columnWidths.getOrElse(colIdx) { 18.0 }.coerceIn(6.0, 80.0)
            val colNum = colIdx + 1
            sb.append("""<col min="$colNum" max="$colNum" width="$width" customWidth="1"/>""")
        }
        sb.append("""</cols>""")

        // SheetData
        sb.append("""<sheetData>""")
        sheet.rows.forEachIndexed { rIdx, row ->
            val rowNum = rIdx + 1
            val htAttr = row.heightPoints?.let { """ ht="$it" customHeight="1"""" } ?: ""
            sb.append("""<row r="$rowNum"$htAttr>""")
            row.cells.forEachIndexed { cIdx, cell ->
                val cellRef = "${columnIndexToLetters(cIdx)}$rowNum"
                when (cell) {
                    is ExcelCell.Empty -> {
                        if (cell.styleIndex != STYLE_DEFAULT) {
                            sb.append("""<c r="$cellRef" s="${cell.styleIndex}"/>""")
                        }
                    }
                    is ExcelCell.Text -> {
                        val wasTrigger = isFormulaInjectionTrigger(cell.value)
                        val safeText = sanitizeFormulaInjection(cell.value)
                        if (wasTrigger) sanitizedCount++
                        sb.append("""<c r="$cellRef" s="${cell.styleIndex}" t="inlineStr"><is><t xml:space="preserve">${escapeXml(safeText)}</t></is></c>""")
                    }
                    is ExcelCell.CurrencyInr -> {
                        numericCount++
                        val style = if (cell.bold) STYLE_CURRENCY_BOLD else STYLE_CURRENCY
                        val bd = roundToPaisa(cell.amount)
                        sb.append("""<c r="$cellRef" s="$style" t="n"><v>${bd.toPlainString()}</v></c>""")
                    }
                    is ExcelCell.CashStatus -> {
                        when (val st = cell.status) {
                            is CashBalanceStatus.Verified -> {
                                numericCount++
                                val style = if (cell.bold) STYLE_CURRENCY_BOLD else STYLE_CURRENCY
                                val bd = roundToPaisa(st.amount)
                                sb.append("""<c r="$cellRef" s="$style" t="n"><v>${bd.toPlainString()}</v></c>""")
                            }
                            is CashBalanceStatus.Recorded -> {
                                numericCount++
                                val style = if (cell.bold) STYLE_CURRENCY_BOLD else STYLE_CURRENCY
                                val bd = roundToPaisa(st.amount)
                                sb.append("""<c r="$cellRef" s="$style" t="n"><v>${bd.toPlainString()}</v></c>""")
                            }
                            is CashBalanceStatus.Unverified -> {
                                val text = st.plainDisplayText(cell.isTamil, { "₹$it" }, isClosing = cell.isClosing)
                                val safeText = sanitizeFormulaInjection(text)
                                sb.append("""<c r="$cellRef" s="$STYLE_DISCLOSURE_WARNING" t="inlineStr"><is><t xml:space="preserve">${escapeXml(safeText)}</t></is></c>""")
                            }
                        }
                    }
                    is ExcelCell.IstDate -> {
                        if (cell.epochMillis > 0L) {
                            numericCount++
                            dateCount++
                            val serial = epochMillisToIstExcelSerial(cell.epochMillis)
                            sb.append("""<c r="$cellRef" s="$STYLE_DATE" t="n"><v>$serial</v></c>""")
                        } else {
                            val fallback = sanitizeFormulaInjection(cell.unverifiedLabel)
                            sb.append("""<c r="$cellRef" s="$STYLE_DISCLOSURE_WARNING" t="inlineStr"><is><t xml:space="preserve">${escapeXml(fallback)}</t></is></c>""")
                        }
                    }
                    is ExcelCell.IstDateTime -> {
                        if (cell.epochMillis > 0L) {
                            numericCount++
                            dateCount++
                            val serial = epochMillisToIstExcelSerial(cell.epochMillis)
                            sb.append("""<c r="$cellRef" s="$STYLE_DATETIME" t="n"><v>$serial</v></c>""")
                        } else {
                            val fallback = sanitizeFormulaInjection(cell.unverifiedLabel)
                            sb.append("""<c r="$cellRef" s="$STYLE_DISCLOSURE_WARNING" t="inlineStr"><is><t xml:space="preserve">${escapeXml(fallback)}</t></is></c>""")
                        }
                    }
                    is ExcelCell.IntegerNum -> {
                        numericCount++
                        val style = if (cell.bold) STYLE_INTEGER_BOLD else STYLE_INTEGER
                        sb.append("""<c r="$cellRef" s="$style" t="n"><v>${cell.value}</v></c>""")
                    }
                    is ExcelCell.DecimalNum -> {
                        numericCount++
                        val style = if (cell.bold) STYLE_CURRENCY_BOLD else STYLE_CURRENCY
                        val bd = roundToPaisa(cell.value)
                        sb.append("""<c r="$cellRef" s="$style" t="n"><v>${bd.toPlainString()}</v></c>""")
                    }
                    is ExcelCell.Percentage -> {
                        numericCount++
                        val style = if (cell.bold) STYLE_PERCENT_BOLD else STYLE_PERCENT
                        val fraction = BigDecimal.valueOf(cell.percentValue / 100.0).setScale(4, RoundingMode.HALF_UP)
                        sb.append("""<c r="$cellRef" s="$style" t="n"><v>${fraction.toPlainString()}</v></c>""")
                    }
                }
            }
            sb.append("""</row>""")
        }
        sb.append("""</sheetData>""")

        // AutoFilter if requested on a valid row range
        if (sheet.autoFilterHeaderRow != null && sheet.autoFilterHeaderRow >= 1 && sheet.rows.size >= sheet.autoFilterHeaderRow) {
            val headerRowIdx = sheet.autoFilterHeaderRow
            val lastRowIdx = sheet.autoFilterLastRow?.coerceAtMost(sheet.rows.size) ?: sheet.rows.size
            val colCount = sheet.rows.getOrNull(headerRowIdx - 1)?.cells?.size?.coerceAtLeast(1) ?: maxCols
            val lastColLetters = columnIndexToLetters(colCount - 1)
            if (lastRowIdx >= headerRowIdx) {
                sb.append("""<autoFilter ref="A$headerRowIdx:$lastColLetters$lastRowIdx"/>""")
            }
        }

        sb.append("""</worksheet>""")
        return sb.toString() to SheetWriteStats(
            rowsWritten = sheet.rows.size,
            numericCells = numericCount,
            dateCells = dateCount,
            sanitizedFormulaCells = sanitizedCount
        )
    }

    // =========================================================================
    // INDEPENDENT OOXML (.XLSX) WORKBOOK READER / INSPECTOR FOR VERIFICATION
    // =========================================================================

    /**
     * Independently opens and parses a `.xlsx` ZIP package from disk, validating its OOXML structure,
     * relationships, styles, number formats, worksheet names, frozen panes, autoFilters, and every
     * cell's data type (`t="n"` vs `t="inlineStr"`), style index, and exact numeric/text value.
     */
    fun readWorkbook(file: File): ParsedXlsxWorkbook {
        require(file.exists() && file.length() > 0L) { "Excel file does not exist or is empty: ${file.absolutePath}" }
        ZipFile(file).use { zip ->
            val entryNames = zip.entries().asSequence().map { it.name }.toSet()
            require("[Content_Types].xml" in entryNames) { "Missing [Content_Types].xml in .xlsx package" }
            require("_rels/.rels" in entryNames) { "Missing _rels/.rels in .xlsx package" }
            require("xl/workbook.xml" in entryNames) { "Missing xl/workbook.xml in .xlsx package" }
            require("xl/_rels/workbook.xml.rels" in entryNames) { "Missing xl/_rels/workbook.xml.rels in .xlsx package" }
            require("xl/styles.xml" in entryNames) { "Missing xl/styles.xml in .xlsx package" }

            val dbf = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
            }

            fun parseXmlEntry(entryPath: String): org.w3c.dom.Document {
                val entry = zip.getEntry(entryPath)
                    ?: error("Required OOXML entry '$entryPath' not found in ${file.name}")
                zip.getInputStream(entry).use { input ->
                    return dbf.newDocumentBuilder().parse(input)
                }
            }

            // 1. Parse xl/styles.xml
            val stylesDoc = parseXmlEntry("xl/styles.xml")
            val numFormats = mutableMapOf<Int, String>()
            val numFmtNodes = stylesDoc.getElementsByTagName("numFmt")
            for (i in 0 until numFmtNodes.length) {
                val el = numFmtNodes.item(i) as? Element ?: continue
                val id = el.getAttribute("numFmtId").toIntOrNull() ?: continue
                val code = el.getAttribute("formatCode")
                numFormats[id] = code
            }

            val cellStyleNumFmtIds = mutableListOf<Int>()
            val cellXfsNodes = stylesDoc.getElementsByTagName("cellXfs")
            if (cellXfsNodes.length > 0) {
                val cellXfsEl = cellXfsNodes.item(0) as Element
                val xfNodes = cellXfsEl.getElementsByTagName("xf")
                for (i in 0 until xfNodes.length) {
                    val xfEl = xfNodes.item(i) as? Element ?: continue
                    val fmtId = xfEl.getAttribute("numFmtId").toIntOrNull() ?: 0
                    cellStyleNumFmtIds.add(fmtId)
                }
            }

            // 2. Parse xl/_rels/workbook.xml.rels
            val relsDoc = parseXmlEntry("xl/_rels/workbook.xml.rels")
            val relTargetsById = mutableMapOf<String, String>()
            val relNodes = relsDoc.getElementsByTagName("Relationship")
            for (i in 0 until relNodes.length) {
                val el = relNodes.item(i) as? Element ?: continue
                relTargetsById[el.getAttribute("Id")] = el.getAttribute("Target")
            }

            // 3. Parse xl/workbook.xml
            val workbookDoc = parseXmlEntry("xl/workbook.xml")
            val sheetNodes = workbookDoc.getElementsByTagName("sheet")
            val parsedSheets = mutableListOf<ParsedXlsxSheet>()

            for (i in 0 until sheetNodes.length) {
                val sheetEl = sheetNodes.item(i) as? Element ?: continue
                val sheetName = sheetEl.getAttribute("name")
                val sheetId = sheetEl.getAttribute("sheetId").toIntOrNull() ?: (i + 1)
                val rId = sheetEl.getAttribute("r:id").ifBlank { sheetEl.getAttribute("id") }
                val targetRel = relTargetsById[rId] ?: "worksheets/sheet${i + 1}.xml"
                val entryPath = if (targetRel.startsWith("xl/")) targetRel else "xl/${targetRel.removePrefix("/")}"

                val sheetDoc = parseXmlEntry(entryPath)

                // Frozen rows
                var frozenRows = 0
                val paneNodes = sheetDoc.getElementsByTagName("pane")
                if (paneNodes.length > 0) {
                    val paneEl = paneNodes.item(0) as Element
                    if (paneEl.getAttribute("state") == "frozen") {
                        frozenRows = paneEl.getAttribute("ySplit").toIntOrNull() ?: 0
                    }
                }

                // AutoFilter
                var autoFilterRef: String? = null
                val afNodes = sheetDoc.getElementsByTagName("autoFilter")
                if (afNodes.length > 0) {
                    autoFilterRef = (afNodes.item(0) as Element).getAttribute("ref").takeIf { it.isNotBlank() }
                }

                // Column widths
                val colWidths = mutableListOf<Double>()
                val colNodes = sheetDoc.getElementsByTagName("col")
                for (c in 0 until colNodes.length) {
                    val colEl = colNodes.item(c) as? Element ?: continue
                    val w = colEl.getAttribute("width").toDoubleOrNull() ?: 0.0
                    colWidths.add(w)
                }

                // Rows & Cells
                val parsedRows = mutableListOf<ParsedXlsxRow>()
                val rowNodes = sheetDoc.getElementsByTagName("row")
                for (r in 0 until rowNodes.length) {
                    val rowEl = rowNodes.item(r) as? Element ?: continue
                    val rowNumber = rowEl.getAttribute("r").toIntOrNull() ?: (r + 1)
                    val cellNodes = rowEl.getElementsByTagName("c")
                    val parsedCells = mutableListOf<ParsedXlsxCell>()
                    for (c in 0 until cellNodes.length) {
                        val cellEl = cellNodes.item(c) as? Element ?: continue
                        val ref = cellEl.getAttribute("r")
                        val cellType = cellEl.getAttribute("t").ifBlank { "n" }
                        val styleIdx = cellEl.getAttribute("s").toIntOrNull() ?: 0
                        val numFmtId = cellStyleNumFmtIds.getOrElse(styleIdx) { 0 }

                        val valueText = when (cellType) {
                            "inlineStr" -> {
                                val tNodes = cellEl.getElementsByTagName("t")
                                if (tNodes.length > 0) tNodes.item(0).textContent.orEmpty() else ""
                            }
                            else -> {
                                val vNodes = cellEl.getElementsByTagName("v")
                                if (vNodes.length > 0) vNodes.item(0).textContent.orEmpty() else ""
                            }
                        }
                        val numericVal = if (cellType == "n") valueText.toDoubleOrNull() else null
                        parsedCells.add(
                            ParsedXlsxCell(
                                ref = ref,
                                rowNumber = rowNumber,
                                colIndex = c,
                                cellType = cellType,
                                styleIndex = styleIdx,
                                numFmtId = numFmtId,
                                rawValue = valueText,
                                numericValue = numericVal,
                                textValue = valueText
                            )
                        )
                    }
                    parsedRows.add(ParsedXlsxRow(rowNumber = rowNumber, cells = parsedCells))
                }

                parsedSheets.add(
                    ParsedXlsxSheet(
                        name = sheetName,
                        sheetId = sheetId,
                        rId = rId,
                        entryPath = entryPath,
                        columnWidths = colWidths,
                        frozenRowCount = frozenRows,
                        autoFilterRef = autoFilterRef,
                        rows = parsedRows
                    )
                )
            }

            return ParsedXlsxWorkbook(
                fileSize = file.length(),
                entryNames = entryNames,
                numberFormats = numFormats,
                cellStyleNumFmtIds = cellStyleNumFmtIds,
                sheets = parsedSheets
            )
        }
    }
}

data class ExcelWorkbookSpec(
    val title: String,
    val creator: String = "AIDHUNT Trac Reporting Engine",
    val sheets: List<ExcelSheetSpec>
)

data class ExcelSheetSpec(
    val name: String,
    val columnWidths: List<Double>,
    val rows: List<ExcelRowSpec>,
    val freezeTopRows: Int = 0,
    val autoFilterHeaderRow: Int? = null,
    val autoFilterLastRow: Int? = null
)

data class ExcelRowSpec(
    val cells: List<ExcelCell>,
    val heightPoints: Double? = null
)

sealed class ExcelCell {
    data class Empty(val styleIndex: Int = ExcelWorkbookEngine.STYLE_DEFAULT) : ExcelCell()
    data class Text(
        val value: String,
        val styleIndex: Int = ExcelWorkbookEngine.STYLE_TEXT
    ) : ExcelCell()
    data class CurrencyInr(
        val amount: Double,
        val bold: Boolean = false
    ) : ExcelCell()
    data class CashStatus(
        val status: CashBalanceStatus,
        val bold: Boolean = true,
        val isTamil: Boolean = false,
        val isClosing: Boolean = false
    ) : ExcelCell()
    data class IstDate(
        val epochMillis: Long,
        val unverifiedLabel: String = "Unverified / No Recorded Date"
    ) : ExcelCell()
    data class IstDateTime(
        val epochMillis: Long,
        val unverifiedLabel: String = "Unverified / No Recorded Date"
    ) : ExcelCell()
    data class IntegerNum(
        val value: Long,
        val bold: Boolean = false
    ) : ExcelCell()
    data class DecimalNum(
        val value: Double,
        val bold: Boolean = false
    ) : ExcelCell()
    data class Percentage(
        val percentValue: Double,
        val bold: Boolean = false
    ) : ExcelCell()
}

data class ExcelWriteReport(
    val sheetNames: List<String>,
    val totalRowsWritten: Int,
    val totalNumericCells: Int,
    val totalDateCells: Int,
    val sanitizedFormulaCells: Int
)

data class ParsedXlsxWorkbook(
    val fileSize: Long,
    val entryNames: Set<String>,
    val numberFormats: Map<Int, String>,
    val cellStyleNumFmtIds: List<Int>,
    val sheets: List<ParsedXlsxSheet>
) {
    fun sheetByName(name: String): ParsedXlsxSheet? =
        sheets.firstOrNull { it.name.equals(name, ignoreCase = true) }

    fun allTextValues(): List<String> =
        sheets.flatMap { s -> s.rows.flatMap { r -> r.cells.map { it.textValue } } }
}

data class ParsedXlsxSheet(
    val name: String,
    val sheetId: Int,
    val rId: String,
    val entryPath: String,
    val columnWidths: List<Double>,
    val frozenRowCount: Int,
    val autoFilterRef: String?,
    val rows: List<ParsedXlsxRow>
) {
    fun allCells(): List<ParsedXlsxCell> = rows.flatMap { it.cells }

    fun allTextValues(): List<String> = allCells().map { it.textValue }
}

data class ParsedXlsxRow(
    val rowNumber: Int,
    val cells: List<ParsedXlsxCell>
)

data class ParsedXlsxCell(
    val ref: String,
    val rowNumber: Int,
    val colIndex: Int,
    val cellType: String,
    val styleIndex: Int,
    val numFmtId: Int,
    val rawValue: String,
    val numericValue: Double?,
    val textValue: String
) {
    val isNumeric: Boolean get() = cellType == "n" && numericValue != null
    val isCurrencyStyle: Boolean get() = numFmtId == ExcelWorkbookEngine.NUMFMT_CURRENCY_INR
    val isDateStyle: Boolean get() = numFmtId == ExcelWorkbookEngine.NUMFMT_DATE_IST || numFmtId == ExcelWorkbookEngine.NUMFMT_DATETIME_IST
}
