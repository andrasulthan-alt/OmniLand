package com.theglitchh.NothingLand.activities;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.MenuItem;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.theglitchh.NothingLand.R;
import com.theglitchh.NothingLand.core.SettingsCore;
import com.theglitchh.NothingLand.utils.CutoutPosition;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.slider.Slider;

import java.math.RoundingMode;
import java.text.DecimalFormat;

public class OverlayLayoutSettingActivity extends AppCompatActivity {
    SharedPreferences sharedPreferences;
    Slider h;
    TextView val_h;
    ShapeableImageView add_h;
    ShapeableImageView sub_h;

    Slider gap;
    TextView val_gap;
    ShapeableImageView add_gap;
    ShapeableImageView sub_gap;

    Slider x;
    TextView val_x;
    ShapeableImageView add_x;
    ShapeableImageView sub_x;

    Slider w;
    ShapeableImageView add_w;
    ShapeableImageView sub_w;

    Slider y;
    TextView val_y;
    ShapeableImageView add_y;
    ShapeableImageView sub_y;

    @SuppressLint("RestrictedApi")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        super.onCreate(savedInstanceState);
        setContentView(R.layout.overlay_layout_setting_activity);
        setSupportActionBar(findViewById(R.id.toolbar));
        assert getSupportActionBar() != null;
        getSupportActionBar().setDefaultDisplayHomeAsUpEnabled(true);
        sharedPreferences = getSharedPreferences(getPackageName(), MODE_PRIVATE);
        h = findViewById(R.id.seekbar_h);
        val_h = findViewById(R.id.val_h);
        add_h = findViewById(R.id.add_h);
        sub_h = findViewById(R.id.sub_h);

        gap = findViewById(R.id.seekbar_gap);
        val_gap = findViewById(R.id.val_gap);
        add_gap = findViewById(R.id.add_gap);
        sub_gap = findViewById(R.id.sub_gap);

        x = findViewById(R.id.seekbar_x);
        val_x = findViewById(R.id.val_x);
        add_x = findViewById(R.id.add_x);
        sub_x = findViewById(R.id.sub_x);

        w = findViewById(R.id.seekbar_w);
        add_w = findViewById(R.id.add_w);
        sub_w = findViewById(R.id.sub_w);
        val_w = findViewById(R.id.val_w);

        y = findViewById(R.id.seekbar_y);
        val_y = findViewById(R.id.val_y);

        add_y = findViewById(R.id.add_y);
        sub_y = findViewById(R.id.sub_y);
        // One step per tap, kept in range (the core also removes float drift).
        add_w.setOnClickListener(l -> step(w, "overlay_w", 1, 1f));
        sub_w.setOnClickListener(l -> step(w, "overlay_w", -1, 1f));
        add_h.setOnClickListener(l -> step(h, "overlay_h", 1, 1f));
        sub_h.setOnClickListener(l -> step(h, "overlay_h", -1, 1f));
        add_gap.setOnClickListener(l -> step(gap, "overlay_gap", 1, 1f));
        sub_gap.setOnClickListener(l -> step(gap, "overlay_gap", -1, 1f));
        add_y.setOnClickListener(l -> step(y, "overlay_y", 1, 0.1f));
        sub_y.setOnClickListener(l -> step(y, "overlay_y", -1, 0.1f));
        add_x.setOnClickListener(l -> step(x, "overlay_x", 1, 0.1f));
        sub_x.setOnClickListener(l -> step(x, "overlay_x", -1, 0.1f));

        y.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) onChange();
        });
        x.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) onChange();
        });
        h.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) onChange();
        });
        w.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) onChange();
        });
        gap.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) onChange();
        });

        // Same defaults as the island itself: centred on the front camera if the phone has one.
        SettingsCore.Layout stored = SettingsCore.layout(sharedPreferences, CutoutPosition.LEGACY_X, CutoutPosition.LEGACY_Y, false);
        float[] cutoutDefault = CutoutPosition.compute(this, stored.h);
        final float defaultX = cutoutDefault != null ? cutoutDefault[0] : CutoutPosition.LEGACY_X;
        final float defaultY = cutoutDefault != null ? cutoutDefault[1] : CutoutPosition.LEGACY_Y;
        // Values come back inside the sliders' ranges: a stored value outside them
        // made the slider throw and closed this screen.
        apply(SettingsCore.layout(sharedPreferences, defaultX, defaultY, false));
        updateTexts();
        findViewById(R.id.reset_btn).setOnClickListener(l -> {
            // The island's own defaults (83 x 40 dp, 50 dp gap, on the camera).
            apply(SettingsCore.layout(sharedPreferences, defaultX, defaultY, true));
            onChange();
        });

    }

    TextView val_w;

    private void apply(SettingsCore.Layout l) {
        gap.setValue(l.gap);
        w.setValue(l.w);
        h.setValue(l.h);
        x.setValue(l.x);
        y.setValue(l.y);
    }

    /** A +/- button: one step, kept inside the slider's range. */
    private void step(Slider s, String key, int direction, float fallbackStep) {
        Float next = SettingsCore.layoutStep(key, s.getValue(), direction);
        float v = next != null ? next : s.getValue() + direction * fallbackStep;
        s.setValue(Math.max(s.getValueFrom(), Math.min(s.getValueTo(), v)));
        onChange();
    }

    @SuppressLint("SetTextI18n")
    private void updateTexts() {
        DecimalFormat df = new DecimalFormat("##.##");
        df.setRoundingMode(RoundingMode.DOWN);
        val_gap.setText(df.format(gap.getValue()) + " dp");
        val_x.setText(df.format(x.getValue()) + " %");
        val_y.setText(df.format(y.getValue()) + " %");
        val_h.setText(df.format(h.getValue()) + " dp");
        val_w.setText(df.format(w.getValue()) + " dp");
    }

    private void onChange() {
        sharedPreferences.edit().putFloat("overlay_w", w.getValue()).apply();
        sharedPreferences.edit().putFloat("overlay_h", h.getValue()).apply();
        sharedPreferences.edit().putFloat("overlay_gap", gap.getValue()).apply();
        sharedPreferences.edit().putFloat("overlay_x", x.getValue()).apply();
        sharedPreferences.edit().putFloat("overlay_y", y.getValue()).apply();
        updateTexts();
        Intent intent = new Intent(getPackageName() + ".OVERLAY_LAYOUT_CHANGE");
        Bundle b = new Bundle();
        sharedPreferences.getAll().forEach((key, val) -> {
            if (val instanceof Float) {
                b.putFloat(key, (float) val);
            }
        });
        intent.putExtra("settings", b);
        com.theglitchh.NothingLand.utils.Broadcasts.send(this, intent);
    }

    private float pxToDp(int x) {
        DisplayMetrics displayMetrics = getResources().getDisplayMetrics();
        return x / (displayMetrics.xdpi / DisplayMetrics.DENSITY_DEFAULT);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
