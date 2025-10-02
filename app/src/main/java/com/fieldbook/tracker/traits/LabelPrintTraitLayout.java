package com.fieldbook.tracker.traits;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.AttributeSet;
import android.util.Log;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.Toast;
import android.graphics.Bitmap;

import androidx.annotation.IdRes;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.appcompat.app.AlertDialog;

import com.fieldbook.tracker.R;
import com.fieldbook.tracker.activities.CollectActivity;
import com.fieldbook.tracker.objects.TraitObject;
import com.fieldbook.tracker.preferences.GeneralKeys;
import com.fieldbook.tracker.utilities.BluetoothChooseCallback;
import com.fieldbook.tracker.utilities.BluetoothUtil;
import com.fieldbook.tracker.utilities.Constants;
import com.fieldbook.tracker.printing.brady.BradyIntegration;
import com.fieldbook.tracker.printing.brady.BradyLabelRenderer;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.button.MaterialButton;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Locale;

public class LabelPrintTraitLayout extends BaseTraitLayout {

    private static final String TAG = LabelPrintTraitLayout.class.getSimpleName();

    // Change to generic Label Print
    static public String type = "zebra label print";

    // Added to allow for user to select and store printer brand
    private static final String PRINTER_PREFS = "printer_prefs";
    private static final String KEY_BRAND = "brand";

    // Per-brand stored selections for label sizes
    private static final String PREF_SIZE_ZEBRA = "SIZE_ZEBRA";
    private static final String PREF_SIZE_BRADY = "SIZE_BRADY";

    // Brady Size Options - can modify easily here to add different cartridges
    private static final String[] BRADY_LABEL_SIZES = new String[] {
            "0.75\" x 1.26\"",   // 32 mm
            "0.75\" x 2.36\""    // 60 mm
    };

    private String[] options;
    private String[] labelCopiesArray;
    private String[] labelSizeArray;
    
    private String simpleSmall;
    private String detailedSmall;
    private String simpleLarge;
    private String detailedLarge;
    private ArrayList<String> optionsList;
    // private ArrayAdapter<String> sizeArrayAdapter;
    private ArrayAdapter<String> fieldArrayAdapter;
    private ArrayAdapter<String> copiesArrayAdapter;

    private Spinner labelsize;
    private Spinner textfield1;
    private Spinner textfield2;
    private Spinner textfield3;
    private Spinner textfield4;
    private Spinner barcodefield;
    private Spinner labelcopies;

    private FloatingActionButton connectPrinter;
    private ImageView labelPreview;

    private FloatingActionButton printLabel;
    private MaterialButton choosePrinter;

    private BluetoothUtil mBluetoothUtil;

    private Activity mActivity = null;

    public void registerReceiver() {
        Log.d(TAG, "Registering mPrinterMessageReceiver");
        LocalBroadcastManager.getInstance(getContext()).registerReceiver(mPrinterMessageReceiver,
                new IntentFilter("printer_message"));
    }

    public void unregisterReceiver() {
        Log.d(TAG, "Unregistering mPrinterMessageReceiver");
        LocalBroadcastManager.getInstance(getContext()).unregisterReceiver(mPrinterMessageReceiver);
    }

    public LabelPrintTraitLayout(Context context) { super(context); }

    public LabelPrintTraitLayout(Context context, AttributeSet attrs) { super(context, attrs); }

    public LabelPrintTraitLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public void setNaTraitsText() {
    }

    @Override
    public String type() {
        return "zebra label print";
    }

    @Override
    public int layoutId() {
        return R.layout.trait_label_print;
    }



    /** Grant Bluetooth Permissions */
    private boolean checkPermissions(Activity act) {

        boolean granted = false;

        if (act != null) {

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                boolean scan = PackageManager.PERMISSION_GRANTED == ContextCompat.checkSelfPermission(act,
                        android.Manifest.permission.BLUETOOTH_SCAN);
                boolean connect = PackageManager.PERMISSION_GRANTED == ContextCompat.checkSelfPermission(act,
                        android.Manifest.permission.BLUETOOTH_CONNECT);
                if (scan && connect) {
                    granted = true;
                } else {
                    ActivityCompat.requestPermissions(act, new String[] { android.Manifest.permission.BLUETOOTH_CONNECT,
                            android.Manifest.permission.BLUETOOTH_SCAN }, Constants.PERM_REQ);
                }
            } else {
                boolean admin = PackageManager.PERMISSION_GRANTED == ContextCompat.checkSelfPermission(act,
                        android.Manifest.permission.BLUETOOTH_ADMIN);
                boolean bluetooth = PackageManager.PERMISSION_GRANTED == ContextCompat.checkSelfPermission(act,
                        android.Manifest.permission.BLUETOOTH);
                boolean fine = PackageManager.PERMISSION_GRANTED == ContextCompat.checkSelfPermission(act,
                        android.Manifest.permission.ACCESS_FINE_LOCATION);
                boolean coarse = PackageManager.PERMISSION_GRANTED == ContextCompat.checkSelfPermission(act,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION);
                if (admin && bluetooth && fine && coarse) {
                    granted = true;
                } else {
                    ActivityCompat.requestPermissions(act, new String[] {
                            android.Manifest.permission.BLUETOOTH_ADMIN,
                            android.Manifest.permission.BLUETOOTH,
                            android.Manifest.permission.ACCESS_FINE_LOCATION,
                            android.Manifest.permission.ACCESS_COARSE_LOCATION }, Constants.PERM_REQ);
                }
            }
        }

        return granted;
    }

    /**
     * The PrintThread class sends messages to this receiver.
     * When a message is found, it will show the message as a toast.
     * If the print was successful it will be saved to the db.
     */
    private final BroadcastReceiver mPrinterMessageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {

            if (intent != null && intent.getExtras() != null) {

                String message = intent.getExtras().getString("message");
                int numLabels = intent.getExtras().getInt("numLabels", 0);
                String plotId = intent.getExtras().getString("plotId");
                String traitId = intent.getExtras().getString("traitId");
                String traitFormat = intent.getExtras().getString("traitFormat");

                if (message != null) {

                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show();

                }

                if (numLabels > 0 && plotId != null && traitId != null) {
                    String labelNumber = String.valueOf(numLabels);
                    CollectActivity activity = (CollectActivity) getContext();
                    activity.insertPrintObservation(plotId, traitId, traitFormat, labelNumber);
                    activity.refreshRepeatedValuesToolbarIndicator();
                }

            }
        }
    };


    /** Operation for choosing printer brand */
    private void setBrand(String brand) {
        // Persist selected brand
        SharedPreferences sp = getContext().getSharedPreferences(PRINTER_PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = sp.edit();
        ed.putString(KEY_BRAND, brand);

        if ("Brady".equalsIgnoreCase(brand)) {
            // Switching TO Brady → clear Zebra’s saved device so Zebra will re-prompt if selected later
            // GeneralKeys.LABEL_PRINT_DEVICE_NAME is what Zebra uses
            getPrefs().edit().remove(GeneralKeys.LABEL_PRINT_DEVICE_NAME).apply();
        } else {
            // Switching TO Zebra → clear Brady’s cached selections so Brady will re-prompt if selected later
            ed.remove("printer_device_name"); // display name stored for Brady
            ed.remove("printer_mac");         // just in case we move to storing MAC for Brady
            ed.remove("brady_dpi");           // DPI cached on connect
            try {
                // Drop any in-memory Brady connection
                com.fieldbook.tracker.printing.brady.BradyIntegration.INSTANCE.disconnect(getContext());
            } catch (Throwable ignore) { /* no-op if class not present */ }
        }

        ed.apply();
        updateChoosePrinterButton();

        // Quick confirmation toast
        Toast.makeText(
                getContext(),
                getContext().getString(
                        R.string.printer_brand_selected,
                        "Brady".equalsIgnoreCase(brand)
                                ? getContext().getString(R.string.printer_brand_brady)
                                : getContext().getString(R.string.printer_brand_zebra)
                ),
                Toast.LENGTH_SHORT
        ).show();
    }

    /** Get brand from prefs */
    private String getBrand() {
        return getContext().getSharedPreferences(PRINTER_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_BRAND, "Zebra");
    }

    /** Used later to trigger print path */
    private boolean isBrady() {
        return "Brady".equalsIgnoreCase(getBrand());
    }

    /** UI - update button indicating current printer choice */
    private void updateChoosePrinterButton() {
        if (choosePrinter != null) {
            String display = getContext().getString(
                    R.string.printer_brand_selected,
                    isBrady() ? getContext().getString(R.string.printer_brand_brady)
                            : getContext().getString(R.string.printer_brand_zebra)
            );
            choosePrinter.setText(display);
        }
    }

    /** Set Brady as Brand and save to prefs */
    private void setBrandBradyAndSaveName(String deviceName) {
        android.content.SharedPreferences sp =
                getContext().getSharedPreferences("printer_prefs", android.content.Context.MODE_PRIVATE);
        sp.edit()
                .putString("brand", "Brady")
                .putString("printer_device_name", deviceName)
                .apply();
    }

    // Highlighting section where Brand-aware size helpers are

    /** Return the size options for the current brand. */
    private String[] getSizeOptionsForCurrentBrand() {
        return isBrady() ? BRADY_LABEL_SIZES : labelSizeArray; // Zebra uses existing labelSizeArray
    }

    /** Return the per-brand preference key for saving the selected size. */
    private String getSizePrefKeyForCurrentBrand() {
        return isBrady() ? PREF_SIZE_BRADY : PREF_SIZE_ZEBRA;
    }

    /** Persist the selected size under the current brand's key. */
    private void persistSelectedSizeForCurrentBrand(String sizeText) {
        getPrefs().edit().putString(getSizePrefKeyForCurrentBrand(), sizeText).apply();
    }

    /** Update the SIZE spinner for the current brand. */
    private void updateSizeSpinnerForCurrentBrand() {
        // Make sure the spinner exists
        ensureViewsBound();
        if (labelsize == null || getContext() == null) {
            // Can't proceed safely yet; return quietly
            return;
        }

        String[] sizes = getSizeOptionsForCurrentBrand();

        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                getContext(),
                R.layout.custom_spinner_layout,
                sizes
        );
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);


        // Set adapter & restore selection (listeners run on UI thread in these callbacks)
        labelsize.setAdapter(adapter);

        String saved = getPrefs().getString(getSizePrefKeyForCurrentBrand(), sizes.length > 0 ? sizes[0] : "");
        int pos = adapter.getPosition(saved);
        if (pos < 0) pos = 0;
        labelsize.setSelection(pos, false);

        // Update preview/template
        updateDetailedVisibilityForSelectedSize();
    }

    private void updateDetailedVisibilityForSelectedSize() {
        ensureViewsBound();
        if (labelPreview == null) return;

        Object sel = (labelsize != null) ? labelsize.getSelectedItem() : null;
        String sizeText = (sel == null) ? null : sel.toString();

        if (!isBrady()) {
            // === ZEBRA: legacy two-image behavior on background ===
            int zebraRes = resolveZebraTemplateDrawableRes(sizeText);

            if (zebraRes != 0) {
                // Clear any src so background shows exclusively
                labelPreview.setImageDrawable(null);
                labelPreview.setBackgroundResource(zebraRes);
                labelPreview.setVisibility(View.VISIBLE);
            } else {
                // Unknown size: hide
                labelPreview.setImageDrawable(null);
                labelPreview.setBackgroundResource(0);
                labelPreview.setVisibility(View.GONE);
            }

            // Ensure UI refresh
            labelPreview.requestLayout();
            labelPreview.invalidate();
            return;
        }

        // === BRADY: use src image; clear background ===
        int bradyRes = resolveBradyTemplateDrawableRes(sizeText);
        if (bradyRes != 0) {
            labelPreview.setBackgroundResource(0);
            labelPreview.setImageResource(bradyRes);
            labelPreview.setVisibility(View.VISIBLE);
        } else {
            labelPreview.setImageDrawable(null);
            labelPreview.setBackgroundResource(0);
            labelPreview.setVisibility(View.GONE);
        }
        labelPreview.requestLayout();
        labelPreview.invalidate();
    }

    private void migrateOldSizePrefIfPresent() {
        final String LEGACY_SIZE_KEY = "SIZE";
        if (getPrefs().contains(LEGACY_SIZE_KEY)) {
            String old = getPrefs().getString(LEGACY_SIZE_KEY, null);
            if (old != null && !old.isEmpty()) {
                // Seed both brands with the legacy value
                getPrefs().edit()
                        .putString(PREF_SIZE_ZEBRA, old)
                        .putString(PREF_SIZE_BRADY, old)
                        .remove(LEGACY_SIZE_KEY) // remove legacy key
                        .apply();
            } else {
                // remove empty legacy key
                getPrefs().edit().remove(LEGACY_SIZE_KEY).apply();
            }
        }
    }

    // Normalize: lowercase + remove spaces, underscores, hyphens, quotes
    // had issues with preview rendering after brand aware changes
    private String normKey(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.US).replaceAll("[\\s_\\-\\\"]+", "");
    }

    // Accepts many variants, e.g. "Detailed - Small", "detailedSmall", "DETAILED"
    private boolean isZebraDetailedSize(String sizeText) {
        String k = normKey(sizeText);
        // Exact variants commonly seen
        if (k.equals("detailedsmall") || k.equals("detailedlarge")) return true;
        // Generic catch-all: any option that contains "detailed"
        return k.contains("detailed");
    }

    // Accepts many variants, e.g. "Simple Large", "simple_large", "SIMPLE"
    private boolean isZebraSimpleSize(String sizeText) {
        String k = normKey(sizeText);
        if (k.equals("simplesmall") || k.equals("simplelarge")) return true;
        return k.contains("simple");
    }

    /** Map Zebra size text to the legacy two drawables; 0 if unknown. */
    private int resolveZebraTemplateDrawableRes(String sizeText) {
        if (isZebraDetailedSize(sizeText)) return R.drawable.label_detailed;
        if (isZebraSimpleSize(sizeText))   return R.drawable.label_simple;
        return 0;
    }


    private int resolveBradyTemplateDrawableRes(String sizeText) {
        String key = bradyKeyFromSizeText(sizeText);
        String resName = "label_template_brady_" + key; // e.g., label_template_brady_075x150
        int resId = getResources().getIdentifier(resName, "drawable", getContext().getPackageName());
        if (resId != 0) return resId;

        // Fallback to brand default, then generic default
        int brandDefault = getResources().getIdentifier("label_template_brady_default", "drawable", getContext().getPackageName());
        if (brandDefault != 0) return brandDefault;

        return getResources().getIdentifier("label_template_default", "drawable", getContext().getPackageName());
    }


    private void ensureViewsBound() {
        if (labelsize == null) {
            try {
                labelsize = findViewById(R.id.labelsize);
            } catch (Throwable ignore) { }
            if (labelsize == null && mActivity != null) {
                labelsize = mActivity.findViewById(R.id.labelsize);
            }
        }

        if (labelPreview == null) {
            try {
                View v = findViewById(R.id.labelPreview);
                if (v instanceof ImageView) {
                    labelPreview = (ImageView) v;
                }
            } catch (Throwable ignore) { }
            if (labelPreview == null && mActivity != null) {
                View v = mActivity.findViewById(R.id.labelPreview);
                if (v instanceof ImageView) {
                    labelPreview = (ImageView) v;
                }
            }
        }
    }

    // Map the visible Brady size text from the spinner to a normalized key used in drawable names.
    private String bradyKeyFromSizeText(String sizeText) {
        if (sizeText == null) return "default";
        String raw = sizeText.trim();

        // Exact matches first (your spinner strings)
        if (raw.equals("0.75\" x 1.26\"")) return "075x126";
        if (raw.equals("0.75\" x 2.36\"")) return "075x236";

        // Robust parsing for minor variants
        String k = raw.toLowerCase(Locale.US)
                .replace("×", "x")
                .replace("\"", "")
                .replace("inches", "")
                .replace("inch", "")
                .replace("in", "")
                .replace(" ", "");
        if (k.contains("0.75x1.26") || k.contains("1.26")) return "075x126";
        if (k.contains("0.75x2.36") || k.contains("2.36")) return "075x236";

        return "default";
    }


    // Map Brady size spinner text to physical mm (width = length; height = 0.75")
    private static final float INCH_TO_MM = 25.4f;

    private static class BradyDims {
        final float reqTotalMm; // requested TOTAL (includes leader)
        final float tapeHeightMm;
        BradyDims(float total, float h) { this.reqTotalMm = total; this.tapeHeightMm = h; }
    }

    // Mechanical leader we observe on M211 (tune if needed)
    private static final float BRADY_LEADER_MM = 10.0f;

    // Convert requested TOTAL length → effective FEED length
    private float effectiveFeedMm(float requestedTotalMm) {
        // Don't allow absurdly small jobs; 20 mm min is safe
        return Math.max(20.0f, requestedTotalMm - BRADY_LEADER_MM);
    }

    private BradyDims getBradyDimsForSize(String sizeText) {
        final float tapeHeightMm = 0.75f * INCH_TO_MM; // 19.05 mm
        if (sizeText == null) return new BradyDims(32.0f, tapeHeightMm);

        String s = sizeText.trim().toLowerCase(Locale.US)
                .replace("×", "x").replace("\"","").replace(" ", "");
        if (s.contains("0.75x1.26") || s.contains("1.26")) return new BradyDims(32.0f, tapeHeightMm);
        if (s.contains("0.75x2.36") || s.contains("2.36")) return new BradyDims(60.0f, tapeHeightMm);
        return new BradyDims(32.0f, tapeHeightMm);
    }

    private float bradyPrintedHeightMm(boolean isSmall) {
        if (isSmall) {
            return 0.75f * INCH_TO_MM; // 19.05 mm: allows 15mm QR + ~2.5mm text area
        } else {
            double tapeWidthIn = BradyIntegration.INSTANCE.supplyWidthInches(); // e.g., 0.75
            double overrideIn = tapeWidthIn * 0.90;
            return (float) (overrideIn * 25.4);
        }
    }

    // ---- Visibility helpers ----, messed up from brand-aware changes
    private @Nullable View findViewOrNull(@IdRes int id) {
        try { return mActivity.findViewById(id); } catch (Throwable t) { return null; }
    }

    private void setVisible(@Nullable View v, boolean visible) {
        if (v != null) v.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private String getSelectedSizeTextOrEmpty() {
        Object sel = (labelsize != null) ? labelsize.getSelectedItem() : null;
        return (sel == null) ? "" : sel.toString();
    }

    // MM-based checks so we never depend on the spinner text formatting
    private boolean isBradySmallSelected() {
        if (!isBrady()) return false;
        BradyDims dims = getBradyDimsForSize(getSelectedSizeTextOrEmpty());
        // small == 32 mm total in your current Brady config
        return Math.abs(dims.reqTotalMm - 32.0f) < 1.0f;
    }

    private boolean isBradyLongSelected() {
        if (!isBrady()) return false;
        BradyDims dims = getBradyDimsForSize(getSelectedSizeTextOrEmpty());
        // long == 60 mm total in your current Brady config
        return Math.abs(dims.reqTotalMm - 60.0f) < 1.0f;
    }

    private void setVisibleDeep(@IdRes int id, boolean visible) {
        View v = mActivity.findViewById(id);
        if (v != null) v.setVisibility(visible ? View.VISIBLE : View.GONE);
        // Also toggle immediate parent container (common pattern in this trait layout)
        if (v != null && v.getParent() instanceof View) {
            View parent = (View) v.getParent();
            parent.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * Toggle visibility of extra text fields and barcode based on brand + size.
     * Exact IDs provided:
     *   - textview2, textview3, textview4, barcodefield
     * We leave textview1 alone (always visible).
     */
    private void updateFieldRowsVisibilityForBrandAndSize() {
        if (isBrady()) {
            if (isBradySmallSelected()) {
                // Small Brady (32 mm): only text1 + barcode
                setVisibleDeep(R.id.textfield2,   false);
                setVisibleDeep(R.id.textfield3,   false);
                setVisibleDeep(R.id.textfield4,   false);
                setVisibleDeep(R.id.barcodefield, true);
                return;
            }
            if (isBradyLongSelected()) {
                // Long Brady (60 mm): text1 + text2 + text3 + barcode
                setVisibleDeep(R.id.textfield2,   true);
                setVisibleDeep(R.id.textfield3,   false);
                setVisibleDeep(R.id.textfield4,   false); // flip to true if you want a 4th line
                setVisibleDeep(R.id.barcodefield, true);
                return;
            }
            // Brady fallback (unknown size): minimal
            setVisibleDeep(R.id.textfield2,   false);
            setVisibleDeep(R.id.textfield3,   false);
            setVisibleDeep(R.id.textfield4,   false);
            setVisibleDeep(R.id.barcodefield, true);
            return;
        }

        // ZEBRA: preserve legacy simple/detailed logic by matching your Zebra labels exactly
        String size = getSelectedSizeTextOrEmpty();
        boolean isDetailed = size.equals(detailedSmall) || size.equals(detailedLarge);
        boolean isSimple   = size.equals(simpleSmall)   || size.equals(simpleLarge);

        if (isDetailed) {
            setVisibleDeep(R.id.textfield2,   true);
            setVisibleDeep(R.id.textfield3,   true);
            setVisibleDeep(R.id.textfield4,   true);
            setVisibleDeep(R.id.barcodefield, true);
        } else if (isSimple) {
            setVisibleDeep(R.id.textfield2,   false);   // legacy "simple" used a secondary
            setVisibleDeep(R.id.textfield3,   false);
            setVisibleDeep(R.id.textfield4,   false);
            setVisibleDeep(R.id.barcodefield, true);
        } else {
            // Unknown Zebra size → safe default
            setVisibleDeep(R.id.textfield2,   true);
            setVisibleDeep(R.id.textfield3,   true);
            setVisibleDeep(R.id.textfield4,   true);
            setVisibleDeep(R.id.barcodefield, true);
        }
    }


    @Override
    public void init(Activity act) {

        // Only change with Brady Integration is button choose printer brand

        ensureViewsBound();
        mActivity = act;

        connectPrinter = act.findViewById(R.id.connectPrinterButton);
        printLabel = act.findViewById(R.id.printLabelButton);
        // Adding choose printer button
        choosePrinter = act.findViewById(R.id.choosePrinterButton);
        updateChoosePrinterButton();

        mBluetoothUtil = new BluetoothUtil();
        Integer studyId = getPrefs().getInt(GeneralKeys.SELECTED_FIELD_ID, 0);
        String[] prefixTraits = getDatabase().getAllObservationUnitAttributeNames(studyId);
        optionsList = new ArrayList<>(Arrays.asList(prefixTraits));
        optionsList.add(0, getContext().getString(R.string.field_name_attribute));
        optionsList.add(getContext().getString(R.string.trait_layout_print_label_date_option));
        optionsList.add(getContext().getString(R.string.trait_layout_print_label_blank_option));
        options = new String[optionsList.size()];
        optionsList.toArray(options);

        fieldArrayAdapter = new ArrayAdapter<>(
                getContext(), R.layout.custom_spinner_layout, options);

        simpleSmall = "2\" x 1\" " + getContext().getString(R.string.trait_layout_print_label_simple_text);
        detailedSmall = "2\" x 1\" " + getContext().getString(R.string.trait_layout_print_label_detailed_text);
        simpleLarge = "3\" x 2\" " + getContext().getString(R.string.trait_layout_print_label_simple_text);
        detailedLarge = "3\" x 2\" " + getContext().getString(R.string.trait_layout_print_label_detailed_text);

        labelSizeArray = new String[]{simpleLarge, detailedLarge, simpleSmall, detailedSmall};
        labelPreview = act.findViewById(R.id.labelPreview);

        migrateOldSizePrefIfPresent();
        updateSizeSpinnerForCurrentBrand();


        labelCopiesArray = new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9", "10"};
        copiesArrayAdapter = new ArrayAdapter<>(
                getContext(), R.layout.custom_spinner_layout, labelCopiesArray);

        labelsize = act.findViewById(R.id.labelsize);
        textfield1 = act.findViewById(R.id.textfield);
        textfield2 = act.findViewById(R.id.textfield2);
        textfield3 = act.findViewById(R.id.textfield3);
        textfield4 = act.findViewById(R.id.textfield4);
        barcodefield = act.findViewById(R.id.barcodefield);
        labelcopies = act.findViewById(R.id.labelcopies);

        // labelsize.setAdapter(sizeArrayAdapter);
        labelsize.setEnabled(true);
        textfield1.setAdapter(fieldArrayAdapter);
        textfield2.setAdapter(fieldArrayAdapter);
        textfield3.setAdapter(fieldArrayAdapter);
        textfield4.setAdapter(fieldArrayAdapter);
        barcodefield.setAdapter(fieldArrayAdapter);
        labelcopies.setAdapter(copiesArrayAdapter);



        labelPreview.requestFocus();

        updateFieldRowsVisibilityForBrandAndSize();
    }

    @Override
    public void loadLayout() {
        super.loadLayout();

        try {

            // Change spinner visibility, label example image for detailed label option
            labelsize.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {


                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                    // Persist size under the current brand's key
                    String selectedSize = parent.getItemAtPosition(pos).toString();
                    persistSelectedSizeForCurrentBrand(selectedSize);

                    // Keep existing behavior
                    updateDetailedVisibilityForSelectedSize();
                    updateFieldRowsVisibilityForBrandAndSize();
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) { }

            });

            // Migrate old size pref if present on first run after update
            migrateOldSizePrefIfPresent();

            // change so size spinner updates when brand is chosen
            updateSizeSpinnerForCurrentBrand();
            labelsize.setEnabled(true);

            textfield1.setSelection(fieldArrayAdapter.getPosition(getPrefs().getString("TEXT", options[1])));
            textfield1.setEnabled(true);

            textfield2.setSelection(fieldArrayAdapter.getPosition(getPrefs().getString("TEXT2", options[2])));
            textfield2.setEnabled(true);

            textfield3.setSelection(fieldArrayAdapter.getPosition(getPrefs().getString("TEXT3", getContext().getString(R.string.trait_layout_print_label_date_option))));
            textfield3.setEnabled(true);

            textfield4.setSelection(fieldArrayAdapter.getPosition(getPrefs().getString("TEXT4", getContext().getString(R.string.field_name_attribute))));
            textfield4.setEnabled(true);

            barcodefield.setSelection(fieldArrayAdapter.getPosition(getPrefs().getString("BARCODE", getPrefs().getString(GeneralKeys.UNIQUE_NAME, ""))));
            barcodefield.setEnabled(true);

            labelcopies.setSelection(copiesArrayAdapter.getPosition(getPrefs().getString("COPIES", labelCopiesArray[0])));
            labelcopies.setEnabled(true);
            //endregion

        } catch(ArrayIndexOutOfBoundsException aobe) {

            String message = aobe.getLocalizedMessage();

            if (message != null) {

                Log.d("FieldBookError", message);

            } else {

                Log.d("FieldBookError", "Spinner adapter error in print label trait.");
            }

            aobe.printStackTrace();

        } catch (NullPointerException e) {

            String message = e.getLocalizedMessage();

            if (message != null) {

                Log.d("FieldBookError", message);

            } else {

                Log.d("FieldBookError", "Null pointer exception occurred when loading spinner data.");
            }

            e.printStackTrace();

        }

        // Action when choose printer button clicked
        choosePrinter.setOnClickListener(v -> {
            final String[] brands = new String[] {
                    getContext().getString(R.string.printer_brand_zebra),
                    getContext().getString(R.string.printer_brand_brady)
            };
            int checked = isBrady() ? 1 : 0;

            new AlertDialog.Builder(mActivity)
                    .setTitle(R.string.printer_brand_title)
                    .setSingleChoiceItems(brands, checked, null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, (dialog, whichButton) -> {
                        int sel = ((AlertDialog) dialog).getListView().getCheckedItemPosition();
                        if (sel < 0) sel = checked;

                        // Map UI selection to brand
                        String chosen = (sel == 1) ? "Brady" : "Zebra";

                        // 1) Persist the chosen brand (existing helper)
                        setBrand(chosen);

                        // 2) Rebuild the SIZE spinner for the newly selected brand
                        updateSizeSpinnerForCurrentBrand();

                        // 3)If other UI depends on brand+size
                        updateDetailedVisibilityForSelectedSize();
                        updateFieldRowsVisibilityForBrandAndSize();

                        // Feedback toast (existing behavior)
                        Toast.makeText(
                                getContext(),
                                getContext().getString(R.string.printer_brand_selected,
                                        (sel == 1)
                                                ? getContext().getString(R.string.printer_brand_brady)
                                                : getContext().getString(R.string.printer_brand_zebra)),
                                Toast.LENGTH_SHORT
                        ).show();
                    })
                    .show();
        });

        // Action when connect button clicked
        connectPrinter.setOnClickListener(view -> {
            Toast.makeText(getContext(), "Connect tapped", Toast.LENGTH_SHORT).show(); //adding for debugging issues with Brady connection
            android.util.Log.d("LabelPrintTraitLayout", "Connect tapped; isBrady=" + isBrady());

            // Double checking bluetooth permissions (more connection debugging)
            if (!checkPermissions(mActivity)) {
                Toast.makeText(getContext(), R.string.permission_ask_bluetooth, Toast.LENGTH_SHORT).show();
                return;
            }

            // Adding pop-up messages indicating the printer path based on printer chosen (checking correct paths triggered)
            // Also, stores device name based on path requirements (trying to leave Zebra functionality alone.
            if (isBrady()) {
                Toast.makeText(getContext(), "Using BRADY path", Toast.LENGTH_SHORT).show();
                BradyIntegration.INSTANCE.pickDevice(mActivity, pickedName -> {
                    setBrandBradyAndSaveName(pickedName);
                    BradyIntegration.INSTANCE.connect(getContext());
                    return kotlin.Unit.INSTANCE; // required for Java→Kotlin lambda
                });
            } else {
                Toast.makeText(getContext(), "Using ZEBRA path", Toast.LENGTH_SHORT).show();
                mBluetoothUtil.choose(getContext(), new BluetoothChooseCallback() {
                    @Override public void onDeviceChosen(String newDeviceName) {
                        saveDeviceNamePreference(newDeviceName);
                    }
                });
            }
        });

        /*j
         * This section handles print events. TODO: Create a label prototype based class. Move most of this logic to a function/class. chaneylc 8/26/2020
         * More info on prototyping: https://refactoring.guru/design-patterns/prototype
         */
        /* Modified to add Brady Integration with existing Zebra Logic */
        /* Action for Print Button */
        printLabel.setOnClickListener(view -> {

            // Double check Bluetooth Permissions
            if (!checkPermissions(mActivity)) {
                Toast.makeText(getContext(), R.string.permission_ask_bluetooth, Toast.LENGTH_SHORT).show();
                return;
            }

            // Build the label options (same as before)
            String size = labelsize.getSelectedItem().toString();
            String text1 = getValueFromSpinner(textfield1, options);
            String text2 = getValueFromSpinner(textfield2, options);
            String text3 = getValueFromSpinner(textfield3, options);
            String text4 = getValueFromSpinner(textfield4, options);
            String barcode = getValueFromSpinner(barcodefield, options);

            // Save label spinner prefs
            SharedPreferences.Editor ed = getPrefs().edit();
            ed.putString("SIZE", size);
            if (textfield1 != null && textfield1.getSelectedItem() != null) {
                ed.putString("TEXT", textfield1.getSelectedItem().toString());
            }
            if (textfield2 != null && textfield2.getSelectedItem() != null) {
                ed.putString("TEXT2", textfield2.getSelectedItem().toString());
            }
            if (textfield3 != null && textfield3.getSelectedItem() != null) {
                ed.putString("TEXT3", textfield3.getSelectedItem().toString());
            }
            if (textfield4 != null && textfield4.getSelectedItem() != null) {
                ed.putString("TEXT4", textfield4.getSelectedItem().toString());
            }
            if (barcodefield != null && barcodefield.getSelectedItem() != null) {
                ed.putString("BARCODE", barcodefield.getSelectedItem().toString());
            }
            if (labelcopies != null && labelcopies.getSelectedItem() != null) {
                ed.putString("COPIES", labelcopies.getSelectedItem().toString());
            }
            ed.apply();

            if (labelcopies == null) return;
            int copiespos = labelcopies.getSelectedItemPosition();

            /* Brady Printer Path */
            if (isBrady()) {
                if (!BradyIntegration.INSTANCE.isConnected()) {
                    Toast.makeText(getContext(), R.string.brady_not_connected, Toast.LENGTH_SHORT).show();
                    return;
                }

                // Resolve selection
                Object sel = (labelsize != null) ? labelsize.getSelectedItem() : null;
                String sizeText = (sel == null) ? "" : sel.toString();
                BradyDims dimsSel = getBradyDimsForSize(sizeText);

                // Determine which layout
                boolean isSmall = Math.abs(dimsSel.reqTotalMm - 32.0f) < 0.6f;
                boolean isLong  = Math.abs(dimsSel.reqTotalMm - 60.0f) < 0.6f;

                // EFFECTIVE FEED length (total - leader)
                float widthMmEffective = effectiveFeedMm(dimsSel.reqTotalMm);

                // Printed height across head (full height for small so QR can be ≥15 mm)
                float heightMm = bradyPrintedHeightMm(isSmall);

                int dpi = BradyIntegration.INSTANCE.currentDpi();

                // Build lines and QR data:
                // Small (32 total): rotate 90° left; QR big; one line under QR (text1)
                // Long (60 total):  QR left; line1 = QR content; line2 = text1; line3 = text2 (avoid duplicates)
                BradyLabelRenderer.LayoutStyle layout;
                String line1, line2, line3;
                String qrData;

                if (isSmall) {
                    layout = BradyLabelRenderer.LayoutStyle.STACKED_QR_TOP;
                    qrData = !barcode.isEmpty() ? barcode : (text1.isEmpty() ? " " : text1);
                    line1  = text1; // single line under the QR
                    line2  = "";
                    //line3  = "";
                } else {
                    layout = BradyLabelRenderer.LayoutStyle.SIDE_QR_LEFT;
                    boolean hasBarcode = !barcode.isEmpty();
                    qrData = hasBarcode ? barcode : (text1.isEmpty() ? " " : text1);

                    if (hasBarcode) {
                        line1 = text1;   // first line = QR content
                        line2 = text2;    // two additional lines:
                        //line3 = text3;    // (change to text3 if preferred)
                    } else {
                        line1 = text1;    // avoid duplicates if no barcode
                        line2 = text2;
                        //line3 = text3;
                    }
                }

                // Render — for small: rotate left 90°
                BradyLabelRenderer.Params params =
                        new BradyLabelRenderer.Params(
                                dpi,
                                /* widthMm (FEED) */ widthMmEffective,
                                /* heightMm       */ heightMm,
                                /* layout         */ layout,
                                /* rotateLeft90   */ isSmall,
                                /* forceSingleLine*/ true
                        );

                Bitmap bmp = BradyLabelRenderer.INSTANCE.render(line1, line2, qrData, params);

                // Tell integration the exact mm we rendered (so it prints inches 1:1 internally)
                BradyIntegration.INSTANCE.applyMediaSize(getContext(), widthMmEffective, heightMm, dpi);

                // TTS + copies
                String printing = getContext().getString(R.string.trait_print_label_success);
                triggerTts(printing);
                int copies = copiespos + 1;

                // Metadata (unchanged)
                CollectActivity activity = (CollectActivity) getContext();
                String plotId = activity.getRangeBox().getPlotID();
                TraitObject trait = activity.getCurrentTrait();

                BradyIntegration.INSTANCE.printBitmapCopies(
                        getContext(),
                        bmp,
                        copies,
                        plotId,
                        trait.getId(),
                        trait.getFormat()
                );

                return;
            } else {
                // ---- ZEBRA PATH (existing logic, unchanged) ----

                HashMap<String, String> labelSizes = new HashMap<>();
                labelSizes.put(labelSizeArray[0], "^XA^POI^PW609^LL0406^FO0,25^FB599,2,0,C,0^A0,size1,^FDtext1^FS^FO180,120^BQ,,sizeb^FDMA,barcode^FS^XZ");
                labelSizes.put(labelSizeArray[1], "^XA^POI^PW609^LL0406^FO0,25^FB599,2,0,C,0^A0,size1,^FDtext1^FS^FO30,120^BQ,,sizeb^FDMA,barcode^FS^FO260,140^FB349,2,0,C,0^A0,size2,^FDtext2^FS^FO260,270^FB349,2,0,C,0^A0,size3,^FDtext3^FS^FO260,320^FB349,2,0,C,0^A0,size4,^FDtext4^FS^XZ");
                labelSizes.put(labelSizeArray[2], "^XA^POI^PW406^LL0203^FO0,10^FB399,2,0,C,0^A0,size1,^FDtext1^FS^FO125,50^BQ,,sizeb^FDMA,barcode^FS^XZ");
                labelSizes.put(labelSizeArray[3], "^XA^POI^PW406^LL0203^FO15,50^BQ,,sizeb^FDMA,barcode^FS^FO0,10^FB406,1,0,C,0^A0,size1,^FDtext1^FS^FO155,60^FB250,1,0,C,0^A0,size2,^FDtext2^FS^FO155,130^FB250,1,0,C,0^A0,size3,^FDtext3^FS^FO155,155^FB250,1,0,C,0^A0,size4,^FDtext4^FS^XZ");

                int length = barcode.length();
                int barcode_size = 6;
                if (size.equals(detailedSmall)) {
                    barcode_size = 5 - (length / 15);
                } else if (size.equals(simpleLarge)) {
                    barcode_size = 10 - (length / 15);
                } else if (size.equals(detailedLarge)) {
                    barcode_size = 9 - (length / 15);
                }

                int dotsAvailable1, dotsAvailable2;
                if (size.equals(simpleSmall) || size.equals(detailedSmall)) {
                    dotsAvailable1 = 399; dotsAvailable2 = 250;
                } else {
                    dotsAvailable1 = 599; dotsAvailable2 = 349;
                }

                String size1 = Integer.toString(dotsAvailable1 * 3 / (text1.length() + 13));
                String size2 = Integer.toString(dotsAvailable2 * 2 / (text2.length() + 5));
                String size3 = Integer.toString(dotsAvailable2 * 2 / (text3.length() + 5));
                String size4 = Integer.toString(dotsAvailable2 * 2 / (text4.length() + 5));

                String labelData = labelSizes.get(size);
                if (labelData != null) {
                    labelData = labelData.replace("text1", text1)
                            .replace("text2", text2)
                            .replace("text3", text3)
                            .replace("text4", text4)
                            .replace("size1", size1)
                            .replace("size2", size2)
                            .replace("size3", size3)
                            .replace("size4", size4);
                    if (barcode.isEmpty()) {
                        labelData = labelData.replace("^BQ,,sizeb^FDMA,barcode^FS", "");
                    } else {
                        labelData = labelData.replace("barcode", barcode);
                    }
                    labelData = labelData.replace("sizeb", Integer.toString(barcode_size));
                }

                ArrayList<String> labels = new ArrayList<>();
                for (int j = 0; j <= copiespos; j++) {
                    labels.add(labelData);
                }

                String printing = getContext().getString(R.string.trait_print_label_success);
                triggerTts(printing);

                String printerName = getPrefs().getString(GeneralKeys.LABEL_PRINT_DEVICE_NAME, null);
                CollectActivity activity = (CollectActivity) getContext();
                String plotId = activity.getRangeBox().getPlotID();
                TraitObject trait = activity.getCurrentTrait();

                if (printerName == null) {
                    mBluetoothUtil.choose(getContext(), new BluetoothChooseCallback() {
                        @Override
                        public void onDeviceChosen(String newDeviceName) {
                            saveDeviceNamePreference(newDeviceName);
                            mBluetoothUtil.print(getContext(), newDeviceName, labels, plotId, trait);
                        }
                    });
                } else {
                    mBluetoothUtil.print(getContext(), printerName, labels, plotId, trait);
                }
            }
        });
    }

    private void saveDeviceNamePreference(String newDeviceName) {
        SharedPreferences.Editor editor = getPrefs().edit();
        editor.putString(GeneralKeys.LABEL_PRINT_DEVICE_NAME, newDeviceName);
        editor.apply();
    }

    @Override
    public void deleteTraitListener() {

    }

    /**
     * When the print button is clicked, this function is used to load label data from the UI.
     * @param spinner spinner view
     * @param options spinner adapter array items
     * @return String
     */
    public String getValueFromSpinner(Spinner spinner, String[] options) {
        SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd");
        Calendar calendar = Calendar.getInstance();

        String value = null;

        String item = (String) spinner.getSelectedItem();

        if (item != null) {
            if (item.equals(getContext().getString(R.string.trait_layout_print_label_date_option))) {
                value = dateFormat.format(calendar.getTime());
            } else if (item.equals(getContext().getString(R.string.field_name_attribute))) {
                value = getPrefs().getString(GeneralKeys.FIELD_FILE, "");
            } else if (item.equals(getContext().getString(R.string.trait_layout_print_label_blank_option))) {
                value = "";
            } else {
                int pos = spinner.getSelectedItemPosition();
                if (pos < options.length) {
                    value = getDatabase().getObservationUnitPropertyValues(options[pos], getCurrentRange().uniqueId);
                }
            }
        }
         /*
        Bug fix for v4.3.3. At times, this data might be null. If its null then replace with an empty string.
        Guessing it was from ConfigActivity.dt.getDropDownRange
        TODO: add messages that detect for empty strings and notify the user chaneylc 8/26/2020
         */
        if (value == null) return "";
        return value;
    }


}