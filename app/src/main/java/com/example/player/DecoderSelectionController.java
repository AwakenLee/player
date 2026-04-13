package com.example.player;

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;

import androidx.annotation.Nullable;

import java.util.Arrays;

public class DecoderSelectionController {

    private static final String TAG = "DecoderSelection";

    private final Context context;
    private final CodecManager codecManager;
    private final Spinner modeSpinner;
    private final Spinner specificSpinner;

    private boolean updatingSpecificSpinner;

    public DecoderSelectionController(
            Context context,
            CodecManager codecManager,
            Spinner modeSpinner,
            Spinner specificSpinner
    ) {
        this.context = context;
        this.codecManager = codecManager;
        this.modeSpinner = modeSpinner;
        this.specificSpinner = specificSpinner;
    }

    public void setup(SelectionCallback callback) {
        codecManager.collectVideoDecoderOptions();

        ArrayAdapter<String> modeAdapter = new ArrayAdapter<>(
                context,
                android.R.layout.simple_spinner_item,
                Arrays.asList(
                        context.getString(R.string.decoder_mode_default),
                        context.getString(R.string.decoder_mode_software),
                        context.getString(R.string.decoder_mode_specific)
                )
        );
        modeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modeSpinner.setAdapter(modeAdapter);

        ArrayAdapter<CodecManager.CodecOption> codecAdapter = new ArrayAdapter<>(
                context,
                android.R.layout.simple_spinner_item,
                codecManager.getVideoDecoderOptions()
        );
        codecAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        specificSpinner.setAdapter(codecAdapter);

        AdapterView.OnItemSelectedListener listener = new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateCodecSelection();
                updateSpecificDecoderEnabled();
                callback.onSelectionChanged(!updatingSpecificSpinner);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                updateCodecSelection();
                updateSpecificDecoderEnabled();
                callback.onSelectionChanged(!updatingSpecificSpinner);
            }
        };

        modeSpinner.setOnItemSelectedListener(listener);
        specificSpinner.setOnItemSelectedListener(listener);
        updateSpecificDecoderEnabled();
    }

    public void resetToFullDecoderList() {
        codecManager.resetToFullDecoderList();
        updateSpecificDecoderList();
    }

    public void refreshForSource(MediaProcessor.SourceProbeResult probeResult) {
        String previousCodecName = getSelectedCodecName();
        String decoderMimeType = probeResult.getDecoderMimeType();
        if (!TextUtils.isEmpty(decoderMimeType)) {
            Log.d(TAG, "Updating decoder list for sample MIME: " + decoderMimeType);
            codecManager.collectVideoDecoderOptionsForMimeType(decoderMimeType);
            codecManager.logSpecificDecoderOptions(decoderMimeType);
        } else {
            Log.d(TAG, "No video sample MIME found; using full decoder list");
            codecManager.collectVideoDecoderOptions();
        }

        updateSpecificDecoderList(previousCodecName);
        Log.d(TAG, "Updated decoder list with "
                + codecManager.getVideoDecoderOptions().size()
                + " options for decoder MIME: " + decoderMimeType);
    }

    public int getSelectedMode() {
        int selectedPosition = modeSpinner.getSelectedItemPosition();
        return selectedPosition < 0 ? CodecManager.DECODER_MODE_DEFAULT : selectedPosition;
    }

    @Nullable
    public String getSelectedCodecName() {
        Object selectedItem = specificSpinner.getSelectedItem();
        if (!(selectedItem instanceof CodecManager.CodecOption)) {
            return null;
        }
        return ((CodecManager.CodecOption) selectedItem).codecName;
    }

    public String describeSelectedDecoderMode() {
        return codecManager.describeSelectedDecoderMode(getSelectedMode(), getSelectedCodecName());
    }

    public void updateCodecSelection() {
        int selectedMode = getSelectedMode();
        String selectedCodecName = getSelectedCodecName();

        String modeName;
        switch (selectedMode) {
            case CodecManager.DECODER_MODE_SOFTWARE:
                modeName = "Software";
                break;
            case CodecManager.DECODER_MODE_SPECIFIC:
                modeName = "Specific (" + (selectedCodecName != null ? selectedCodecName : "none") + ")";
                break;
            case CodecManager.DECODER_MODE_DEFAULT:
            default:
                modeName = "Default";
                break;
        }

        Log.d(TAG, "Selected mode: " + modeName + ", Codec: " + selectedCodecName);
        codecManager.updateCodecSelection(selectedMode, selectedCodecName);
    }

    private void updateSpecificDecoderList() {
        updateSpecificDecoderList(null);
    }

    private void updateSpecificDecoderList(@Nullable String previousCodecName) {
        updatingSpecificSpinner = true;
        try {
            ArrayAdapter<CodecManager.CodecOption> adapter =
                    (ArrayAdapter<CodecManager.CodecOption>) specificSpinner.getAdapter();
            adapter.clear();
            adapter.addAll(codecManager.getVideoDecoderOptions());
            adapter.notifyDataSetChanged();
            restoreSelectedDecoder(previousCodecName);
        } finally {
            updatingSpecificSpinner = false;
        }
    }

    private void restoreSelectedDecoder(@Nullable String previousCodecName) {
        if (previousCodecName == null) {
            Log.d(TAG, "No previous codec to restore");
            return;
        }

        ArrayAdapter<CodecManager.CodecOption> adapter =
                (ArrayAdapter<CodecManager.CodecOption>) specificSpinner.getAdapter();
        for (int i = 0; i < adapter.getCount(); i++) {
            CodecManager.CodecOption option = adapter.getItem(i);
            if (option != null && previousCodecName.equals(option.codecName)) {
                Log.d(TAG, "Restoring selected decoder: " + previousCodecName
                        + " at position " + i);
                specificSpinner.setSelection(i);
                return;
            }
        }

        Log.d(TAG, "Could not find previous codec: " + previousCodecName
                + " in updated list");
    }

    private void updateSpecificDecoderEnabled() {
        boolean enabled = getSelectedMode() == CodecManager.DECODER_MODE_SPECIFIC;
        specificSpinner.setEnabled(enabled);
        specificSpinner.setAlpha(enabled ? 1f : 0.45f);
    }

    public interface SelectionCallback {
        void onSelectionChanged(boolean userVisibleChange);
    }
}
