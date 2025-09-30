package com.fieldbook.tracker.printing.zebra

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.fieldbook.tracker.objects.TraitObject
import com.fieldbook.tracker.printing.core.LabelPrinter
import com.fieldbook.tracker.printing.core.PrinterConfig
import com.fieldbook.tracker.utilities.PrintThread
import java.util.concurrent.atomic.AtomicBoolean

class ZebraLabelPrinter : LabelPrinter {

    private val isConnected = AtomicBoolean(false)
    private var lastConfig: PrinterConfig? = null

    private var lbm: LocalBroadcastManager? = null
    private var receiver: BroadcastReceiver? = null

    override fun connect(
        context: Context,
        config: PrinterConfig,
        onStatus: (String) -> Unit,
        onConnected: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        // Zebra connects during print in your current flow; but we cache config here.
        lastConfig = config
        onStatus("Zebra: ready")
        isConnected.set(true)
        onConnected()
    }

    override fun disconnect() {
        isConnected.set(false)
        unregister()
    }

    override fun isConnected(): Boolean = isConnected.get()

    override fun printTestLabel(
        context: Context,
        text: String,
        onStatus: (String) -> Unit,
        onDone: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        val cfg = lastConfig
        if (cfg == null) {
            onError(IllegalStateException("Zebra: no config available — call connect() first"))
            return
        }

        // Minimal ZPL test
        val zpl = """
            ^XA
            ^FO40,40^ADN,36,20^FD$text^FS
            ^XZ
        """.trimIndent()

        val trait = TraitObject().apply {
            id = "test"
            format = "test"
        }

        val printerName = cfg.deviceName ?: ""  // same value your code passes to PrintThread today
        val t = PrintThread(context, printerName)

        registerForPrinterMessage(context, onStatus, onDone, onError)
        onStatus("Zebra: printing test label…")
        t.print(listOf(zpl), plotId = "testPlot", trait = trait)
    }

    override fun printBitmap(
        context: Context,
        bitmap: android.graphics.Bitmap,
        onStatus: (String) -> Unit,
        onDone: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        onError(UnsupportedOperationException("Zebra bitmap printing not wired here; use existing path"))
    }

    private fun registerForPrinterMessage(
        context: Context,
        onStatus: (String) -> Unit,
        onDone: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        unregister()
        lbm = LocalBroadcastManager.getInstance(context)
        receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == "printer_message") {
                    val msg = intent.getStringExtra("message") ?: ""
                    if (msg.contains("success", ignoreCase = true)) onDone() else onStatus(msg)
                    unregister() // one-shot for test
                }
            }
        }
        lbm?.registerReceiver(receiver!!, IntentFilter("printer_message"))
    }

    private fun unregister() {
        receiver?.let { lbm?.unregisterReceiver(it) }
        receiver = null
        lbm = null
    }
}