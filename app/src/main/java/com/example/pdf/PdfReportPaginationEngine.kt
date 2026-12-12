package com.example.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument

enum class PdfColumnAlign { LEFT, CENTER, RIGHT }

data class PdfColumnSpec(
    val title: String,
    val widthFraction: Float,
    val align: PdfColumnAlign = PdfColumnAlign.LEFT,
    val bold: Boolean = false,
    val textColor: Int = Color.rgb(30, 41, 59)
)

data class PdfTableCell(
    val text: String,
    val textColor: Int? = null,
    val bold: Boolean? = null
)

data class PdfTableRow(
    val cells: List<PdfTableCell>,
    val isTotalsRow: Boolean = false,
    val backgroundColor: Int? = null
)

data class PdfKeyValueMetric(
    val label: String,
    val value: String,
    val valueColor: Int = Color.rgb(15, 23, 42),
    val bold: Boolean = false
)

sealed interface PdfSectionBlock {
    data class SummaryBox(
        val title: String,
        val metrics: List<PdfKeyValueMetric>,
        val backgroundColor: Int = Color.rgb(243, 247, 242),
        val borderColor: Int = Color.rgb(202, 216, 201),
        val titleColor: Int = Color.rgb(20, 83, 45)
    ) : PdfSectionBlock

    data class DisclosureBox(
        val title: String,
        val lines: List<String>,
        val isWarning: Boolean = true
    ) : PdfSectionBlock

    data class TableSection(
        val sectionTitle: String,
        val subtitle: String = "",
        val columns: List<PdfColumnSpec>,
        val rows: List<PdfTableRow>,
        val emptyStateMessage: String = "No matching confirmed records for the selected filters."
    ) : PdfSectionBlock
}

data class PdfReportSpec(
    val businessName: String,
    val businessContactLine: String = "",
    val reportTitle: String,
    val periodLabel: String,
    val generatedAtIstLabel: String,
    val appliedFiltersLabel: String,
    val recordCountSummary: String,
    val isTamil: Boolean = false,
    val isLandscape: Boolean = false,
    val blocks: List<PdfSectionBlock>,
    val footerNote: String = "Generated via AIDHUNT Trac • Confirmed Financial Projection"
)

data class PdfRenderedPage(
    val pageNumber: Int,
    val totalPages: Int,
    val rowTexts: List<String>,
    val allDrawnTexts: List<String>
)

data class PdfRenderReport(
    val pageCount: Int,
    val totalTableRowsRendered: Int,
    val pages: List<PdfRenderedPage>,
    val hadColumnOverlap: Boolean = false,
    val hadVerticalClipping: Boolean = false
)

/**
 * Shared multi-page PDF pagination & rendering engine for AIDHUNT Trac Phase 3.
 *
 * Guarantees:
 * - Zero row limits: paginates arbitrarily large datasets (99 customers, 500+ transactions, etc.)
 *   across as many A4 pages as needed.
 * - Repeated table headers on every page continuation.
 * - Pre-computed two-pass layout so every page footer displays exact "Page X of Y".
 * - Text wrapping within column boundaries (supports English, Tamil Unicode, multiline notes, and large INR amounts)
 *   with zero horizontal column overlap and zero vertical row clipping.
 */
object PdfReportPaginationEngine {

    private const val A4_PORTRAIT_W = 595
    private const val A4_PORTRAIT_H = 842
    private const val MARGIN_X = 28f
    private const val FOOTER_RESERVE_H = 44f
    private const val FIRST_PAGE_HEADER_H = 104f
    private const val CONTINUATION_HEADER_H = 54f
    private const val TABLE_HEADER_H = 22f
    private const val CELL_PAD_X = 4f
    private const val CELL_PAD_Y = 4f
    private const val LINE_HEIGHT = 11f

    private sealed interface PageDrawOp {
        val height: Float

        data class SummaryCardOp(
            val block: PdfSectionBlock.SummaryBox,
            val pairs: List<Pair<PdfKeyValueMetric, PdfKeyValueMetric?>>,
            override val height: Float
        ) : PageDrawOp

        data class DisclosureOp(
            val title: String,
            val wrappedLines: List<String>,
            val isWarning: Boolean,
            override val height: Float
        ) : PageDrawOp

        data class TableTitleOp(
            val title: String,
            val subtitle: String,
            val isContinuation: Boolean,
            override val height: Float
        ) : PageDrawOp

        data class TableHeaderOp(
            val columns: List<PdfColumnSpec>,
            val colWidths: List<Float>,
            override val height: Float = TABLE_HEADER_H
        ) : PageDrawOp

        data class TableRowOp(
            val rowIndex: Int,
            val columns: List<PdfColumnSpec>,
            val colWidths: List<Float>,
            val row: PdfTableRow,
            val wrappedCells: List<List<String>>,
            override val height: Float
        ) : PageDrawOp

        data class EmptyTableOp(
            val messageLines: List<String>,
            override val height: Float
        ) : PageDrawOp
    }

    fun renderToDocument(
        spec: PdfReportSpec,
        document: PdfDocument,
        previewBitmapsOut: MutableList<Bitmap>? = null
    ): PdfRenderReport {
        val pageW = if (spec.isLandscape) A4_PORTRAIT_H else A4_PORTRAIT_W
        val pageH = if (spec.isLandscape) A4_PORTRAIT_W else A4_PORTRAIT_H
        val contentW = pageW - MARGIN_X * 2f

        val measurePaint = Paint().apply {
            isAntiAlias = true
            textSize = 8.2f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val boldMeasurePaint = Paint(measurePaint).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        // Pass 1: Build atomic draw operations and pack them into pages
        val pagesOps = mutableListOf<MutableList<PageDrawOp>>()
        var currentOps = mutableListOf<PageDrawOp>()
        var currentPageIndex = 0
        var yCursor = FIRST_PAGE_HEADER_H + 10f
        val maxContentY = pageH - FOOTER_RESERVE_H

        fun startNewPage() {
            pagesOps.add(currentOps)
            currentOps = mutableListOf()
            currentPageIndex++
            yCursor = CONTINUATION_HEADER_H + 10f
        }

        fun ensureSpace(requiredH: Float, onPageBreak: (() -> Unit)? = null) {
            if (yCursor + requiredH > maxContentY && currentOps.isNotEmpty()) {
                startNewPage()
                onPageBreak?.invoke()
            }
        }

        for (block in spec.blocks) {
            when (block) {
                is PdfSectionBlock.SummaryBox -> {
                    val pairs = block.metrics.chunked(2).map { chunk ->
                        chunk[0] to chunk.getOrNull(1)
                    }
                    val boxH = 24f + pairs.size * 15f + 8f
                    ensureSpace(boxH + 8f)
                    currentOps.add(PageDrawOp.SummaryCardOp(block, pairs, boxH + 8f))
                    yCursor += boxH + 8f
                }

                is PdfSectionBlock.DisclosureBox -> {
                    if (block.lines.isNotEmpty()) {
                        val wrapped = block.lines.flatMap { line ->
                            wrapText("• $line", contentW - 20f, measurePaint)
                        }
                        val boxH = 22f + wrapped.size * 11.5f + 8f
                        ensureSpace(boxH + 8f)
                        currentOps.add(PageDrawOp.DisclosureOp(block.title, wrapped, block.isWarning, boxH + 8f))
                        yCursor += boxH + 8f
                    }
                }

                is PdfSectionBlock.TableSection -> {
                    val totalFraction = block.columns.sumOf { it.widthFraction.toDouble() }.toFloat().coerceAtLeast(0.01f)
                    val colWidths = block.columns.map { (it.widthFraction / totalFraction) * contentW }
                    val titleH = if (block.subtitle.isNotBlank()) 28f else 18f

                    if (block.rows.isEmpty()) {
                        val msgLines = wrapText(block.emptyStateMessage, contentW - 24f, measurePaint)
                        val emptyH = 26f + msgLines.size * 12f
                        ensureSpace(titleH + TABLE_HEADER_H + emptyH + 10f)
                        currentOps.add(PageDrawOp.TableTitleOp(block.sectionTitle, block.subtitle, false, titleH))
                        yCursor += titleH
                        currentOps.add(PageDrawOp.TableHeaderOp(block.columns, colWidths))
                        yCursor += TABLE_HEADER_H
                        currentOps.add(PageDrawOp.EmptyTableOp(msgLines, emptyH + 10f))
                        yCursor += emptyH + 10f
                    } else {
                        // Pre-measure first row so we don't orphan a table header at the bottom of a page
                        val firstWrapped = wrapRowCells(block.rows.first(), block.columns, colWidths, measurePaint, boldMeasurePaint)
                        val firstRowH = computeRowHeight(firstWrapped)
                        ensureSpace(titleH + TABLE_HEADER_H + firstRowH)

                        currentOps.add(PageDrawOp.TableTitleOp(block.sectionTitle, block.subtitle, false, titleH))
                        yCursor += titleH
                        currentOps.add(PageDrawOp.TableHeaderOp(block.columns, colWidths))
                        yCursor += TABLE_HEADER_H

                        block.rows.forEachIndexed { rowIdx, row ->
                            val wrappedCells = if (rowIdx == 0) firstWrapped else {
                                wrapRowCells(row, block.columns, colWidths, measurePaint, boldMeasurePaint)
                            }
                            val rowH = computeRowHeight(wrappedCells)
                            if (yCursor + rowH > maxContentY && currentOps.isNotEmpty()) {
                                startNewPage()
                                val contTitleH = 18f
                                currentOps.add(PageDrawOp.TableTitleOp(block.sectionTitle, "", true, contTitleH))
                                yCursor += contTitleH
                                currentOps.add(PageDrawOp.TableHeaderOp(block.columns, colWidths))
                                yCursor += TABLE_HEADER_H
                            }
                            currentOps.add(
                                PageDrawOp.TableRowOp(
                                    rowIndex = rowIdx,
                                    columns = block.columns,
                                    colWidths = colWidths,
                                    row = row,
                                    wrappedCells = wrappedCells,
                                    height = rowH
                                )
                            )
                            yCursor += rowH
                        }
                        yCursor += 8f
                    }
                }
            }
        }

        if (currentOps.isNotEmpty() || pagesOps.isEmpty()) {
            pagesOps.add(currentOps)
        }

        val totalPages = pagesOps.size
        val renderedPages = mutableListOf<PdfRenderedPage>()
        var totalRowsRendered = 0
        var anyOverlap = false
        var anyClipping = false

        val scratchCanvas by lazy {
            Canvas(Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888))
        }

        // Pass 2: Render every page with exact "Page X of Y"
        pagesOps.forEachIndexed { pageIndex, ops ->
            val pageNumber = pageIndex + 1
            val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageNumber).create()
            val page = runCatching { document.startPage(pageInfo) }.getOrNull()
            val pdfCanvas = page?.canvas

            val previewBitmap = if (previewBitmapsOut != null) {
                Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                }
            } else null
            val bitmapCanvas = previewBitmap?.let { Canvas(it) }

            val rowTextsOnPage = mutableListOf<String>()
            val allTextsOnPage = mutableListOf<String>()

            fun drawOnBoth(blockDraw: (Canvas) -> Unit) {
                if (pdfCanvas != null) {
                    blockDraw(pdfCanvas)
                }
                if (bitmapCanvas != null) {
                    blockDraw(bitmapCanvas)
                } else if (pdfCanvas == null) {
                    blockDraw(scratchCanvas)
                }
            }

            // Draw page banner header
            drawPageHeader(
                spec = spec,
                pageNumber = pageNumber,
                totalPages = totalPages,
                pageW = pageW.toFloat(),
                allTextsOut = allTextsOnPage,
                drawOnBoth = ::drawOnBoth
            )

            var y = if (pageNumber == 1) FIRST_PAGE_HEADER_H + 10f else CONTINUATION_HEADER_H + 10f

            for (op in ops) {
                if (y + op.height > pageH - FOOTER_RESERVE_H + 2f) {
                    anyClipping = true
                }
                when (op) {
                    is PageDrawOp.SummaryCardOp -> {
                        drawSummaryCard(op, MARGIN_X, y, contentW, allTextsOnPage, ::drawOnBoth)
                        y += op.height
                    }
                    is PageDrawOp.DisclosureOp -> {
                        drawDisclosureCard(op, MARGIN_X, y, contentW, allTextsOnPage, ::drawOnBoth)
                        y += op.height
                    }
                    is PageDrawOp.TableTitleOp -> {
                        drawTableTitle(op, spec.isTamil, MARGIN_X, y, allTextsOnPage, ::drawOnBoth)
                        y += op.height
                    }
                    is PageDrawOp.TableHeaderOp -> {
                        drawTableHeader(op, MARGIN_X, y, contentW, allTextsOnPage, ::drawOnBoth)
                        y += op.height
                    }
                    is PageDrawOp.TableRowOp -> {
                        val overlap = drawTableRow(op, MARGIN_X, y, contentW, rowTextsOnPage, allTextsOnPage, ::drawOnBoth)
                        if (overlap) anyOverlap = true
                        totalRowsRendered++
                        y += op.height
                    }
                    is PageDrawOp.EmptyTableOp -> {
                        drawEmptyTable(op, MARGIN_X, y, contentW, allTextsOnPage, ::drawOnBoth)
                        y += op.height
                    }
                }
            }

            // Draw footer with Page X of Y
            drawPageFooter(
                spec = spec,
                pageNumber = pageNumber,
                totalPages = totalPages,
                pageW = pageW.toFloat(),
                pageH = pageH.toFloat(),
                allTextsOut = allTextsOnPage,
                drawOnBoth = ::drawOnBoth
            )

            if (page != null) {
                runCatching { document.finishPage(page) }
            }
            previewBitmap?.let { previewBitmapsOut?.add(it) }

            renderedPages.add(
                PdfRenderedPage(
                    pageNumber = pageNumber,
                    totalPages = totalPages,
                    rowTexts = rowTextsOnPage,
                    allDrawnTexts = allTextsOnPage
                )
            )
        }

        return PdfRenderReport(
            pageCount = totalPages,
            totalTableRowsRendered = totalRowsRendered,
            pages = renderedPages,
            hadColumnOverlap = anyOverlap,
            hadVerticalClipping = anyClipping
        )
    }

    private fun wrapRowCells(
        row: PdfTableRow,
        columns: List<PdfColumnSpec>,
        colWidths: List<Float>,
        normalPaint: Paint,
        boldPaint: Paint
    ): List<List<String>> {
        return columns.indices.map { colIdx ->
            val cell = row.cells.getOrNull(colIdx) ?: PdfTableCell("")
            val spec = columns[colIdx]
            val isBold = cell.bold ?: (row.isTotalsRow || spec.bold)
            val paint = if (isBold) boldPaint else normalPaint
            val maxTextW = (colWidths[colIdx] - CELL_PAD_X * 2f).coerceAtLeast(16f)
            wrapText(cell.text, maxTextW, paint)
        }
    }

    private fun computeRowHeight(wrappedCells: List<List<String>>): Float {
        val maxLines = wrappedCells.maxOfOrNull { it.size.coerceAtLeast(1) } ?: 1
        return (CELL_PAD_Y * 2f + maxLines * LINE_HEIGHT).coerceAtLeast(19f)
    }

    internal fun wrapText(text: String, maxWidth: Float, paint: Paint): List<String> {
        val cleaned = text.replace("\r\n", "\n").replace('\r', '\n')
        if (cleaned.isEmpty()) return listOf("")
        val paragraphs = cleaned.split('\n')
        val lines = mutableListOf<String>()
        for (para in paragraphs) {
            val trimmed = para.trim()
            if (trimmed.isEmpty()) {
                lines.add("")
                continue
            }
            if (paint.measureText(trimmed) <= maxWidth) {
                lines.add(trimmed)
                continue
            }
            val words = trimmed.split(Regex("\\s+"))
            var currentLine = ""
            for (word in words) {
                val candidate = if (currentLine.isEmpty()) word else "$currentLine $word"
                if (paint.measureText(candidate) <= maxWidth) {
                    currentLine = candidate
                } else {
                    if (currentLine.isNotEmpty()) {
                        lines.add(currentLine)
                        currentLine = ""
                    }
                    if (paint.measureText(word) <= maxWidth) {
                        currentLine = word
                    } else {
                        // Break very long single token character-by-character so it never overflows into adjacent columns
                        var chunk = ""
                        for (ch in word) {
                            val nextChunk = chunk + ch
                            if (paint.measureText(nextChunk) <= maxWidth || chunk.isEmpty()) {
                                chunk = nextChunk
                            } else {
                                lines.add(chunk)
                                chunk = ch.toString()
                            }
                        }
                        if (chunk.isNotEmpty()) {
                            currentLine = chunk
                        }
                    }
                }
            }
            if (currentLine.isNotEmpty()) {
                lines.add(currentLine)
            }
        }
        return lines.ifEmpty { listOf("") }
    }

    private fun drawPageHeader(
        spec: PdfReportSpec,
        pageNumber: Int,
        totalPages: Int,
        pageW: Float,
        allTextsOut: MutableList<String>,
        drawOnBoth: ((Canvas) -> Unit) -> Unit
    ) {
        val paint = Paint().apply { isAntiAlias = true }
        val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val normal = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)

        if (pageNumber == 1) {
            val bName = spec.businessName.ifBlank { "AIDHUNT TRAC" }
            val periodText = if (spec.isTamil) "காலம்: ${spec.periodLabel}" else "Period: ${spec.periodLabel}"
            val genText = if (spec.isTamil) "உருவாக்கப்பட்டது: ${spec.generatedAtIstLabel}" else "Generated: ${spec.generatedAtIstLabel}"
            val filterText = if (spec.isTamil) "வடிகட்டிகள்: ${spec.appliedFiltersLabel}" else "Filters: ${spec.appliedFiltersLabel}"
            val countText = spec.recordCountSummary
            allTextsOut.addAll(listOf(bName, spec.reportTitle, periodText, genText, filterText, countText))

            drawOnBoth { canvas ->
                paint.style = Paint.Style.FILL
                paint.color = Color.rgb(7, 45, 24)
                canvas.drawRect(0f, 0f, pageW, FIRST_PAGE_HEADER_H, paint)

                paint.color = Color.WHITE
                paint.typeface = bold
                paint.textSize = 15f
                canvas.drawText(bName, MARGIN_X, 24f, paint)

                if (spec.businessContactLine.isNotBlank()) {
                    paint.typeface = normal
                    paint.textSize = 8.5f
                    paint.color = Color.rgb(187, 247, 208)
                    canvas.drawText(spec.businessContactLine, MARGIN_X, 37f, paint)
                }

                paint.color = Color.rgb(220, 252, 231)
                paint.typeface = bold
                paint.textSize = 11.5f
                canvas.drawText(spec.reportTitle, MARGIN_X, 54f, paint)

                paint.color = Color.WHITE
                paint.typeface = normal
                paint.textSize = 8.5f
                canvas.drawText("$periodText   |   $genText", MARGIN_X, 70f, paint)

                val maxFilterW = pageW - MARGIN_X * 2f
                val filterClipped = clipSingleLine("$filterText   •   $countText", maxFilterW, paint)
                paint.color = Color.rgb(167, 243, 208)
                canvas.drawText(filterClipped, MARGIN_X, 86f, paint)
            }
        } else {
            val contHeader = "${spec.businessName.ifBlank { "AIDHUNT TRAC" }} — ${spec.reportTitle}"
            val subHeader = "${spec.periodLabel} • ${spec.recordCountSummary} • Page $pageNumber of $totalPages"
            allTextsOut.addAll(listOf(contHeader, subHeader))

            drawOnBoth { canvas ->
                paint.style = Paint.Style.FILL
                paint.color = Color.rgb(7, 45, 24)
                canvas.drawRect(0f, 0f, pageW, CONTINUATION_HEADER_H, paint)

                paint.color = Color.WHITE
                paint.typeface = bold
                paint.textSize = 11f
                canvas.drawText(contHeader, MARGIN_X, 22f, paint)

                paint.color = Color.rgb(187, 247, 208)
                paint.typeface = normal
                paint.textSize = 8.5f
                canvas.drawText(subHeader, MARGIN_X, 39f, paint)
            }
        }
    }

    private fun drawSummaryCard(
        op: PageDrawOp.SummaryCardOp,
        x: Float,
        y: Float,
        w: Float,
        allTextsOut: MutableList<String>,
        drawOnBoth: ((Canvas) -> Unit) -> Unit
    ) {
        val block = op.block
        val boxH = op.height - 8f
        allTextsOut.add(block.title)
        op.pairs.forEach { (left, right) ->
            allTextsOut.add("${left.label}: ${left.value}")
            if (right != null) allTextsOut.add("${right.label}: ${right.value}")
        }

        val paint = Paint().apply { isAntiAlias = true }
        val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val normal = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)

        drawOnBoth { canvas ->
            paint.style = Paint.Style.FILL
            paint.color = block.backgroundColor
            canvas.drawRoundRect(x, y, x + w, y + boxH, 6f, 6f, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f
            paint.color = block.borderColor
            canvas.drawRoundRect(x, y, x + w, y + boxH, 6f, 6f, paint)
            paint.style = Paint.Style.FILL

            paint.color = block.titleColor
            paint.typeface = bold
            paint.textSize = 9.5f
            canvas.drawText(block.title, x + 10f, y + 16f, paint)

            val halfW = (w - 28f) / 2f
            op.pairs.forEachIndexed { idx, (left, right) ->
                val rowY = y + 32f + idx * 15f
                drawMetricPair(canvas, left, x + 10f, rowY, halfW, paint, normal, bold)
                if (right != null) {
                    drawMetricPair(canvas, right, x + 18f + halfW, rowY, halfW, paint, normal, bold)
                }
            }
        }
    }

    private fun drawMetricPair(
        canvas: Canvas,
        metric: PdfKeyValueMetric,
        x: Float,
        y: Float,
        width: Float,
        paint: Paint,
        normal: Typeface,
        bold: Typeface
    ) {
        paint.typeface = bold
        paint.textSize = 8.5f
        val valText = metric.value
        val valW = paint.measureText(valText)

        paint.typeface = if (metric.bold) bold else normal
        paint.color = Color.rgb(51, 65, 85)
        val maxLabelW = (width - valW - 8f).coerceAtLeast(30f)
        val clippedLabel = clipSingleLine(metric.label, maxLabelW, paint)
        canvas.drawText(clippedLabel, x, y, paint)

        paint.typeface = bold
        paint.color = metric.valueColor
        canvas.drawText(valText, x + width - valW, y, paint)
    }

    private fun drawDisclosureCard(
        op: PageDrawOp.DisclosureOp,
        x: Float,
        y: Float,
        w: Float,
        allTextsOut: MutableList<String>,
        drawOnBoth: ((Canvas) -> Unit) -> Unit
    ) {
        val boxH = op.height - 8f
        allTextsOut.add(op.title)
        allTextsOut.addAll(op.wrappedLines)

        val paint = Paint().apply { isAntiAlias = true }
        val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val normal = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)

        drawOnBoth { canvas ->
            paint.style = Paint.Style.FILL
            paint.color = if (op.isWarning) Color.rgb(255, 251, 235) else Color.rgb(240, 249, 255)
            canvas.drawRoundRect(x, y, x + w, y + boxH, 6f, 6f, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f
            paint.color = if (op.isWarning) Color.rgb(253, 230, 138) else Color.rgb(186, 230, 253)
            canvas.drawRoundRect(x, y, x + w, y + boxH, 6f, 6f, paint)
            paint.style = Paint.Style.FILL

            paint.color = if (op.isWarning) Color.rgb(146, 64, 14) else Color.rgb(3, 105, 161)
            paint.typeface = bold
            paint.textSize = 9f
            canvas.drawText(op.title, x + 10f, y + 15f, paint)

            paint.typeface = normal
            paint.textSize = 8f
            paint.color = if (op.isWarning) Color.rgb(120, 53, 15) else Color.rgb(15, 23, 42)
            op.wrappedLines.forEachIndexed { idx, line ->
                canvas.drawText(line, x + 10f, y + 28f + idx * 11.5f, paint)
            }
        }
    }

    private fun drawTableTitle(
        op: PageDrawOp.TableTitleOp,
        isTamil: Boolean,
        x: Float,
        y: Float,
        allTextsOut: MutableList<String>,
        drawOnBoth: ((Canvas) -> Unit) -> Unit
    ) {
        val contSuffix = if (op.isContinuation) {
            if (isTamil) " (தொடர்ச்சி)" else " (Continued)"
        } else ""
        val fullTitle = op.title + contSuffix
        allTextsOut.add(fullTitle)
        if (op.subtitle.isNotBlank()) allTextsOut.add(op.subtitle)

        val paint = Paint().apply { isAntiAlias = true }
        val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val normal = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)

        drawOnBoth { canvas ->
            paint.color = Color.rgb(15, 23, 42)
            paint.typeface = bold
            paint.textSize = 10f
            canvas.drawText(fullTitle, x, y + 12f, paint)
            if (op.subtitle.isNotBlank()) {
                paint.color = Color.rgb(100, 116, 139)
                paint.typeface = normal
                paint.textSize = 8f
                canvas.drawText(op.subtitle, x, y + 23f, paint)
            }
        }
    }

    private fun drawTableHeader(
        op: PageDrawOp.TableHeaderOp,
        x: Float,
        y: Float,
        w: Float,
        allTextsOut: MutableList<String>,
        drawOnBoth: ((Canvas) -> Unit) -> Unit
    ) {
        allTextsOut.add(op.columns.joinToString(" | ") { it.title })

        val paint = Paint().apply { isAntiAlias = true }
        val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

        drawOnBoth { canvas ->
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(20, 83, 45)
            canvas.drawRect(x, y, x + w, y + op.height, paint)

            paint.color = Color.WHITE
            paint.typeface = bold
            paint.textSize = 8.2f

            var colX = x
            op.columns.forEachIndexed { idx, col ->
                val colW = op.colWidths[idx]
                val maxW = (colW - CELL_PAD_X * 2f).coerceAtLeast(12f)
                val titleClipped = clipSingleLine(col.title, maxW, paint)
                val textW = paint.measureText(titleClipped)
                val drawX = when (col.align) {
                    PdfColumnAlign.LEFT -> colX + CELL_PAD_X
                    PdfColumnAlign.CENTER -> colX + (colW - textW) / 2f
                    PdfColumnAlign.RIGHT -> colX + colW - CELL_PAD_X - textW
                }
                canvas.drawText(titleClipped, drawX, y + 14.5f, paint)
                colX += colW
            }
        }
    }

    private fun drawTableRow(
        op: PageDrawOp.TableRowOp,
        x: Float,
        y: Float,
        w: Float,
        rowTextsOut: MutableList<String>,
        allTextsOut: MutableList<String>,
        drawOnBoth: ((Canvas) -> Unit) -> Unit
    ): Boolean {
        val joinedRow = op.row.cells.joinToString(" | ") { it.text }
        if (!op.row.isTotalsRow) {
            rowTextsOut.add(joinedRow)
        }
        allTextsOut.add(joinedRow)

        val paint = Paint().apply { isAntiAlias = true }
        val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val normal = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        var detectedOverlap = false

        val bgColor = op.row.backgroundColor ?: when {
            op.row.isTotalsRow -> Color.rgb(220, 252, 231)
            op.rowIndex % 2 == 0 -> Color.WHITE
            else -> Color.rgb(248, 250, 252)
        }

        // Verify column width containment before drawing
        op.columns.forEachIndexed { colIdx, colSpec ->
            val colW = op.colWidths[colIdx]
            val cell = op.row.cells.getOrNull(colIdx) ?: PdfTableCell("")
            val isBold = cell.bold ?: (op.row.isTotalsRow || colSpec.bold)
            paint.typeface = if (isBold) bold else normal
            paint.textSize = 8.2f
            val lines = op.wrappedCells.getOrElse(colIdx) { listOf("") }
            for (line in lines) {
                if (paint.measureText(line) > colW + 1.5f) {
                    detectedOverlap = true
                }
            }
        }

        drawOnBoth { canvas ->
            paint.style = Paint.Style.FILL
            paint.color = bgColor
            canvas.drawRect(x, y, x + w, y + op.height, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 0.6f
            paint.color = Color.rgb(226, 232, 240)
            canvas.drawRect(x, y, x + w, y + op.height, paint)
            paint.style = Paint.Style.FILL

            var colX = x
            op.columns.forEachIndexed { colIdx, colSpec ->
                val colW = op.colWidths[colIdx]
                val cell = op.row.cells.getOrNull(colIdx) ?: PdfTableCell("")
                val isBold = cell.bold ?: (op.row.isTotalsRow || colSpec.bold)
                paint.typeface = if (isBold) bold else normal
                paint.textSize = 8.2f
                paint.color = cell.textColor ?: if (op.row.isTotalsRow) Color.rgb(20, 83, 45) else colSpec.textColor

                val lines = op.wrappedCells.getOrElse(colIdx) { listOf("") }
                lines.forEachIndexed { lineIdx, line ->
                    val textW = paint.measureText(line)
                    val drawX = when (colSpec.align) {
                        PdfColumnAlign.LEFT -> colX + CELL_PAD_X
                        PdfColumnAlign.CENTER -> colX + ((colW - textW) / 2f).coerceAtLeast(CELL_PAD_X)
                        PdfColumnAlign.RIGHT -> (colX + colW - CELL_PAD_X - textW).coerceAtLeast(colX + CELL_PAD_X)
                    }
                    val drawY = y + CELL_PAD_Y + 8.5f + lineIdx * LINE_HEIGHT
                    canvas.drawText(line, drawX, drawY, paint)
                }
                colX += colW
            }
        }
        return detectedOverlap
    }

    private fun drawEmptyTable(
        op: PageDrawOp.EmptyTableOp,
        x: Float,
        y: Float,
        w: Float,
        allTextsOut: MutableList<String>,
        drawOnBoth: ((Canvas) -> Unit) -> Unit
    ) {
        val boxH = op.height - 10f
        allTextsOut.addAll(op.messageLines)
        val paint = Paint().apply { isAntiAlias = true }
        val normal = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)

        drawOnBoth { canvas ->
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(248, 250, 252)
            canvas.drawRect(x, y, x + w, y + boxH, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 0.8f
            paint.color = Color.rgb(203, 213, 225)
            canvas.drawRect(x, y, x + w, y + boxH, paint)
            paint.style = Paint.Style.FILL

            paint.color = Color.rgb(71, 85, 105)
            paint.typeface = normal
            paint.textSize = 8.5f
            op.messageLines.forEachIndexed { idx, line ->
                canvas.drawText(line, x + 12f, y + 18f + idx * 12f, paint)
            }
        }
    }

    private fun drawPageFooter(
        spec: PdfReportSpec,
        pageNumber: Int,
        totalPages: Int,
        pageW: Float,
        pageH: Float,
        allTextsOut: MutableList<String>,
        drawOnBoth: ((Canvas) -> Unit) -> Unit
    ) {
        val footerY = pageH - 20f
        val pageLabel = if (spec.isTamil) "பக்கம் $pageNumber / $totalPages (Page $pageNumber of $totalPages)" else "Page $pageNumber of $totalPages"
        allTextsOut.add(pageLabel)
        allTextsOut.add(spec.footerNote)

        val paint = Paint().apply { isAntiAlias = true }
        val normal = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

        drawOnBoth { canvas ->
            paint.color = Color.rgb(203, 213, 225)
            paint.strokeWidth = 0.8f
            canvas.drawLine(MARGIN_X, footerY - 12f, pageW - MARGIN_X, footerY - 12f, paint)

            paint.color = Color.rgb(100, 116, 139)
            paint.typeface = normal
            paint.textSize = 8f
            canvas.drawText(spec.footerNote, MARGIN_X, footerY, paint)

            paint.typeface = bold
            paint.color = Color.rgb(51, 65, 85)
            val pageWText = paint.measureText(pageLabel)
            canvas.drawText(pageLabel, pageW - MARGIN_X - pageWText, footerY, paint)
        }
    }

    private fun clipSingleLine(text: String, maxWidth: Float, paint: Paint): String {
        if (paint.measureText(text) <= maxWidth) return text
        var low = 0
        var high = text.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            val candidate = text.substring(0, mid) + "…"
            if (paint.measureText(candidate) <= maxWidth) {
                low = mid
            } else {
                high = mid - 1
            }
        }
        return if (low > 0) text.substring(0, low) + "…" else text.take(1)
    }
}
