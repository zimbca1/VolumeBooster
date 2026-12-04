package com.zimbca.volumebooster;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;

public class MainActivity extends Activity implements BoostService.Listener {

    private SeekBar seek;
    private TextView levelText;
    private TextView statusText;
    private Button powerButton;
    private TextView mixInfo;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        seek = findViewById(R.id.seek);
        levelText = findViewById(R.id.level);
        statusText = findViewById(R.id.status);
        powerButton = findViewById(R.id.power);
        mixInfo = findViewById(R.id.mix_info);
        findViewById(R.id.mix).setOnClickListener(v -> startActivity(new Intent(this, MixActivity.class)));

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        seek.setMax(100);
        seek.setProgress(BoostService.prefs(this).getInt(BoostService.KEY_LEVEL, 50));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (!fromUser) return;
                BoostService.prefs(MainActivity.this).edit().putInt(BoostService.KEY_LEVEL, progress).apply();
                refresh();
                BoostService.send(MainActivity.this, BoostService.ACTION_UPDATE);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });

        powerButton.setOnClickListener(v -> {
            boolean on = !BoostService.prefs(this).getBoolean(BoostService.KEY_ENABLED, false);
            BoostService.send(this, new Intent(this, BoostService.class)
                    .setAction(BoostService.ACTION_SET_ENABLED)
                    .putExtra(BoostService.EXTRA_ENABLED, on));
            BoostService.prefs(this).edit().putBoolean(BoostService.KEY_ENABLED, on).apply();
            refresh();
        });

        // Ao abrir o app, a notificação com o botão Ativar/Desativar aparece.
        BoostService.send(this, BoostService.ACTION_START);
    }

    @Override
    protected void onResume() {
        super.onResume();
        BoostService.setListener(this);
        refresh();
    }

    @Override
    protected void onPause() {
        BoostService.setListener(null);
        super.onPause();
    }

    @Override
    public void onStateChanged() { refresh(); }

    private void refresh() {
        boolean on = BoostService.prefs(this).getBoolean(BoostService.KEY_ENABLED, false);
        int level = BoostService.prefs(this).getInt(BoostService.KEY_LEVEL, 50);
        seek.setProgress(level);
        levelText.setText(level + "%");
        powerButton.setText(on ? "ON" : "OFF");
        powerButton.setBackgroundResource(on ? R.drawable.btn_bg_on : R.drawable.btn_bg);
        statusText.setText(on ? "Boost ativado" : "Boost desativado");
        boolean mixOn = BoostService.prefs(this).getBoolean(Mix.KEY_MIX_ENABLED, false);
        mixInfo.setText(mixOn
                ? "Mixagem ligada: " + BoostService.prefs(this).getString(Mix.KEY_PRESET, "Normal")
                : "Mixagem desligada");
    }
}
