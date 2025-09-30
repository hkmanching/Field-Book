@file:Suppress("MissingPermission")

package com.fieldbook.tracker.printing.brady

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface

import com.bradysdk.printengine.printinginterface.PrinterDiscoveryFactory
import com.bradysdk.api.printerconnection.PrinterDetails
import com.bradysdk.api.printerdiscovery.DiscoveredPrinterInformation
import com.bradysdk.api.printerdiscovery.PrinterDiscovery
import com.fieldbook.tracker.printing.core.LabelPrinter
import com.fieldbook.tracker.printing.core.PrinterConfig
import com.bradysdk.api.printerconnection.PrinterUpdateListener
import com.bradysdk.api.printerdiscovery.PrinterDiscoveryListener

import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import androidx.core.graphics.createBitmap


class BradyLabelPrinter : LabelPrinter, PrinterDiscoveryListener, PrinterUpdateListener {

    private var discovery: PrinterDiscovery? = null
    private var details: PrinterDetails? = null
    private val io = Executors.newSingleThreadExecutor()
    private val connected = AtomicBoolean(false)
    private var targetName: String? = null
    private val candidate = AtomicReference<DiscoveredPrinterInformation?>()

    private var onStatusCb: ((String) -> Unit)? = null
    private var onConnectedCb: (() -> Unit)? = null
    private var onErrorCb: ((Throwable) -> Unit)? = null

    override fun connect(
        context: Context,
        config: PrinterConfig,
        onStatus: (String) -> Unit,
        onConnected: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        onStatusCb = onStatus
        onConnectedCb = onConnected
        onErrorCb = onError
        targetName = config.deviceName

        onStatus("Brady: starting discovery…")
        val disc = PrinterDiscoveryFactory.getPrinterDiscovery(context, listOf(this))
        discovery = disc

        // Prefer BLE; include Classic for broader coverage
        try {
            disc.startBlePrinterDiscovery()
            disc.startBluetoothPrinterDiscovery(false) // paired + nearby
        } catch (t: Throwable) {
            onError(t); return
        }

        // If caller already knew the DiscoveredPrinterInformation, they could set candidate directly.
        // We'll connect as soon as printerDiscovered finds a matching name.
    }

    override fun disconnect() {
        try { details?.disconnect() } catch (_: Throwable) {}
        try { discovery?.stopPrinterDiscovery() } catch (_: Throwable) {}
        connected.set(false)
        details = null
    }

    override fun isConnected(): Boolean = connected.get()

    override fun printTestLabel(
        context: Context,
        text: String,
        onStatus: (String) -> Unit,
        onDone: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        // Render a tiny 384px-wide bitmap (fits most 203/300dpi mobile printers).
        val bmp = renderTextBitmap(text)
        printBitmap(context, bmp, onStatus, onDone, onError)
    }

    override fun printBitmap(
        context: Context,
        bitmap: Bitmap,
        onStatus: (String) -> Unit,
        onDone: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        val d = details
        if (d == null || !connected.get()) {
            onError(IllegalStateException("Brady: not connected")); return
        }
        onStatus("Brady: sending bitmap…")
        io.execute {
            try {
                // SDK provides a print method on PrinterDetails; options are optional for smoke tests.
                d.print(context, bitmap, null, null)
                onDone()
            } catch (t: Throwable) {
                onError(t)
            }
        }
    }

    // --- Discovery callbacks ---
    override fun printerDiscovered(printer: DiscoveredPrinterInformation?) {
        val want = targetName
        if (printer == null || want.isNullOrBlank()) return
        if (!printer.name.isNullOrBlank() && printer.name!!.contains(want, ignoreCase = true)) {
            candidate.compareAndSet(null, printer)
            connectToCandidate()
        }
    }
    override fun printerRemoved(printer: DiscoveredPrinterInformation?) {}
    override fun printerDiscoveryStarted() {}
    override fun printerDiscoveryStopped() {}

    // --- Updates (battery, status, disconnects, etc.) ---
    override fun PrinterUpdate(changed: MutableList<com.bradysdk.api.printerconnection.PrinterProperties>?) {
        // optional: inspect properties if you want to post detailed status upstream
    }

    private fun connectToCandidate() {
        val disc = discovery ?: return
        val info = candidate.get() ?: return
        onStatusCb?.invoke("Brady: connecting to ${info.name}…")
        io.execute {
            try {
                val det = disc.connectToDiscoveredPrinter(null, info, Collections.singletonList(this as PrinterUpdateListener))
                details = det
                connected.set(true)
                // stop scanning once connected
                try { disc.stopPrinterDiscovery() } catch (_: Throwable) {}
                onConnectedCb?.invoke()
                // optional status:
                val desc = "${det.printerName} (${det.printerModel}, ${det.dotsPerInch}dpi), " +
                        "battery ${det.batteryLevelPercentage ?: "?"}%"
                onStatusCb?.invoke("Brady: connected — $desc")
            } catch (t: Throwable) {
                onErrorCb?.invoke(t)
            }
        }
    }

    private fun renderTextBitmap(text: String): Bitmap {
        val width = 384 // ~2" at 203dpi; adjust later per supply/dpi
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 28f
            typeface = Typeface.MONOSPACE
        }
        val fm = paint.fontMetrics
        val height = (fm.bottom - fm.top + 32).toInt().coerceAtLeast(64)
        val bmp = createBitmap(width, height)
        val c = Canvas(bmp)
        c.drawARGB(255, 255, 255, 255)
        paint.color = 0xFF000000.toInt()
        c.drawText(text, 16f, 32f - fm.top, paint)
        return bmp
    }
}