package com.fieldbook.tracker.printing.brady

import android.graphics.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.util.EnumMap
import kotlin.math.roundToInt
import kotlin.math.max
import kotlin.math.min

object BradyLabelRenderer {

    enum class LayoutStyle { STACKED_QR_TOP, SIDE_QR_LEFT }

    data class Params(
        val dpi: Int = 300,
        val widthMm: Float,            // FEED length
        val heightMm: Float,           // printed height across head
        val layout: LayoutStyle,
        val rotateLeft90: Boolean = false,
        val forceSingleLine: Boolean = true
    )

    private fun mmToPx(mm: Float, dpi: Int): Int = ((mm / 25.4f) * dpi).roundToInt()

    fun render(line1: String, line2: String, qrData: String, params: Params): Bitmap {
        val w = mmToPx(params.widthMm, params.dpi).coerceAtLeast(120)
        val h = mmToPx(params.heightMm, params.dpi).coerceAtLeast(80)

        var bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)

        // Tight margins so content fills height
        val pad = mmToPx(0.5f, params.dpi).toFloat()

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Typeface.SANS_SERIF
        }

        when (params.layout) {
            LayoutStyle.STACKED_QR_TOP -> {
                // Device-limited printable height (h) is ~12.7 mm on M21-750; maximize QR within it.

                // Tiny margins (~0.25 mm each side)
                val pad = mmToPx(0.25f, params.dpi).toFloat()

                // Reserve a fixed text strip ~2.8–3.0 mm tall (so text is readable)
                val textReserveMm = 3.0f
                val textReserve = mmToPx(textReserveMm, params.dpi)

                // Compute QR side: everything else goes to QR, but never below 10 mm.
                val minQrMm = 10f
                val qrSide = max(
                    mmToPx(minQrMm, params.dpi),
                    (h - 2f * pad - textReserve).toInt().coerceAtLeast(1)
                )


                val qr = makeQr(qrData.ifBlank { line1.ifBlank { " " } }, qrSide)
                val qrX = (w - qrSide) / 2f
                val qrY = pad
                c.drawBitmap(qr, qrX, qrY, null)

                // Single line below QR, centered horizontally and vertically in the reserved strip
                val textTop = qrY + qrSide + pad
                // val textTop = qrY + qrSide + gapPx
                val textBottom = h - pad
                val availH = max(0f, textBottom - textTop)
                val availW = (w - 2f * pad)

                if (line1.isNotBlank() && availH > 0f && availW > 0f) {
                    // Enforce at least ~2.8 mm font height, shrink only if it overflows width
                    autoFitAndCenterSingleLineWithMinMm(
                        c, paint, line1, availW, textTop, availH,
                        minFontMm = 2.8f, dpi = params.dpi
                    )
                }
            }

            LayoutStyle.SIDE_QR_LEFT -> {
                // QR nearly full height
                val qrSide = (h - 2f * pad).roundToInt().coerceAtLeast(mmToPx(10f, params.dpi))
                val qr = makeQr(qrData.ifBlank { (line1 + "|" + line2).trim('|') }, qrSide)

                val qrX = pad
                val qrY = pad
                c.drawBitmap(qr, qrX, qrY, null)

//                // Right column
//                val textLeft = qrX + qrSide + pad
//                val textRight = w - pad
//                val columnW = max(1f, textRight - textLeft)

                // Right column (ensure a minimum 3 mm gap between QR and text)
                val gapMm = 3.0f
                val gapPx = mmToPx(gapMm, params.dpi).toFloat()

                val textLeft = qrX + qrSide + gapPx       // <-- enforce 3 mm gap here
                val textRight = w - pad
                val columnW = max(1f, textRight - textLeft)

                // Three one-line entries; auto-fit independently
                val maxFont = h * 0.26f
                val minFont = h * 0.10f
                var cursorY = pad

                fun drawOneLine(text: String) {
                    if (text.isBlank()) return
                    val advance = autoFitFontAndGetLineAdvance(paint, text, columnW, maxFont, minFont)
                    val baseline = cursorY - paint.fontMetrics.top
                    c.drawText(text, textLeft, baseline, paint) // left align
                    cursorY += advance
                }

                drawOneLine(line1)
                drawOneLine(line2)
                //drawOneLine(line3)
            }
        }

        if (params.rotateLeft90) {
            val m = Matrix().apply { postRotate(270f) } // -90°
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        }

        return bmp
    }

    private fun autoFitAndCenterSingleLine(
        c: Canvas,
        p: Paint,
        text: String,
        availW: Float,
        areaTop: Float,
        areaH: Float
    ) {
        var size = min(areaH * 0.90f, 96f) // allow big text if space allows
        val minSize = max(areaH * 0.35f, 8f)
        p.textSize = size
        while (p.measureText(text) > availW && size > minSize) {
            size *= 0.92f
            p.textSize = size
        }
        val fm = p.fontMetrics
        val baseline = (areaTop + areaH / 2f) - (fm.ascent + fm.descent) / 2f
        val x = (c.width / 2f) - (p.measureText(text) / 2f)
        c.drawText(text, x, baseline, p)
    }

    private fun autoFitFontAndGetLineAdvance(p: Paint, text: String, widthPx: Float, maxSizePx: Float, minSizePx: Float): Float {
        var size = maxSizePx
        p.textSize = size
        while (p.measureText(text) > widthPx && size > minSizePx) {
            size *= 0.92f
            p.textSize = size
        }
        val fm = p.fontMetrics
        val lineHeight = fm.bottom - fm.top
        return lineHeight * 1.12f
    }

    private fun makeQr(data: String, size: Int): Bitmap {
        val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java)
        hints[EncodeHintType.MARGIN] = 0
        val contents = data.ifBlank { " " }
        val matrix = QRCodeWriter().encode(contents, BarcodeFormat.QR_CODE, size, size, hints)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (y in 0 until size) {
            for (x in 0 until size) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        return bmp
    }

    private fun autoFitAndCenterSingleLineWithMinMm(
        c: Canvas,
        p: Paint,
        text: String,
        availW: Float,
        areaTop: Float,
        areaH: Float,
        minFontMm: Float,
        dpi: Int
    ) {
        val minPx = mmToPx(minFontMm, dpi).toFloat()
        var size = min(areaH * 0.98f, 96f) // start big (close to strip height)
        p.textSize = size
        while (p.measureText(text) > availW && size > minPx) {
            size *= 0.92f
            p.textSize = size
        }
        // If strip is taller than the chosen font, keep it vertically centered
        val fm = p.fontMetrics
        val baseline = (areaTop + areaH / 2f) - (fm.ascent + fm.descent) / 2f
        val x = (c.width / 2f) - (p.measureText(text) / 2f)
        c.drawText(text, x, baseline, p)
    }
}