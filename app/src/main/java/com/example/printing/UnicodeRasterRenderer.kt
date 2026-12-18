package com.example.printing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream

/**
 * Monochrome Unicode raster renderer and ESC/POS thermal command encoder.
 *
 * Uses Android's native StaticLayout + HarfBuzz text shaping so Tamil combining vowel signs,
 * mixed Tamil + English lines, and ₹ currency glyphs render identically on screen preview
 * and on physical 58 mm / 80 mm thermal printers without sending raw UTF-8 to printer code pages.
 */
object UnicodeRasterRenderer {

    private const val HORIZONTAL_MARGIN_DOTS = 12
    private const val DEFAULT_BAND_HEIGHT_DOTS = 48
    const val MANDATORY_BRANDING_FOOTER = "Powered by Aidhunt Trac"

    sealed class RasterElement {
        data class Heading(val text: String, val sizeSp: Float = 24f, val centered: Boolean = true) : RasterElement()
        data class SubHeading(val text: String, val sizeSp: Float = 19f, val centered: Boolean = true, val bold: Boolean = true) : RasterElement()
        data class BodyLine(val text: String, val sizeSp: Float = 19f, val bold: Boolean = false, val centered: Boolean = false) : RasterElement()
        data class KeyValueRow(val label: String, val value: String, val sizeSp: Float = 18.5f, val boldLabel: Boolean = false, val boldValue: Boolean = false) : RasterElement()
        data class TotalRow(val label: String, val value: String, val sizeSp: Float = 21.5f) : RasterElement()
        data class StatusBadge(val text: String, val sizeSp: Float = 18.5f) : RasterElement()
        data class Divider(val dashed: Boolean = true) : RasterElement()
        data class AlignmentBar(val label: String) : RasterElement()
        data class Spacer(val heightDots: Int = 6) : RasterElement()
        data class BrandingFooter(val text: String = MANDATORY_BRANDING_FOOTER, val sizeSp: Float = 15.5f) : RasterElement()
    }

    /**
     * Builds the mandatory synthetic printer compatibility test elements.
     * Contains zero live customer/financial data and never persists any business record.
     */
    fun compatibilityTestElements(
        paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
        printableDotsWidth: Int = paperWidth.defaultPrintableDots
    ): List<RasterElement> {
        val isWide = paperWidth == PaperWidthMm.MM_80
        val headingSize = if (isWide) 28f else 23f
        val bodySize = if (isWide) 22f else 19f
        return listOf(
            RasterElement.Heading("PRINTER COMPATIBILITY TEST", sizeSp = headingSize, centered = true),
            RasterElement.BodyLine(
                text = "${paperWidth.widthMm} mm · $printableDotsWidth dots · Unicode Raster",
                sizeSp = bodySize - 2f,
                centered = true
            ),
            RasterElement.Divider(dashed = false),
            RasterElement.KeyValueRow("English:", "Ramesh Kumar", sizeSp = bodySize),
            RasterElement.KeyValueRow("Tamil:", "ரமேஷ் குமார்", sizeSp = bodySize),
            RasterElement.KeyValueRow("Mixed:", "Ramesh குமார்", sizeSp = bodySize),
            RasterElement.KeyValueRow("Business:", "முருகன் Tractor", sizeSp = bodySize),
            RasterElement.KeyValueRow("Duration:", "5 hrs 30 mins", sizeSp = bodySize),
            RasterElement.KeyValueRow("தமிழ் நேரம்:", "5 மணி 30 நிமிடம்", sizeSp = bodySize),
            RasterElement.KeyValueRow("Amount:", "₹6,050.33", sizeSp = bodySize, boldValue = true),
            RasterElement.Divider(dashed = true),
            RasterElement.BodyLine(
                text = "Wrapping check: சண்முகசுந்தரம் விவசாயப் பண்ணை — Shanmugasundaram Agro Services (2026)",
                sizeSp = bodySize - 1f
            ),
            RasterElement.Spacer(6),
            RasterElement.AlignmentBar("${paperWidth.widthMm}mm / ${printableDotsWidth}px"),
            RasterElement.Spacer(6),
            RasterElement.BodyLine(
                text = "Synthetic test only — no business record saved.",
                sizeSp = bodySize - 3f,
                centered = true
            )
        )
    }

    /**
     * Renders a monochrome black-on-white thermal bitmap at the exact configured printable dot width.
     * The identical bitmap is displayed in Receipt Preview and encoded for physical printing.
     */
    fun renderMonochromeBitmap(
        elements: List<RasterElement>,
        printableDotsWidth: Int
    ): Bitmap {
        val widthDots = normalizeWidthDots(printableDotsWidth)
        val contentWidth = (widthDots - HORIZONTAL_MARGIN_DOTS * 2).coerceAtLeast(160)

        data class MeasuredItem(val element: RasterElement, val height: Int, val primaryLayout: StaticLayout? = null, val secondaryLayout: StaticLayout? = null)

        val measured = elements.map { el ->
            when (el) {
                is RasterElement.Heading -> {
                    val paint = makeTextPaint(el.sizeSp, bold = true)
                    val align = if (el.centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
                    val layout = buildStaticLayout(el.text, paint, contentWidth, align)
                    MeasuredItem(el, layout.height + 5, primaryLayout = layout)
                }
                is RasterElement.SubHeading -> {
                    val paint = makeTextPaint(el.sizeSp, bold = el.bold)
                    val align = if (el.centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
                    val layout = buildStaticLayout(el.text, paint, contentWidth, align)
                    MeasuredItem(el, layout.height + 4, primaryLayout = layout)
                }
                is RasterElement.BodyLine -> {
                    val paint = makeTextPaint(el.sizeSp, bold = el.bold)
                    val align = if (el.centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
                    val layout = buildStaticLayout(el.text, paint, contentWidth, align)
                    MeasuredItem(el, layout.height + 4, primaryLayout = layout)
                }
                is RasterElement.KeyValueRow -> {
                    val labelWidth = (contentWidth * 0.50f).toInt().coerceAtLeast(88)
                    val valueWidth = (contentWidth - labelWidth - 6).coerceAtLeast(92)
                    val labelPaint = makeTextPaint(el.sizeSp, bold = el.boldLabel)
                    val valuePaint = makeTextPaint(el.sizeSp, bold = el.boldValue, isCurrencyEmphasis = el.boldValue)
                    val labelLayout = buildStaticLayout(el.label, labelPaint, labelWidth, Layout.Alignment.ALIGN_NORMAL)
                    val valueLayout = buildStaticLayout(el.value, valuePaint, valueWidth, Layout.Alignment.ALIGN_OPPOSITE)
                    val rowHeight = maxOf(labelLayout.height, valueLayout.height) + 5
                    MeasuredItem(el, rowHeight, primaryLayout = labelLayout, secondaryLayout = valueLayout)
                }
                is RasterElement.TotalRow -> {
                    val labelWidth = (contentWidth * 0.48f).toInt().coerceAtLeast(92)
                    val valueWidth = (contentWidth - labelWidth - 6).coerceAtLeast(96)
                    val labelPaint = makeTextPaint(el.sizeSp, bold = true)
                    val valuePaint = makeTextPaint(el.sizeSp + 1f, bold = true, isCurrencyEmphasis = true)
                    val labelLayout = buildStaticLayout(el.label, labelPaint, labelWidth, Layout.Alignment.ALIGN_NORMAL)
                    val valueLayout = buildStaticLayout(el.value, valuePaint, valueWidth, Layout.Alignment.ALIGN_OPPOSITE)
                    val rowHeight = maxOf(labelLayout.height, valueLayout.height) + 7
                    MeasuredItem(el, rowHeight, primaryLayout = labelLayout, secondaryLayout = valueLayout)
                }
                is RasterElement.StatusBadge -> {
                    val paint = makeTextPaint(el.sizeSp, bold = true)
                    val layout = buildStaticLayout(el.text, paint, contentWidth - 16, Layout.Alignment.ALIGN_CENTER)
                    MeasuredItem(el, layout.height + 14, primaryLayout = layout)
                }
                is RasterElement.Divider -> MeasuredItem(el, 12)
                is RasterElement.AlignmentBar -> {
                    val paint = makeTextPaint(16f, bold = true)
                    val layout = buildStaticLayout(el.label, paint, contentWidth - 16, Layout.Alignment.ALIGN_CENTER)
                    MeasuredItem(el, layout.height + 16, primaryLayout = layout)
                }
                is RasterElement.Spacer -> MeasuredItem(el, el.heightDots.coerceAtLeast(2))
                is RasterElement.BrandingFooter -> {
                    val paint = makeTextPaint(el.sizeSp, bold = false)
                    val layout = buildStaticLayout(el.text, paint, contentWidth, Layout.Alignment.ALIGN_CENTER)
                    MeasuredItem(el, layout.height + 8, primaryLayout = layout)
                }
            }
        }

        val totalHeight = (measured.sumOf { it.height } + 18).coerceAtLeast(64)
        val bitmap = Bitmap.createBitmap(widthDots, totalHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val linePaint = Paint().apply {
            color = Color.BLACK
            strokeWidth = 2f
            style = Paint.Style.STROKE
            isAntiAlias = false
        }

        var y = 10f
        measured.forEach { item ->
            when (val el = item.element) {
                is RasterElement.Heading,
                is RasterElement.SubHeading,
                is RasterElement.BodyLine -> {
                    val layout = item.primaryLayout!!
                    canvas.save()
                    canvas.translate(HORIZONTAL_MARGIN_DOTS.toFloat(), y)
                    layout.draw(canvas)
                    canvas.restore()
                }
                is RasterElement.BrandingFooter -> {
                    val layout = item.primaryLayout!!
                    canvas.save()
                    canvas.translate(HORIZONTAL_MARGIN_DOTS.toFloat(), y + 3f)
                    layout.draw(canvas)
                    canvas.restore()
                }
                is RasterElement.KeyValueRow -> {
                    val labelLayout = item.primaryLayout!!
                    val valueLayout = item.secondaryLayout!!
                    val labelWidth = (contentWidth * 0.50f).toInt().coerceAtLeast(88)
                    canvas.save()
                    canvas.translate(HORIZONTAL_MARGIN_DOTS.toFloat(), y)
                    labelLayout.draw(canvas)
                    canvas.restore()

                    canvas.save()
                    canvas.translate((HORIZONTAL_MARGIN_DOTS + labelWidth + 6).toFloat(), y)
                    valueLayout.draw(canvas)
                    canvas.restore()
                }
                is RasterElement.TotalRow -> {
                    val labelLayout = item.primaryLayout!!
                    val valueLayout = item.secondaryLayout!!
                    val labelWidth = (contentWidth * 0.48f).toInt().coerceAtLeast(92)
                    canvas.save()
                    canvas.translate(HORIZONTAL_MARGIN_DOTS.toFloat(), y + 1f)
                    labelLayout.draw(canvas)
                    canvas.restore()

                    canvas.save()
                    canvas.translate((HORIZONTAL_MARGIN_DOTS + labelWidth + 6).toFloat(), y)
                    valueLayout.draw(canvas)
                    canvas.restore()
                }
                is RasterElement.StatusBadge -> {
                    val top = y + 2f
                    val bottom = y + item.height - 2f
                    canvas.drawRect(
                        HORIZONTAL_MARGIN_DOTS.toFloat(),
                        top,
                        (widthDots - HORIZONTAL_MARGIN_DOTS).toFloat(),
                        bottom,
                        linePaint
                    )
                    val layout = item.primaryLayout!!
                    canvas.save()
                    canvas.translate((HORIZONTAL_MARGIN_DOTS + 8).toFloat(), top + 5f)
                    layout.draw(canvas)
                    canvas.restore()
                }
                is RasterElement.Divider -> {
                    val midY = y + 6f
                    if (el.dashed) {
                        var x = HORIZONTAL_MARGIN_DOTS.toFloat()
                        val endX = (widthDots - HORIZONTAL_MARGIN_DOTS).toFloat()
                        while (x < endX) {
                            canvas.drawLine(x, midY, minOf(x + 8f, endX), midY, linePaint)
                            x += 14f
                        }
                    } else {
                        canvas.drawLine(
                            HORIZONTAL_MARGIN_DOTS.toFloat(),
                            midY,
                            (widthDots - HORIZONTAL_MARGIN_DOTS).toFloat(),
                            midY,
                            linePaint
                        )
                    }
                }
                is RasterElement.AlignmentBar -> {
                    val top = y + 2f
                    val bottom = y + item.height - 2f
                    val left = 2f
                    val right = (widthDots - 3).toFloat()
                    canvas.drawRect(left, top, right, bottom, linePaint)
                    val layout = item.primaryLayout!!
                    canvas.save()
                    canvas.translate((HORIZONTAL_MARGIN_DOTS + 8).toFloat(), top + 6f)
                    layout.draw(canvas)
                    canvas.restore()
                }
                is RasterElement.Spacer -> Unit
            }
            y += item.height
        }

        return binarizeToMonochrome(bitmap)
    }

    fun renderCompatibilityTestBitmap(
        paperWidth: PaperWidthMm = PaperWidthMm.MM_58,
        printableDotsWidth: Int = paperWidth.defaultPrintableDots
    ): Bitmap = renderMonochromeBitmap(
        elements = compatibilityTestElements(paperWidth, printableDotsWidth),
        printableDotsWidth = printableDotsWidth
    )

    /**
     * Encodes a monochrome thermal bitmap into ESC/POS raster bands.
     * Uses small vertical bands (48 dots for GS v 0, 24 dots for ESC *) so portable
     * 58mm printers (such as SRS588) do not suffer buffer overflow.
     * Intentionally omits cutter and cash-drawer commands.
     */
    fun encodeEscPos(
        bitmap: Bitmap,
        protocol: PrinterProtocol = PrinterProtocol.ESC_POS_RASTER_GS_V0,
        feedLinesAfterPrint: Int = 2
    ): ByteArray {
        val out = ByteArrayOutputStream()
        // ESC @ — initialize printer
        out.write(byteArrayOf(0x1B, 0x40))
        // ESC a 1 — center alignment for safety when bitmap width < physical head width
        out.write(byteArrayOf(0x1B, 0x61, 0x01))

        when (protocol) {
            PrinterProtocol.ESC_POS_RASTER_GS_V0 -> writeGsV0RasterBands(out, bitmap, DEFAULT_BAND_HEIGHT_DOTS)
            PrinterProtocol.ESC_POS_BIT_IMAGE_ESC_STAR -> writeEscStar24DotBands(out, bitmap)
        }

        // Minimal paper feed (ESC d n); never sends paper-cut or drawer-kick commands
        val safeFeed = feedLinesAfterPrint.coerceIn(1, 6)
        out.write(byteArrayOf(0x1B, 0x64, safeFeed.toByte()))
        return out.toByteArray()
    }

    /**
     * Splits an ESC/POS payload into safe Bluetooth SPP write chunks for flow-controlled transmission.
     */
    fun chunkPayload(payload: ByteArray, chunkSize: Int = 512): List<ByteArray> {
        val safeChunk = chunkSize.coerceAtLeast(64)
        if (payload.isEmpty()) return emptyList()
        val chunks = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < payload.size) {
            val end = minOf(offset + safeChunk, payload.size)
            chunks.add(payload.copyOfRange(offset, end))
            offset = end
        }
        return chunks
    }

    private fun writeGsV0RasterBands(out: ByteArrayOutputStream, bitmap: Bitmap, bandHeight: Int) {
        val width = bitmap.width
        val height = bitmap.height
        val widthBytes = (width + 7) / 8
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        var yStart = 0
        while (yStart < height) {
            val rows = minOf(bandHeight, height - yStart)
            // GS v 0 m xL xH yL yH
            out.write(
                byteArrayOf(
                    0x1D,
                    0x76,
                    0x30,
                    0x00,
                    (widthBytes and 0xFF).toByte(),
                    ((widthBytes shr 8) and 0xFF).toByte(),
                    (rows and 0xFF).toByte(),
                    ((rows shr 8) and 0xFF).toByte()
                )
            )
            for (row in 0 until rows) {
                val y = yStart + row
                val rowOffset = y * width
                for (bx in 0 until widthBytes) {
                    var byteVal = 0
                    for (bit in 0 until 8) {
                        val x = bx * 8 + bit
                        if (x < width && isDarkPixel(pixels[rowOffset + x])) {
                            byteVal = byteVal or (1 shl (7 - bit))
                        }
                    }
                    out.write(byteVal)
                }
            }
            yStart += rows
        }
    }

    private fun writeEscStar24DotBands(out: ByteArrayOutputStream, bitmap: Bitmap) {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        // ESC 3 24 — set line spacing to 24 dots for seamless 24-dot bit-image bands
        out.write(byteArrayOf(0x1B, 0x33, 24))
        var yStart = 0
        while (yStart < height) {
            // ESC * 33 nL nH (24-dot double-density)
            out.write(
                byteArrayOf(
                    0x1B,
                    0x2A,
                    33,
                    (width and 0xFF).toByte(),
                    ((width shr 8) and 0xFF).toByte()
                )
            )
            for (x in 0 until width) {
                for (k in 0 until 3) {
                    var slice = 0
                    for (b in 0 until 8) {
                        val y = yStart + k * 8 + b
                        if (y < height && isDarkPixel(pixels[y * width + x])) {
                            slice = slice or (1 shl (7 - b))
                        }
                    }
                    out.write(slice)
                }
            }
            // LF
            out.write(0x0A)
            yStart += 24
        }
        // ESC 2 — restore default line spacing
        out.write(byteArrayOf(0x1B, 0x32))
    }

    private fun normalizeWidthDots(widthDots: Int): Int {
        val clamped = widthDots.coerceIn(256, 640)
        return (clamped / 8) * 8
    }

    private fun makeTextPaint(sizePx: Float, bold: Boolean, isCurrencyEmphasis: Boolean = false): TextPaint = TextPaint().apply {
        color = Color.BLACK
        textSize = sizePx
        isAntiAlias = true
        isFakeBoldText = isCurrencyEmphasis
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun buildStaticLayout(
        text: String,
        paint: TextPaint,
        width: Int,
        alignment: Layout.Alignment
    ): StaticLayout = StaticLayout.Builder
        .obtain(text, 0, text.length, paint, width.coerceAtLeast(48))
        .setAlignment(alignment)
        .setIncludePad(false)
        .setLineSpacing(2f, 1.0f)
        .build()

    private fun binarizeToMonochrome(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        for (i in pixels.indices) {
            pixels[i] = if (isDarkPixel(pixels[i])) Color.BLACK else Color.WHITE
        }
        val mono = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        mono.setPixels(pixels, 0, width, 0, 0, width, height)
        if (source !== mono) source.recycle()
        return mono
    }

    private fun isDarkPixel(argb: Int): Boolean {
        val alpha = (argb ushr 24) and 0xFF
        if (alpha < 128) return false
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val luminance = (r * 299 + g * 587 + b * 114) / 1000
        return luminance < 185
    }
}
