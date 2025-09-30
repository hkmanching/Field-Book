@file:Suppress("MissingPermission")

package com.fieldbook.tracker.printing.brady

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.bradysdk.printengine.printinginterface.PrinterDiscoveryFactory
import com.bradysdk.api.printerconnection.PrinterDetails
import com.bradysdk.api.printerdiscovery.DiscoveredPrinterInformation
import com.bradysdk.api.printerdiscovery.PrinterDiscovery
import com.bradysdk.api.printerdiscovery.ConnectionType
import com.bradysdk.api.printerdiscovery.PrinterDiscoveryListener
import com.bradysdk.api.printerconnection.PrinterProperties
import com.bradysdk.api.printerconnection.PrinterUpdateListener
import com.fieldbook.tracker.R
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import androidx.core.content.edit
import com.bradysdk.api.printerconnection.PrintingOptions

/**
 * One-stop Brady helper for Field Book:
 * - discover() with a simple chooser dialog (like Zebra's picker, but using live discovery)
 * - connect() to the selected device
 * - printBitmap() using Brady SDK
 * - broadcasts "printer_message" so existing UI reacts like Zebra
 */
object BradyIntegration : PrinterDiscoveryListener, PrinterUpdateListener {

    private const val TAG = "BradyIntegration"

    private var discovery: PrinterDiscovery? = null
    private val discovered = CopyOnWriteArrayList<DiscoveredPrinterInformation>()
    private val selected = AtomicReference<DiscoveredPrinterInformation?>()
    private val connected = AtomicBoolean(false)
    private var details: PrinterDetails? = null

    private val io = Executors.newSingleThreadExecutor()
    private var appContext: Context? = null

    // ---- Public API ----

    /** Start discovery and show a chooser dialog; returns via the dialog's positive button. */
    @JvmStatic
    fun pickDevice(activity: Activity, onPicked: (String) -> Unit) {
        appContext = activity.applicationContext

        if (needsBtConnectPerm(activity)) {
            toast(activity, activity.getString(R.string.bluetooth_permission_needed))
            return
        }

        ensureDiscovery(activity)
        discovered.clear()

        // Start discovery before showing the dialog (so the list fills fast)
        startDiscovery()

        // Live-updating list
        val items = ArrayList<String>()
        val adapter = android.widget.ArrayAdapter(activity, android.R.layout.simple_list_item_single_choice, items)
        var selectedIndex = -1

        val dlg = AlertDialog.Builder(activity, R.style.AppAlertDialog)
            .setTitle(activity.getString(R.string.bluetooth_printer_choose_device_title))
            .setSingleChoiceItems(adapter, -1) { _, which -> selectedIndex = which }
            .setNegativeButton(android.R.string.cancel) { d, _ ->
                // We intentionally DO NOT stop discovery here; connect() may start immediately below.
                d.dismiss()
            }
            .setPositiveButton(android.R.string.ok) { d, _ ->
                // If the user never tapped a row but we discovered at least one, pick index 0.
                if (selectedIndex < 0 && discovered.isNotEmpty()) {
                    selectedIndex = 0
                }

                if (selectedIndex in discovered.indices) {
                    val info = discovered[selectedIndex]
                    selected.set(info)
                    val name = info.name ?: "(unknown)"
                    onPicked(name)
                    toast(activity, activity.getString(R.string.bluetooth_selected_device, name))

                    // 👉 Connect right away; DO NOT stop discovery yet (BLE often connects more reliably while scanning).
                    connect(activity.applicationContext)
                } else {
                    toast(activity, activity.getString(R.string.bluetooth_no_selection))
                }
                d.dismiss()
            }
            .create()

        dlg.show()

        // When the first item appears, preselect it so OK will work without a tap.
        setOnDiscoveredChanged {
            items.clear()
            items.addAll(discovered.map { labelFor(it) })
            adapter.notifyDataSetChanged()
            if (items.isNotEmpty() && selectedIndex < 0) {
                selectedIndex = 0
                dlg.listView?.setItemChecked(0, true)
            }
        }
    }

    @JvmStatic
    fun connect(context: Context) {
        appContext = context.applicationContext

        val info = selected.get()
        if (info == null) {
            val msg = context.getString(R.string.brady_no_device_selected)
            Log.w(TAG, "connect(): $msg")
            broadcast(context, "error", msg, null, null, null)
            toast(context, msg)
            return
        }

        // Don’t double-connect
        if (connected.get()) {
            val msg = context.getString(R.string.brady_already_connected)
            Log.d(TAG, "connect(): $msg")
            toast(context, msg)
            return
        }

        // Ensure discovery is running during connect (helps some BLE stacks)
        ensureDiscovery(context)
        try {
            discovery?.startBlePrinterDiscovery()
        } catch (_: Throwable) {}

        val name = info.name ?: "(unknown)"
        broadcast(context, "status", "Brady: connecting to $name…", null, null, null)
        toast(context, "Brady: connecting to $name…")

        io.execute {
            try {
                val disc = discovery ?: PrinterDiscoveryFactory.getPrinterDiscovery(appContext!!, listOf(this))

                // Prefer documented Context signature. If it throws, fall back to null.
                val det = try {
                    disc.connectToDiscoveredPrinter(
                        appContext, // 👈 use applicationContext
                        info,
                        java.util.Collections.singletonList(this as PrinterUpdateListener)
                    )
                } catch (first: Throwable) {
                    Log.w(TAG, "connect(Context, info, …) failed: ${first.message}; retry with null", first)
                    disc.connectToDiscoveredPrinter(
                        null,
                        info,
                        java.util.Collections.singletonList(this as PrinterUpdateListener)
                    )
                }

                details = det
                connected.set(true)

                // Persist DPI for better scaling
                try {
                    val dpi = det.dotsPerInch ?: 300
                    appContext!!.getSharedPreferences("printer_prefs", 0)
                        .edit().putInt("brady_dpi", dpi).apply()
                } catch (_: Throwable) {}

                val ok = "Brady connected: ${det.printerName} (${det.printerModel}, ${det.dotsPerInch}dpi)"
                Log.i(TAG, ok)
                broadcast(appContext!!, "connected", ok, null, null, null)
                toast(appContext!!, ok)
            } catch (t: Throwable) {
                val err = "Brady connection failed: ${t.javaClass.simpleName}: ${t.message}"
                Log.e(TAG, err, t)
                broadcast(appContext!!, "error", err, null, null, null)
                toast(appContext!!, err)
            } finally {
                // Now safe to stop discovery; connect has returned
                try { discovery?.stopPrinterDiscovery() } catch (_: Throwable) {}
            }
        }
    }

    private fun broadcast(
        context: Context,
        kind: String,
        message: String,
        plotId: String?,
        traitId: String?,
        traitFormat: String?
    ) {
        val intent = Intent("printer_message")
        intent.putExtra("kind", kind)
        intent.putExtra("message", message)
        if (!plotId.isNullOrEmpty()) intent.putExtra("plotId", plotId)
        if (!traitId.isNullOrEmpty()) intent.putExtra("traitId", traitId)
        if (!traitFormat.isNullOrEmpty()) intent.putExtra("traitFormat", traitFormat)
        LocalBroadcastManager.getInstance(context).sendBroadcast(intent)
    }

    /** Print a bitmap label. Assumes connect() succeeded. Emits broadcasts + toasts like Zebra. */
    fun printBitmap(context: Context, bitmap: Bitmap) {
        appContext = context.applicationContext
        val det = details
        if (det == null || !connected.get()) {
            broadcast(context, "error", context.getString(R.string.brady_not_connected))
            toast(context, context.getString(R.string.brady_not_connected))
            return
        }
        broadcast(context, "status", context.getString(R.string.brady_printing))
        toast(context, context.getString(R.string.brady_printing))
        val done = Intent("printer_message")
        done.putExtra("message", context.getString(R.string.printer_success))
        done.putExtra("numLabels", 1)

        io.execute {
            try {
                val opts = buildPrintingOptions(copies = 1)
                det.print(context, bitmap, opts, null)
                broadcast(context, "success", context.getString(R.string.printer_success))
                toast(context, context.getString(R.string.printer_success))
            } catch (t: Throwable) {
                broadcast(context, "error", "Brady print failed: ${t.message}")
                toast(context, "Brady print failed: ${t.message}")
                Log.e(TAG, "printBitmap", t)
            }
        }
    }

    @JvmStatic
    fun printBitmapCopies(
        context: Context,
        bitmap: Bitmap,
        copies: Int,
        plotId: String?,
        traitId: String?,
        traitFormat: String?
    ) {
        appContext = context.applicationContext
        val det = details
        if (det == null || !connected.get()) {
            broadcast(context, "error", context.getString(R.string.brady_not_connected))
            toast(context, context.getString(R.string.brady_not_connected))
            return
        }

        val total = copies.coerceAtLeast(1)
        broadcast(context, "status", context.getString(R.string.brady_printing))
        toast(context, context.getString(R.string.brady_printing))

        io.execute {
            try {
                val opts = buildPrintingOptions(copies = total)
                det.print(context, bitmap, opts, null)
                // One success toast + broadcast…
                toast(context, context.getString(R.string.printer_success))
                // …and ALSO the Zebra-compatible observation broadcast:
                val intent = Intent("printer_message").apply {
                    putExtra("message", context.getString(R.string.printer_success))
                    putExtra("numLabels", total)         // <— important
                    if (!plotId.isNullOrEmpty()) putExtra("plotId", plotId)
                    if (!traitId.isNullOrEmpty()) putExtra("traitId", traitId)
                    if (!traitFormat.isNullOrEmpty()) putExtra("traitFormat", traitFormat)
                }
                LocalBroadcastManager.getInstance(context).sendBroadcast(intent)
            } catch (t: Throwable) {
                broadcast(context, "error", "Brady print failed: ${t.message}")
                toast(context, "Brady print failed: ${t.message}")
                Log.e(TAG, "printBitmapCopies", t)
            }
        }
    }

    /** Optional disconnect (Brady will drop connection on its own after idle). */
    fun disconnect(context: Context) {
        try { details?.disconnect() } catch (_: Throwable) {}
        connected.set(false)
        details = null
        broadcast(context, "status", context.getString(R.string.brady_disconnected))
    }

    fun isConnected(): Boolean = connected.get()

    // ---- Discovery plumbing ----

    private var onDiscoveredChanged: (() -> Unit)? = null
    private fun setOnDiscoveredChanged(cb: () -> Unit) { onDiscoveredChanged = cb }

    private fun ensureDiscovery(context: Context) {
        if (discovery == null) {
            discovery = PrinterDiscoveryFactory.getPrinterDiscovery(context.applicationContext, listOf(this))
        }
    }

    private var discoveryTimer: java.util.Timer? = null

    private fun startDiscovery() {
        Log.d(TAG, "startDiscovery(): begin")
        try {
            // Try both paths — some printers only show up on one
            discovery?.startBlePrinterDiscovery()
            //discovery?.startBluetoothPrinterDiscovery(true)  // paired classic only (more stable)
            //discovery?.startBluetoothPrinterDiscovery(false) // plus unpaired (wider net)
            // Optional: discovery?.startWifiPrinterDiscovery()
        } catch (t: Throwable) {
            Log.e(TAG, "startDiscovery():", t)
        }

        // Keep discovery open for ~12s, log progress every 3s
        discoveryTimer?.cancel()
        discoveryTimer = java.util.Timer().apply {
            schedule(object : java.util.TimerTask() {
                override fun run() {
                    Log.d(TAG, "discovery: found=${discovered.size} … ${discovered.map { it.name }}")
                }
            }, 3000L, 3000L)
            schedule(object : java.util.TimerTask() {
                override fun run() { stopDiscovery() }
            }, 12000L)
        }
    }

    private fun stopDiscovery() {
        Log.d(TAG, "stopDiscovery(): stopping")
        try { discovery?.stopPrinterDiscovery() } catch (_: Throwable) {}
        discoveryTimer?.cancel()
        discoveryTimer = null
    }

    // ---- Interfaces ----
    override fun printerDiscoveryStarted() { Log.d(TAG, "printerDiscoveryStarted()") }
    override fun printerDiscoveryStopped() { Log.d(TAG, "printerDiscoveryStopped()") }

    override fun printerDiscovered(printer: DiscoveredPrinterInformation?) {
        if (printer == null) return
        Log.d(TAG, "printerDiscovered(): name=${printer.name} type=${printer.connectionType}")
        if (discovered.any { it.name == printer.name && it.connectionType == printer.connectionType }) return
        discovered.add(printer)
        onDiscoveredChanged?.invoke()
    }

    override fun printerRemoved(printer: DiscoveredPrinterInformation?) {
        if (printer == null) return
        Log.d(TAG, "printerRemoved(): name=${printer.name} type=${printer.connectionType}")
        discovered.removeAll { it.name == printer.name && it.connectionType == printer.connectionType }
        onDiscoveredChanged?.invoke()
    }

    override fun PrinterUpdate(changed: MutableList<PrinterProperties>?) {
        // Could surface detailed status here if needed.
    }

    // ---- Utils ----
    private fun labelFor(p: DiscoveredPrinterInformation): String {
        val type = when (p.connectionType) {
            ConnectionType.BLE -> "BLE"
            ConnectionType.Bluetooth -> "BT"
            ConnectionType.Wifi -> "Wi-Fi"
            else -> "?"
        }
        return "${p.name ?: "(unknown)"} [$type]"
    }

    private fun broadcast(context: Context, kind: String, message: String) {
        val intent = Intent("printer_message")
        intent.putExtra("kind", kind)
        intent.putExtra("message", message)
        LocalBroadcastManager.getInstance(context).sendBroadcast(intent)
    }

    private fun toast(context: Context, msg: String) {
        val app = context.applicationContext
        val looper = android.os.Looper.getMainLooper()
        if (android.os.Looper.myLooper() == looper) {
            // already on main
            android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_SHORT).show()
        } else {
            // post to main
            android.os.Handler(looper).post {
                android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun needsBtConnectPerm(ctx: Context): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.BLUETOOTH_CONNECT) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    // Get printer DPI from PrinterDetails if available; fall back to 300
    private fun currentDpi(): Int =
        try { details?.getDotsPerInch() ?: 300 } catch (_: Throwable) { 300 }

    private fun trySetDpiOnOptions(opts: Any, dpi: Int) {
        val c = opts.javaClass
        val setters = arrayOf(
            "setDotsPerInch",
            "setDpi",
            "setPrinterDpi",
            "setPrinterDPI",
            "setResolutionDpi",
            "setResolutionDPI"
        )
        for (name in setters) {
            try {
                val m = c.getMethod(name, Int::class.javaPrimitiveType)
                m.invoke(opts, dpi)
                return
            } catch (_: Throwable) { /* try next */ }
        }
    }


//    private fun buildPrintingOptions(
//        dpi: Int = try { details?.getDotsPerInch() ?: 300 } catch (_: Throwable) { 300 },
//        copies: Int = 1
//    ): com.bradysdk.api.printerconnection.PrintingOptions {
//        return com.bradysdk.api.printerconnection.PrintingOptions().apply {
//            try { this.isCollated = false } catch (_: Throwable) {}
//            try { this.numberOfCopies = copies.coerceAtLeast(1) } catch (_: Throwable) {}
//            try { this.dotsPerInch = dpi } catch (_: Throwable) {}
//            // try { this.isAutoRotate = true } catch (_: Throwable) {}
//            // try { this.isScaleToFit = true } catch (_: Throwable) {}
//            //try { this.printQuality =
//            //    com.bradysdk.api.printerconnection.PrintQuality.Normal } catch (_: Throwable) {}
//        }
//    }

    private fun buildPrintingOptions(copies: Int = 1): com.bradysdk.api.printerconnection.PrintingOptions {
        val opts = com.bradysdk.api.printerconnection.PrintingOptions()
        // Collation / copies (names vary between SDKs, so we use property access which calls setters)
        try { opts.isCollated = false } catch (_: Throwable) {}
        try { opts.numberOfCopies = copies.coerceAtLeast(1) } catch (_: Throwable) {}

        // DPI (optional; only if a setter exists in this SDK build)
        try { trySetDpiOnOptions(opts, currentDpi()) } catch (_: Throwable) {}

        // Quality / fit (only if present in your SDK)
        //try { opts.isAutoRotate = true } catch (_: Throwable) {}
        //try { opts.isScaleToFit = true } catch (_: Throwable) {}
        //try { opts.printQuality = com.bradysdk.api.printerconnection.PrintQuality.Normal } catch (_: Throwable) {}

        return opts
    }

    @JvmStatic
    fun setSelectedByName(name: String) {
        // Try an exact match among whatever we’ve found so far
        val match = discovered.firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (match != null) {
            selected.set(match)
        } else {
            // Force a re-scan for 5s to find the chosen name
            val ctx = appContext ?: return
            ensureDiscovery(ctx)
            discovered.clear()
            startDiscovery()
            io.execute {
                Thread.sleep(5000)
                val match2 = discovered.firstOrNull { it.name.equals(name, ignoreCase = true) }
                selected.set(match2)
                stopDiscovery()
            }
        }
    }
}