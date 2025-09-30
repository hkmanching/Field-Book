package com.fieldbook.tracker.printing.core

import android.content.Context
import android.graphics.Bitmap

interface LabelPrinter {
    /** Non-blocking: returns immediately; progress via onStatus. */
    fun connect(context: Context, config: PrinterConfig, onStatus: (String) -> Unit, onConnected: () -> Unit, onError: (Throwable) -> Unit)

    /** Optional; no-op if impl auto-disconnects after print. */
    fun disconnect()

    fun isConnected(): Boolean

    /** Minimal “smoke test” print: render & send a simple label. */
    fun printTestLabel(context: Context, text: String, onStatus: (String) -> Unit, onDone: () -> Unit, onError: (Throwable) -> Unit)

    /** Optional convenience; some callers will pre-render the label. */
    fun printBitmap(context: Context, bitmap: Bitmap, onStatus: (String) -> Unit, onDone: () -> Unit, onError: (Throwable) -> Unit)
}