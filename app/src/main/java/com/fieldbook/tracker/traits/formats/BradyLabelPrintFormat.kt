package com.fieldbook.tracker.traits.formats

import com.fieldbook.tracker.R
import com.fieldbook.tracker.traits.formats.parameters.DetailsParameter
import com.fieldbook.tracker.traits.formats.parameters.NameParameter

class BradyLabelPrintFormat : TraitFormat(
    format = Formats.LABEL_PRINT,
    defaultLayoutId = R.layout.trait_label_print,
    layoutView = null,
    databaseName = "brady label print",
    nameStringResourceId = R.string.traits_format_bradylabelprint,
    iconDrawableResourceId = R.drawable.ic_trait_labelprint,
    stringNameAux = null,
    NameParameter(),
    DetailsParameter(),
)