package com.fieldbook.tracker.utilities

import com.fieldbook.tracker.R
import java.util.Collections
import java.util.concurrent.Executors

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.bradysdk.api.printerdiscovery.ConnectionType
import com.bradysdk.api.printerdiscovery.DiscoveredPrinterInformation
import com.bradysdk.api.printerdiscovery.PrinterDiscovery
import com.bradysdk.api.printerdiscovery.PrinterDiscoveryListener
import com.bradysdk.printengine.printinginterface.PrinterDiscoveryFactory
import com.bradysdk.api.printerconnection.PrinterDetails
import com.bradysdk.api.printerconnection.PrinterProperties
import com.bradysdk.api.printerconnection.PrinterUpdateListener



class BradyPrinterTestActivity :
    AppCompatActivity(),
    PrinterDiscoveryListener,
    PrinterUpdateListener {

    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var btnConnect: Button
    private lateinit var btnDisconnect: Button
    private lateinit var chkBleOnly: CheckBox
    private lateinit var list: ListView
    private lateinit var txtStatus: TextView

    private lateinit var printerDiscovery: PrinterDiscovery
    private val discovered = mutableListOf<DiscoveredPrinterInformation>()
    private lateinit var adapter: ArrayAdapter<String>

    private var selectedIndex = -1
    private var printerDetails: PrinterDetails? = null

    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_brady_printer_test)

        btnStart = findViewById(R.id.btnStartDiscovery)
        btnStop = findViewById(R.id.btnStopDiscovery)
        btnConnect = findViewById(R.id.btnConnect)
        btnDisconnect = findViewById(R.id.btnDisconnect)
        chkBleOnly = findViewById(R.id.chkBleOnly)
        list = findViewById(R.id.listPrinters)
        txtStatus = findViewById(R.id.txtStatus)

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_single_choice, mutableListOf())
        list.choiceMode = ListView.CHOICE_MODE_SINGLE
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            selectedIndex = position
            btnConnect.isEnabled = true
        }

        btnStart.setOnClickListener {
            if (ensurePermissions()) startDiscovery()
        }
        btnStop.setOnClickListener { stopDiscovery() }
        btnConnect.setOnClickListener {
            val idx = selectedIndex
            if (idx in discovered.indices) connect(discovered[idx]) else
                Toast.makeText(this, "Select a printer first", Toast.LENGTH_SHORT).show()
        }
        btnDisconnect.setOnClickListener { disconnect() }

        // Create discovery with this Activity as listener
        printerDiscovery = PrinterDiscoveryFactory.getPrinterDiscovery(applicationContext, listOf(this))
    }


    override fun printerRemoved(printer: DiscoveredPrinterInformation?) {
        // Remove printer from our list if present
        printer ?: return
        val idx = discovered.indexOfFirst { it.name == printer.name && it.connectionType == printer.connectionType }
        if (idx >= 0) {
            discovered.removeAt(idx)
            runOnUiThread {
                adapter.remove(adapter.getItem(idx))
                adapter.notifyDataSetChanged()
                // Reset selection if we removed the selected one
                if (idx == selectedIndex) {
                    selectedIndex = -1
                    btnConnect.isEnabled = false
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        printerDiscovery.onResume()
    }
    override fun onPause() {
        super.onPause()
        printerDiscovery.onPause()
    }
    override fun onDestroy() {
        super.onDestroy()
        stopDiscovery()
        printerDiscovery.onDestroy()
        io.shutdownNow()
    }

    private fun ensurePermissions(): Boolean {
        val missing = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (check(Manifest.permission.BLUETOOTH_CONNECT)) missing.add(Manifest.permission.BLUETOOTH_CONNECT)
            if (check(Manifest.permission.BLUETOOTH_SCAN)) missing.add(Manifest.permission.BLUETOOTH_SCAN)
            if (check(Manifest.permission.ACCESS_FINE_LOCATION)) missing.add(Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            if (check(Manifest.permission.ACCESS_COARSE_LOCATION)) missing.add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (check(Manifest.permission.ACCESS_FINE_LOCATION)) missing.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 1001)
            false
        } else true
    }
    private fun check(p: String) =
        ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED

    private fun startDiscovery() {
        txtStatus.text = getString(R.string.brady_status_discovering)
        discovered.clear()
        adapter.clear()
        // BLE discovery (recommended for M211/M611)
        printerDiscovery.startBlePrinterDiscovery()
        // Optionally include BT Classic discovery
        if (!chkBleOnly.isChecked) {
            // include paired + nearby; set true to limit to paired only
            printerDiscovery.startBluetoothPrinterDiscovery(false)
        }
    }

    private fun stopDiscovery() {
        printerDiscovery.stopPrinterDiscovery()
        if (txtStatus.text.toString().contains("Discover")) {
            txtStatus.text = getString(R.string.brady_status_idle)
        }
    }

    private fun connect(info: DiscoveredPrinterInformation) {
        stopDiscovery()
        txtStatus.text = "Connecting to ${info.name}…"
        btnConnect.isEnabled = false

        val listeners = Collections.singletonList(this as PrinterUpdateListener)
        io.execute {
            try {
                val details = printerDiscovery.connectToDiscoveredPrinter(this@BradyPrinterTestActivity, info, listeners)
                runOnUiThread {
                    printerDetails = details
                    btnDisconnect.isEnabled = true
                    val name = details.printerName
                    val model = details.printerModel
                    val dpi = details.dotsPerInch
                    val supply = details.supplyName ?: "Unknown"
                    val batt = details.batteryLevelPercentage?.toString() ?: "?"
                    txtStatus.text = getString(R.string.brady_status_connected) +
                            "\n$name ($model, $dpi dpi)\nBattery: $batt%\nSupply: $supply"
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    txtStatus.text = "Connection failed: ${t.message ?: t.javaClass.simpleName}"
                    btnConnect.isEnabled = true
                }
            }
        }
    }

    private fun disconnect() {
        io.execute {
            try { printerDetails?.disconnect() } catch (_: Throwable) {}
            runOnUiThread {
                printerDetails = null
                btnDisconnect.isEnabled = false
                txtStatus.text = getString(R.string.brady_status_disconnected)
            }
        }
    }

    // Discovery callbacks
    override fun printerDiscoveryStarted() {}
    override fun printerDiscoveryStopped() {}
    override fun printerDiscovered(printer: DiscoveredPrinterInformation?) {
        printer ?: return
        // de-dupe
        if (discovered.any { it.name == printer.name && it.connectionType == printer.connectionType }) return
        discovered.add(printer)
        runOnUiThread {
            val label = "${printer.name}  [${when (printer.connectionType) {
                ConnectionType.BLE -> "BLE"; ConnectionType.Bluetooth -> "BT Classic"
                ConnectionType.Wifi -> "Wi-Fi"; else -> printer.connectionType?.toString() ?: "Unknown"
            }}]"
            adapter.add(label)
            adapter.notifyDataSetChanged()
        }
    }

    // Live status updates
    override fun PrinterUpdate(changed: MutableList<PrinterProperties>?) {
        // You can inspect properties here (e.g., disconnect). For now, keep UI minimal.
        // If needed, you could broadcast updates using LocalBroadcastManager similar to PrintThread.
    }


}