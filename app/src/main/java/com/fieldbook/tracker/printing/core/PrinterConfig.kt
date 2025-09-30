package com.fieldbook.tracker.printing.core

data class PrinterConfig(
    val brand: PrinterBrand,
    val deviceName: String? = null,      // e.g., "BRADY-M211"
    val deviceAddress: String? = null    // optional: MAC (Zebra often uses this)
)