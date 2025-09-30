package com.fieldbook.tracker.utilities

import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.util.Log
// import android.widget.RadioButton
// import android.widget.RadioGroup
import com.fieldbook.tracker.R
import com.fieldbook.tracker.objects.TraitObject

private const val TAG = "BluetoothUtil"

interface BluetoothChooseCallback {
    fun onDeviceChosen(deviceName: String)
}

/** Optional, non-breaking extension that also returns the device MAC address. */
interface BluetoothChooseCallbackWithAddress {
    fun onDeviceChosen(deviceName: String, deviceAddress: String?)
}

class BluetoothUtil {

    /**
     * Backward-compatible chooser: returns only the device name.
     * Internally uses the improved single-choice dialog.
     */
    fun choose(ctx: Context, callback: BluetoothChooseCallback) {
        chooseInternal(
            ctx = ctx,
            onChosen = { name, _ -> callback.onDeviceChosen(name) }
        )
    }

    /**
     * Overload that also returns the MAC address (if available).
     */
    fun choose(ctx: Context, callback: BluetoothChooseCallbackWithAddress) {
        chooseInternal(
            ctx = ctx,
            onChosen = { name, addr -> callback.onDeviceChosen(name, addr) }
        )
    }

    /**
     * Shows a single-choice dialog of PAired devices (by name).
     * - If no adapter: shows a friendly message.
     * - If no paired devices: shows a friendly message.
     * - Returns the chosen device via onChosen(name, address).
     */
    private fun chooseInternal(
        ctx: Context,
        onChosen: (deviceName: String, deviceAddress: String?) -> Unit
    ) {
        val adapter: BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) {
            // Bluetooth not available on this device
            safeMessageDialog(
                ctx,
                title = null,
                message = getStringOrFallback(ctx, R.string.bluetooth_not_available, "Bluetooth not available on this device.")
            )
            return
        }

        val paired: List<BluetoothDevice> = if (
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                ctx, android.Manifest.permission.BLUETOOTH_CONNECT
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            // Permission missing → return empty list or show a dialog
            emptyList()
        } else {
            adapter.bondedDevices?.toList().orEmpty()
        }
        if (paired.isEmpty()) {
            safeMessageDialog(
                ctx,
                title = null,
                message = getStringOrFallback(ctx, R.string.bluetooth_no_paired_printers, "No paired Bluetooth printers found.")
            )
            return
        }

        // Build a simple list of names (fallback to address if name is null)
        val names: Array<String> = paired.map { it.name ?: it.address ?: "(unknown)" }.toTypedArray()
        var selected = 0

        AlertDialog.Builder(ctx, R.style.AppAlertDialog)
            .setTitle(getStringOrFallback(ctx, R.string.bluetooth_printer_choose_device_title, "Choose a Bluetooth printer"))
            .setSingleChoiceItems(names, selected) { _, which -> selected = which }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val dev = paired.getOrNull(selected)
                val deviceName = dev?.name ?: dev?.address ?: ""
                val deviceAddr = dev?.address
                Log.d(TAG, "Selected Bluetooth Device: $deviceName ($deviceAddr)")
                onChosen(deviceName, deviceAddr)
            }
            .show()
    }

    /**
     * Sends ZPL commands to the Zebra printer using the existing PrintThread.
     * This keeps your current Zebra path untouched.
     */
    fun print(
        ctx: Context,
        printerName: String,
        labelCommand: List<String>,
        plotId: String,
        trait: TraitObject
    ) {
        Log.d(TAG, "Label ZPL: $labelCommand")
        if (labelCommand.isNotEmpty()) {
            Log.d(TAG, "Sending ZPL to $printerName")
            PrintThread(ctx, printerName).print(labelCommand, plotId, trait)
        } else {
            Log.w(TAG, "print() called with empty labelCommand; skipping")
        }
    }

    // --- helpers ---

    private fun safeMessageDialog(ctx: Context, title: String?, message: String) {
        AlertDialog.Builder(ctx, R.style.AppAlertDialog)
            .apply { if (!title.isNullOrBlank()) setTitle(title) }
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun getStringOrFallback(ctx: Context, resId: Int, fallback: String): String =
        try { ctx.getString(resId) } catch (_: Throwable) { fallback }
}