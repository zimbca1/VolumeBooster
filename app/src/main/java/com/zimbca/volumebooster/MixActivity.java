package com.zimbca.volumebooster;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MixActivity extends Activity {

    private static final String KEY_CUSTOM_LEVELS = "custom_levels";
    private static final String KEY_CUSTOM_BASS = "custom_bass";
    private static final String KEY_CUSTOM_VIRT = "custom_virt";

    private Mix.Bands bands;
    private Switch mixSwitch;
    private TextView mixStatus;
    private LinearLayout presetsRow;
    private final List<SeekBar> bandBars = new ArrayList<>();
    private final List<TextView> bandValues = new ArrayList<>();
    private SeekBar bassBar, virtBar;
    private TextView bassValue, virtValue;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable sendUpdate = () -> BoostService.send(this, BoostService.ACTION_UPDATE);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mix);

        bands = Mix.bands(this);
        mixSwitch = findViewById(R.id.mix_switch);
        mixStatus = findViewById(R.id.mix_status);
        presetsRow = findViewById(R.id.presets);

        findViewById(R.id.back).setOnClickListener(v -> finish());

        mixSwitch.setChecked(prefs().getBoolean(Mix.KEY_MIX_ENABLED, false));
        mixSwitch.setOnCheckedChangeListener((b, checked) -> {
            prefs().edit().putBoolean(Mix.KEY_MIX_ENABLED, checked).apply();
            updateStatus();
            pushNow();
        });

        buildBands();
        buildEffects();

        findViewById(R.id.reset).setOnClickListener(v -> selectPreset(Mix.BUILT_IN[0]));
        findViewById(R.id.save).setOnClickListener(v -> askSaveName());

        refreshAll();
    }

    private SharedPreferences prefs() { return BoostService.prefs(this); }

    // ---------------- Presets ----------------

    private void buildPresets() {
        presetsRow.removeAllViews();
        String current = prefs().getString(Mix.KEY_PRESET, "Normal");

        addChip(Mix.CUSTOM, Mix.CUSTOM.equals(current), v -> selectCustom(), null);
        for (Mix.Preset p : Mix.userPresets(this)) {
            addChip("★ " + p.name, p.name.equals(current), v -> selectPreset(p), v -> {
                confirmDelete(p.name);
                return true;
            });
        }
        for (Mix.Preset p : Mix.BUILT_IN) {
            addChip(p.name, p.name.equals(current), v -> selectPreset(p), null);
        }
    }

    private void addChip(String text, boolean selected, android.view.View.OnClickListener click,
                         android.view.View.OnLongClickListener longClick) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(getColor(R.color.text));
        b.setStateListAnimator(null);
        b.setBackgroundResource(selected ? R.drawable.chip_bg_on : R.drawable.chip_bg);
        b.setPadding(dp(18), 0, dp(18), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
        lp.setMarginEnd(dp(8));
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        if (longClick != null) b.setOnLongClickListener(longClick);
        presetsRow.addView(b);
    }

    private void selectPreset(Mix.Preset p) {
        Mix.applyPreset(this, p, bands);
        turnOnIfOff();
        refreshAll();
        pushNow();
    }

    private void selectCustom() {
        int[] levels = Mix.parse(prefs().getString(KEY_CUSTOM_LEVELS, ""));
        if (levels.length != bands.centersHz.length) levels = Mix.levels(this, bands);
        prefs().edit()
                .putString(Mix.KEY_PRESET, Mix.CUSTOM)
                .putString(Mix.KEY_LEVELS, Mix.join(levels))
                .putInt(Mix.KEY_BASS, prefs().getInt(KEY_CUSTOM_BASS, prefs().getInt(Mix.KEY_BASS, 0)))
                .putInt(Mix.KEY_VIRT, prefs().getInt(KEY_CUSTOM_VIRT, prefs().getInt(Mix.KEY_VIRT, 0)))
                .apply();
        turnOnIfOff();
        refreshAll();
        pushNow();
    }

    private void askSaveName() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setHint("Ex.: Meu fone");
        input.setSingleLine(true);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Salvar preset")
                .setMessage("Dê um nome para a mixagem atual:")
                .setView(box)
                .setPositiveButton("Salvar", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, "Digite um nome", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (name.equalsIgnoreCase(Mix.CUSTOM)) name = name + " 2";
                    Mix.saveUserPreset(this, name, Mix.levels(this, bands),
                            prefs().getInt(Mix.KEY_BASS, 0), prefs().getInt(Mix.KEY_VIRT, 0));
                    Toast.makeText(this, "Preset \"" + name + "\" salvo", Toast.LENGTH_SHORT).show();
                    refreshAll();
                    pushNow();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirmDelete(String name) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Apagar preset")
                .setMessage("Apagar \"" + name + "\"?")
                .setPositiveButton("Apagar", (d, w) -> {
                    Mix.deleteUserPreset(this, name);
                    refreshAll();
                    pushNow();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ---------------- Equalizador ----------------

    private void buildBands() {
        LinearLayout container = findViewById(R.id.bands);
        int range = bands.max - bands.min;
        for (int i = 0; i < bands.centersHz.length; i++) {
            final int index = i;
            TextView value = new TextView(this);
            SeekBar bar = addSliderRow(container, freqLabel(bands.centersHz[i]), value, range);
            bar.setOnSeekBarChangeListener(new SimpleSeek() {
                @Override
                public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                    int mb = progress + bands.min;
                    value.setText(dbLabel(mb));
                    if (!fromUser) return;
                    int[] levels = Mix.levels(MixActivity.this, bands);
                    levels[index] = mb;
                    Mix.saveLevels(MixActivity.this, levels);
                    markCustom();
                }
            });
            bandBars.add(bar);
            bandValues.add(value);
        }
    }

    private void buildEffects() {
        LinearLayout container = findViewById(R.id.effects);
        bassValue = new TextView(this);
        bassBar = addSliderRow(container, "Grave", bassValue, 1000);
        bassBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                bassValue.setText(progress / 10 + "%");
                if (!fromUser) return;
                prefs().edit().putInt(Mix.KEY_BASS, progress).apply();
                markCustom();
            }
        });

        virtValue = new TextView(this);
        virtBar = addSliderRow(container, "Surround", virtValue, 1000);
        virtBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                virtValue.setText(progress / 10 + "%");
                if (!fromUser) return;
                prefs().edit().putInt(Mix.KEY_VIRT, progress).apply();
                markCustom();
            }
        });
    }

    private SeekBar addSliderRow(LinearLayout container, String label, TextView value, int max) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextColor(getColor(R.color.text));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.addView(name, new LinearLayout.LayoutParams(dp(72), LinearLayout.LayoutParams.WRAP_CONTENT));

        SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgressTintList(getColorStateList(R.color.accent));
        bar.setThumbTintList(getColorStateList(R.color.accent));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF3A3A48));
        row.addView(bar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        value.setTextColor(getColor(R.color.muted));
        value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        value.setGravity(Gravity.END);
        row.addView(value, new LinearLayout.LayoutParams(dp(60), LinearLayout.LayoutParams.WRAP_CONTENT));

        container.addView(row);
        return bar;
    }

    /** Qualquer ajuste manual vira o preset "Personalizado" (e fica guardado). */
    private void markCustom() {
        prefs().edit()
                .putString(Mix.KEY_PRESET, Mix.CUSTOM)
                .putString(KEY_CUSTOM_LEVELS, prefs().getString(Mix.KEY_LEVELS, ""))
                .putInt(KEY_CUSTOM_BASS, prefs().getInt(Mix.KEY_BASS, 0))
                .putInt(KEY_CUSTOM_VIRT, prefs().getInt(Mix.KEY_VIRT, 0))
                .apply();
        if (!prefs().getBoolean(Mix.KEY_MIX_ENABLED, false)) {
            turnOnIfOff();
        }
        buildPresets();
        updateStatus();
        handler.removeCallbacks(sendUpdate);
        handler.postDelayed(sendUpdate, 120);
    }

    // ---------------- Atualização ----------------

    private void turnOnIfOff() {
        if (!prefs().getBoolean(Mix.KEY_MIX_ENABLED, false)) {
            prefs().edit().putBoolean(Mix.KEY_MIX_ENABLED, true).apply();
            mixSwitch.setChecked(true);
        }
    }

    private void pushNow() {
        handler.removeCallbacks(sendUpdate);
        sendUpdate.run();
    }

    private void refreshAll() {
        int[] levels = Mix.levels(this, bands);
        for (int i = 0; i < bandBars.size() && i < levels.length; i++) {
            bandBars.get(i).setProgress(levels[i] - bands.min);
            bandValues.get(i).setText(dbLabel(levels[i]));
        }
        int bass = prefs().getInt(Mix.KEY_BASS, 0);
        int virt = prefs().getInt(Mix.KEY_VIRT, 0);
        bassBar.setProgress(bass);
        bassValue.setText(bass / 10 + "%");
        virtBar.setProgress(virt);
        virtValue.setText(virt / 10 + "%");
        buildPresets();
        updateStatus();
    }

    private void updateStatus() {
        boolean on = prefs().getBoolean(Mix.KEY_MIX_ENABLED, false);
        mixStatus.setText(on
                ? "Ligada · " + prefs().getString(Mix.KEY_PRESET, "Normal")
                : "Desligada (som original)");
    }

    // ---------------- util ----------------

    private static String freqLabel(int hz) {
        if (hz >= 1000) {
            double k = hz / 1000.0;
            return (k == Math.floor(k) ? String.valueOf((int) k) : String.format("%.1f", k)) + " kHz";
        }
        return hz + " Hz";
    }

    private static String dbLabel(int mb) {
        float db = mb / 100f;
        return (db > 0 ? "+" : "") + String.format("%.1f", db) + " dB";
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private abstract static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        @Override public void onStartTrackingTouch(SeekBar s) { }
        @Override public void onStopTrackingTouch(SeekBar s) { }
    }
}
