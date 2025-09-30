package com.fieldbook.tracker.printing.core

import com.fieldbook.tracker.printing.brady.BradyLabelPrinter
import com.fieldbook.tracker.printing.zebra.ZebraLabelPrinter

object LabelPrinterFactory {
    fun create(brand: PrinterBrand): LabelPrinter = when (brand) {
        PrinterBrand.Brady -> BradyLabelPrinter()
        PrinterBrand.Zebra -> ZebraLabelPrinter() // wraps your existing Zebra path
    }
}