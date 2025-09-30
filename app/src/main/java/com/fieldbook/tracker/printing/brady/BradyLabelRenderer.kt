package com.fieldbook.tracker.printing.brady

import android.graphics.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.util.EnumMap
import kotlin.math.roundToInt

/**
 * Renders a simple, readable label bitmap with the same field inputs used for Zebra,
 * plus an optional QR code. Size is parametric to account for Brady/Zebra supply differences.
 */
object BradyLabelRenderer {

    data class Params(
        val dpi: Int = 300,          // default if you don't query from printer
        val widthMm: Float = 50f,    // label width in millimeters
        val heightMm: Float = 25f,   // label height in millimeters
        val includeQr: Boolean = true
    )

    /** Convert mm → pixels at given dpi. */
    private fun mmToPx(mm: Float, dpi: Int): Int = ((mm / 25.4f) * dpi).roundToInt()

    /**
     * Build a bitmap label.
     * @param primary   first line (e.g., plot)
     * @param secondary second line (e.g., trait/value)
     * @param qrData    QR content; ignored if includeQr=false
     */
    fun render(primary: String, secondary: String, qrData: String?, params: Params): Bitmap {
        val w = mmToPx(params.widthMm, params.dpi).coerceAtLeast(160)
        val h = mmToPx(params.heightMm, params.dpi).coerceAtLeast(120)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        // white background
        c.drawColor(Color.WHITE)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Typeface.SANS_SERIF
        }
        // Scale font sizes as a function of height
        val primarySize = (h * 0.22f).coerceAtLeast(22f)
        val secondarySize = (h * 0.16f).coerceAtLeast(18f)

        // margins
        val pad = (w * 0.05f).coerceAtLeast(8f)

        var rightLimit = w - pad
        var left = pad
        var top = pad

        // QR (square) on the right if requested
        if (params.includeQr && !qrData.isNullOrBlank()) {
            val qrSide = (h - 2 * pad).toInt().coerceAtLeast((h * 0.5f).toInt())
            val qrBmp = makeQr(qrData, qrSide)
            c.drawBitmap(qrBmp, (w - pad - qrSide), pad, null)
            rightLimit = w - pad - qrSide - pad
        }

        // Primary line
        textPaint.textSize = primarySize
        textPaint.isFakeBoldText = true
        drawSingleLine(c, textPaint, primary, left, rightLimit, top)
        top += primarySize + (pad * 0.4f)

        // Secondary line
        textPaint.textSize = secondarySize
        textPaint.isFakeBoldText = false
        drawSingleLine(c, textPaint, secondary, left, rightLimit, top)

        return bmp
    }

    private fun drawSingleLine(c: Canvas, p: Paint, text: String, left: Float, right: Float, top: Float) {
        var t = text
        // Ellipsize manually if needed (simple, avoids StaticLayout)
        while (p.measureText(t) > (right - left) && t.length > 3) {
            t = t.dropLast(4) + "…"
        }
        val fm = p.fontMetrics
        val baseline = top - fm.top
        c.drawText(t, left, baseline, p)
    }

    private fun makeQr(data: String, size: Int): Bitmap {
        val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java)
        hints[EncodeHintType.MARGIN] = 0
        val matrix = QRCodeWriter().encode(data, BarcodeFormat.QR_CODE, size, size, hints)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (y in 0 until size) {
            for (x in 0 until size) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        return bmp
    }
}