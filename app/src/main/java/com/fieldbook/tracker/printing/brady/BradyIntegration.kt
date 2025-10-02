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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Brady helper for Field Book Integration:
 * - discover() with a simple chooser dialog (like Zebra's picker, but using live discovery)
 * - connect() to the selected device
 * - printBitmapCopies() using Brady SDK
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

    // Holds the selected physical media for the next Brady print job.
    private data class MediaSpec(
        val widthMm: Float,   // label length
        val heightMm: Float,  // label height
        val dpi: Int
    )

    // Set by applyMediaSize(...) before printing; read inside buildPrintingOptions(...)
    @Volatile
    private var pendingMediaSpec: MediaSpec? = null

    @Volatile
    private var cachedSupplyWidthIn: Double = 0.75      // across printhead (tape width)
    @Volatile
    private var cachedSupplyPrintableHeightIn: Double = 0.50  // printable height

    @JvmStatic fun supplyWidthInches(): Double = cachedSupplyWidthIn

    @JvmStatic fun supplyPrintableHeightInches(): Double = cachedSupplyPrintableHeightIn

    // Optional: expose a read+clear for use inside buildPrintingOptions(...)
    private fun consumePendingMediaSpec(): MediaSpec? {
        val spec = pendingMediaSpec
        pendingMediaSpec = null
        return spec
    }

    private fun updateSupplyFromDetails() {
        val det = details ?: return
        try {
            // M211 SDK reports these in inches
            val w = det.supplyWidth
            val h = det.supplyHeight

            if (w != null && w > 0.0) {
                cachedSupplyWidthIn = w
            }
            if (h != null && h > 0.0) {
                cachedSupplyPrintableHeightIn = h
            }

            try {
                Log.d(
                    TAG,
                    "updateSupplyFromDetails: supply width=${"%.3f".format(cachedSupplyWidthIn)} in, " +
                            "printable height=${"%.3f".format(cachedSupplyPrintableHeightIn)} in, " +
                            "preSized=${det.isSupplyPreSized}"
                )
            } catch (_: Throwable) { /* logging optional */
            }

        } catch (_: Throwable) {
            // leave cached values as-is on error
        }
    }

    private fun trySetCall(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // no-op if the property/method doesn't exist
        }
    }



    @JvmStatic
    fun currentDpi(): Int = try { details?.dotsPerInch ?: 203 } catch (_: Throwable) { 203 }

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
        val adapter = android.widget.ArrayAdapter(
            activity,
            android.R.layout.simple_list_item_single_choice,
            items
        )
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
        } catch (_: Throwable) {
        }

        val name = info.name ?: "(unknown)"
        broadcast(context, "status", "Brady: connecting to $name…", null, null, null)
        toast(context, "Brady: connecting to $name…")

        io.execute {
            try {
                val disc = discovery ?: PrinterDiscoveryFactory.getPrinterDiscovery(
                    appContext!!,
                    listOf(this)
                )

                // Prefer documented Context signature. If it throws, fall back to null.
                val det = try {
                    disc.connectToDiscoveredPrinter(
                        appContext, // 👈 use applicationContext
                        info,
                        java.util.Collections.singletonList(this as PrinterUpdateListener)
                    )
                } catch (first: Throwable) {
                    Log.w(
                        TAG,
                        "connect(Context, info, …) failed: ${first.message}; retry with null",
                        first
                    )
                    disc.connectToDiscoveredPrinter(
                        null,
                        info,
                        java.util.Collections.singletonList(this as PrinterUpdateListener)
                    )
                }

                details = det
                connected.set(true)
                updateSupplyFromDetails()
                // Persist DPI for better scaling
                try {
                    val dpi = det.dotsPerInch ?: 203
                    appContext!!.getSharedPreferences("printer_prefs", 0)
                        .edit().putInt("brady_dpi", dpi).apply()
                } catch (_: Throwable) {
                }

                val ok =
                    "Brady connected: ${det.printerName} (${det.printerModel}, ${det.dotsPerInch}dpi)"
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
                try {
                    discovery?.stopPrinterDiscovery()
                } catch (_: Throwable) {
                }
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

    private inline fun trySet(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
        }
    }

    private fun invokeIfExists(target: Any, name: String, vararg args: Any) {
        val types = args.map {
            when (it) {
                is Int -> Int::class.javaPrimitiveType
                is Float -> Float::class.javaPrimitiveType
                is Boolean -> Boolean::class.javaPrimitiveType
                is Double -> Double::class.javaPrimitiveType
                else -> it::class.java
            }
        }.toTypedArray()
        trySet {
            val m = target.javaClass.getMethod(name, *types)
            m.isAccessible = true
            m.invoke(target, *args)
        }
    }

    private fun applyPagePropertiesNoLeaderTrailer(opts: Any) {
        trySetCall {
            // Construct PageProperties from the SDK (class name per Brady AAR)
            val ppClass = Class.forName("com.bradysdk.api.printerconnection.PageProperties")
            val pp = ppClass.getDeclaredConstructor().newInstance()

            // Best-effort: zero the start position / leader, and disable trailers if present.
            // Try common setter names with different numeric types:
            invokeIfExists(pp, "setStartLabelPos", 0.0)   // Double
            invokeIfExists(pp, "setStartLabelPos", 0f)    // Float
            invokeIfExists(pp, "setStartLabelPos", 0)     // Int

            // If the SDK has trailer/leader toggles, try to turn them off:
            invokeIfExists(pp, "setAddLeader", false)
            invokeIfExists(pp, "setAddTrailer", false)
            invokeIfExists(pp, "setPrintTrailer", false)
            invokeIfExists(pp, "setDontPrintTrailer", true)

            // Some builds have explicit offsets:
            invokeIfExists(pp, "setLeaderLengthMm", 0.0)
            invokeIfExists(pp, "setTrailerLengthMm", 0.0)
            invokeIfExists(pp, "setLeaderLengthDots", 0)
            invokeIfExists(pp, "setTrailerLengthDots", 0)

            // Attach the PageProperties to PrintingOptions.
            // Common patterns seen in SDKs:
            invokeIfExists(opts, "setPageProperties", pp)
            invokeIfExists(opts, "setProperties", pp)
            // If a field is used instead of setter, you could reflect the field here, but
            // most builds expose a setter.
        }
    }


    private fun applyUdfPageProperties(
        opts: Any,
        subLabelWidthIn: Double,       // FEED length: 1.5 or 3.0
        subLabelHeightIn: Double,      // printed height across head (your override, ~0.63)
        leaderOffsetMm: Double = 0.0   // e.g., -10.0 to remove ~10 mm leader
    ) {
        trySetCall {
            // Classes and enums from your AAR
            val ppClass = Class.forName("com.bradysdk.printengine.udf.PageProperties")
            val procEnum =
                Class.forName("com.bradysdk.printengine.udf.enumerations.LabelProcessingDirection")
            val posEnum = Class.forName("com.bradysdk.printengine.udf.enumerations.StartLabelPos")
            val oriEnum = Class.forName("com.bradysdk.printengine.udf.enumerations.PageOrientation")

            val pp = ppClass.getDeclaredConstructor().newInstance()

            // sublabel cell = one “label” on continuous media
            invokeIfExists(pp, "setSubLabelWidth", subLabelWidthIn)   // inches
            invokeIfExists(pp, "setSubLabelHeight", subLabelHeightIn)  // inches

            // Zero left margin; topMargin compensates leader (convert mm → inches)
            val leaderIn = leaderOffsetMm / 25.4
            invokeIfExists(pp, "setLeftMargin", 0.0)
            invokeIfExists(pp, "setTopMargin", leaderIn)  // negative removes leader

            // Single cell per page/grid
            invokeIfExists(pp, "setHorizontalQty", 1)
            invokeIfExists(pp, "setVerticalQty", 1)
            invokeIfExists(pp, "setHorizontalGap", 0.0)
            invokeIfExists(pp, "setVerticalGap", 0.0)

            // Start top-left, horizontal processing, portrait (safe defaults)
            val HORIZONTAL = java.lang.Enum.valueOf(procEnum as Class<out Enum<*>>, "HORIZONTAL")
            val TOP_LEFT = java.lang.Enum.valueOf(posEnum as Class<out Enum<*>>, "TopLeft")
            val PORTRAIT = java.lang.Enum.valueOf(oriEnum as Class<out Enum<*>>, "Portrait")
            invokeIfExists(pp, "setProcessingDirection", HORIZONTAL)
            invokeIfExists(pp, "setLabelStartFlags", TOP_LEFT)
            invokeIfExists(pp, "setPageOrientation", PORTRAIT)

            // Attach to PrintingOptions (typical setter name on Brady SDK)
            invokeIfExists(opts, "setPageProperties", pp)
            // alternate fallback name in some builds:
            invokeIfExists(opts, "setProperties", pp)
        }
    }

    //Mapping Brady Size to physical dimensions
    @JvmStatic
    fun applyMediaSize(context: Context, widthMm: Float, heightMm: Float, dpi: Int) {
        // Cache for the next buildPrintingOptions(...) call
        pendingMediaSpec = MediaSpec(widthMm = widthMm, heightMm = heightMm, dpi = dpi)
    }


    /** Print a bitmap label. Assumes connect() succeeded. Emits broadcasts + toasts for status. */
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
                logPrinterAndSupply()

                updateSupplyFromDetails()

                val useDpi = currentDpi()

                // Pull pending mm spec that UI set via applyMediaSize(widthMm, heightMm, dpi)
                val spec = consumePendingMediaSpec()

                // 1) bitmapWidthInches (across printhead) comes from the OVERRIDE HEIGHT we rendered
                val bitmapWidthIn: Double = if (spec != null) {
                    (spec.heightMm / 25.4).also {
                        Log.d(TAG, "bitmapWidthIn (override height) = ${"%.3f".format(it)} in")
                    }
                } else {
                    // Fallback: use tape width if spec missing
                    val w = supplyWidthInches().let { if (it <= 0.0) 0.75 else it }
                    Log.d(TAG, "bitmapWidthIn fallback (tape width) = ${"%.3f".format(w)} in")
                    w
                }

                // 2) labelLengthInches (feed direction) comes from the LENGTH we rendered
                val labelLengthIn: Double = if (spec != null) {
                    (spec.widthMm / 25.4).also {
                        Log.d(TAG, "labelLengthIn (feed length) = ${"%.3f".format(it)} in")
                    }
                } else {
                    // Fallback infer from bitmap pixels + dpi
                    (bitmap.width.toDouble() / useDpi.toDouble()).also {
                        Log.d(TAG, "labelLengthIn fallback (from bitmap) = ${"%.3f".format(it)} in")
                    }
                }

                // Build options (copies, dpi), no size/scale flags needed now
                val opts = buildPrintingOptions(copies = total)

                applyPagePropertiesNoLeaderTrailer(opts)

                applyUdfPageProperties(
                    opts,
                    subLabelWidthIn = labelLengthIn,
                    subLabelHeightIn = bitmapWidthIn,
                    leaderOffsetMm = -10.0   // tune -8.0..-12.0 if your leader differs
                )

                // IMPORTANT: for M211 → print(context, bitmap, bitmapWidthInches, labelLengthInches, options, dontPrintTrailerFlag)
                det.print(
                    context,
                    bitmap,
                    bitmapWidthIn,   // across head (your override height in inches)
                    labelLengthIn,   // feed length in inches (1.5 or 3.0)
                    opts,
                    /* dontPrintTrailerFlag */ true
                )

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

    /** Disconnect (Brady will drop connection on its own after idle). */
    fun disconnect(context: Context) {
        try {
            details?.disconnect()
        } catch (_: Throwable) {
        }
        connected.set(false)
        details = null
        broadcast(context, "status", context.getString(R.string.brady_disconnected))
    }

    fun isConnected(): Boolean = connected.get()

    // ---- Discovery plumbing ----

    private var onDiscoveredChanged: (() -> Unit)? = null
    private fun setOnDiscoveredChanged(cb: () -> Unit) {
        onDiscoveredChanged = cb
    }

    private fun ensureDiscovery(context: Context) {
        if (discovery == null) {
            discovery = PrinterDiscoveryFactory.getPrinterDiscovery(
                context.applicationContext,
                listOf(this)
            )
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
                    Log.d(
                        TAG,
                        "discovery: found=${discovered.size} … ${discovered.map { it.name }}"
                    )
                }
            }, 3000L, 3000L)
            schedule(object : java.util.TimerTask() {
                override fun run() {
                    stopDiscovery()
                }
            }, 12000L)
        }
    }

    private fun stopDiscovery() {
        Log.d(TAG, "stopDiscovery(): stopping")
        try {
            discovery?.stopPrinterDiscovery()
        } catch (_: Throwable) {
        }
        discoveryTimer?.cancel()
        discoveryTimer = null
    }

    // ---- Interfaces ----
    override fun printerDiscoveryStarted() {
        Log.d(TAG, "printerDiscoveryStarted()")
    }

    override fun printerDiscoveryStopped() {
        Log.d(TAG, "printerDiscoveryStopped()")
    }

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
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        } else {
            // post to main
            android.os.Handler(looper).post {
                Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun needsBtConnectPerm(ctx: Context): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(
                    ctx,
                    android.Manifest.permission.BLUETOOTH_CONNECT
                ) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun logPrinterAndSupply() {
        val det = details ?: return
        try {
            Log.d(
                TAG,
                "Brady model=${det.printerModel} name=${det.printerName} connected=${connected.get()}"
            )
            Log.d(
                TAG,
                "DPI=${det.dotsPerInch}  Supply=${det.supplyName}  PreSized=${det.isSupplyPreSized}"
            )
            Log.d(
                TAG,
                "Supply dims: width=${det.supplyWidth} height=${det.supplyHeight} leftOff=${det.supplyLeftOffset} vertOff=${det.supplyVerticalOffset}"
            )
        } catch (_: Throwable) { /* ignore */
        }
    }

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
            } catch (_: Throwable) { /* try next */
            }
        }
    }

    private fun buildPrintingOptions(copies: Int = 1): com.bradysdk.api.printerconnection.PrintingOptions {
        val opts = com.bradysdk.api.printerconnection.PrintingOptions()
        trySetCall { opts.isCollated = false }
        trySetCall { opts.numberOfCopies = copies.coerceAtLeast(1) }
        try {
            trySetDpiOnOptions(opts, currentDpi())
        } catch (_: Throwable) {
        }
        return opts
    }
}