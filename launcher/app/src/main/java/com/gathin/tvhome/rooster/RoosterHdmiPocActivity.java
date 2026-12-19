package com.gathin.tvhome.rooster;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal, D-pad-friendly HDMI Setup Screen.
 * Pick the console's HDMI port once — Unlock & Start automatically restore it.
 */
public class RoosterHdmiPocActivity extends Activity {
    private SecureDeviceStore secureStore;
    private LinearLayout hdmiListContainer;
    private TextView selectedText;
    private String selectedInputId = "";
    private Button firstFocusButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        secureStore = new SecureDeviceStore(this);
        selectedInputId = secureStore.getSelectedHdmiInputId();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#0B0C0F"));
        root.setPadding(dp(48), dp(28), dp(48), dp(28));

        TextView brand = new TextView(this);
        brand.setText("HDMI SETUP");
        brand.setTextColor(Color.parseColor("#F36B32"));
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setLetterSpacing(0.14f);
        brand.setGravity(Gravity.CENTER);
        root.addView(brand);

        selectedText = new TextView(this);
        selectedText.setTextColor(Color.parseColor("#A1A1AA"));
        selectedText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        selectedText.setGravity(Gravity.CENTER);
        selectedText.setPadding(0, dp(6), 0, dp(18));
        root.addView(selectedText);

        hdmiListContainer = new LinearLayout(this);
        hdmiListContainer.setOrientation(LinearLayout.VERTICAL);
        hdmiListContainer.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(hdmiListContainer, new LinearLayout.LayoutParams(
                dp(460),
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        populateHdmiInputs();

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        actions.setPadding(0, dp(20), 0, 0);

        Button btnTest = makeButton("Open HDMI", "#F36B32");
        btnTest.setOnClickListener(v -> {
            boolean ok = RoosterHdmiLauncher.launchLastOrDefaultHdmi(this, secureStore, selectedInputId);
            if (!ok) Toast.makeText(this, "No HDMI input found", Toast.LENGTH_SHORT).show();
        });
        actions.addView(btnTest);

        Button btnBack = makeButton("Back", "#27272A");
        btnBack.setOnClickListener(v -> finish());
        actions.addView(btnBack);

        root.addView(actions);
        setContentView(root);

        Button initial = firstFocusButton != null ? firstFocusButton : btnTest;
        initial.post(initial::requestFocus);
    }

    private void populateHdmiInputs() {
        hdmiListContainer.removeAllViews();
        firstFocusButton = null;

        TvInputManager tim = (TvInputManager) getSystemService(Context.TV_INPUT_SERVICE);
        List<TvInputInfo> hdmiInputs = new ArrayList<>();
        if (tim != null) {
            try {
                for (TvInputInfo info : tim.getTvInputList()) {
                    if (info != null && info.getType() == TvInputInfo.TYPE_HDMI) {
                        hdmiInputs.add(info);
                    }
                }
            } catch (Exception ignored) {}
        }

        if (hdmiInputs.isEmpty()) {
            selectedText.setText("No HDMI inputs detected");
            return;
        }

        if (selectedInputId == null || selectedInputId.isEmpty()) {
            selectedInputId = RoosterHdmiLauncher.resolveBestHdmiInputId(this, secureStore, "");
            secureStore.setSelectedHdmiInputId(selectedInputId);
        }

        for (int i = 0; i < hdmiInputs.size(); i++) {
            TvInputInfo info = hdmiInputs.get(i);
            String id = info.getId();
            boolean isSelected = id.equals(selectedInputId);
            boolean connected = false;
            try {
                connected = tim.getInputState(id) == TvInputManager.INPUT_STATE_CONNECTED;
            } catch (Exception ignored) {}

            CharSequence rawLabel = info.loadLabel(this);
            String label = (rawLabel != null && rawLabel.length() > 0) ? rawLabel.toString() : ("HDMI " + (i + 1));
            String rowText = label + (connected ? "  ·  Connected" : "") + (isSelected ? "  ✓" : "");

            Button rowBtn = makeButton(rowText, isSelected ? "#1F2937" : "#18181B");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            lp.setMargins(0, dp(5), 0, dp(5));
            rowBtn.setLayoutParams(lp);
            rowBtn.setGravity(Gravity.CENTER);
            rowBtn.setOnClickListener(v -> {
                selectedInputId = id;
                secureStore.setSelectedHdmiInputId(id);
                Toast.makeText(this, "Saved " + label, Toast.LENGTH_SHORT).show();
                populateHdmiInputs();
            });
            hdmiListContainer.addView(rowBtn);
            if (firstFocusButton == null) firstFocusButton = rowBtn;
        }

        selectedText.setText("Saved default used when unlocking TV");
    }

    private Button makeButton(String text, String hexColor) {
        Button b = new Button(this);
        b.setId(View.generateViewId());
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setFocusable(true);
        b.setFocusableInTouchMode(false);
        b.setClickable(true);

        int base = Color.parseColor(hexColor);
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(base);
        normal.setCornerRadius(dp(12));
        normal.setStroke(dp(2), Color.TRANSPARENT);

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(base);
        focused.setCornerRadius(dp(12));
        focused.setStroke(dp(3), Color.WHITE);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_pressed}, focused);
        states.addState(new int[]{}, normal);
        b.setBackground(states);

        b.setOnFocusChangeListener((v, hasFocus) -> v.animate()
                .scaleX(hasFocus ? 1.04f : 1.0f)
                .scaleY(hasFocus ? 1.04f : 1.0f)
                .setDuration(100L)
                .start());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(dp(8), 0, dp(8), 0);
        b.setLayoutParams(lp);
        b.setPadding(dp(24), dp(12), dp(24), dp(12));
        return b;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }
}
