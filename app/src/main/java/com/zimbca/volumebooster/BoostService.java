package com.zimbca.volumebooster;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.Virtualizer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * Serviço em primeiro plano que aplica o boost na saída global de áudio
 * (sessão 0), o que também vale para fones Bluetooth.
 */
public class BoostService extends Service {

    public static final String ACTION_START = "com.zimbca.volumebooster.START";
    public static final String ACTION_TOGGLE = "com.zimbca.volumebooster.TOGGLE";
    public static final String ACTION_SET_ENABLED = "com.zimbca.volumebooster.SET_ENABLED";
    public static final String ACTION_UPDATE = "com.zimbca.volumebooster.UPDATE";
    public static final String ACTION_STOP = "com.zimbca.volumebooster.STOP";
    public static final String EXTRA_ENABLED = "enabled";

    public static final String PREFS = "booster";
    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_LEVEL = "level";

    /** Ganho máximo em milibéis (100% da barra). 2000 mB = +20 dB. */
    public static final int MAX_GAIN_MB = 2000;

    private static final String CHANNEL_ID = "booster";
    private static final int NOTIF_ID = 1;

    /** Avisa a tela quando o estado muda (ex.: pelo botão da notificação). */
    public interface Listener { void onStateChanged(); }
    private static Listener listener;
    private static boolean running;

    public static void setListener(Listener l) { listener = l; }
    public static boolean isRunning() { return running; }

    private LoudnessEnhancer enhancer;
    private Equalizer equalizer;
    private BassBoost bassBoost;
    private Virtualizer virtualizer;
    private AudioManager audioManager;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) { reapplySoon(); }
        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { reapplySoon(); }
    };

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    public static void send(Context c, String action) {
        send(c, new Intent(c, BoostService.class).setAction(action));
    }

    public static void send(Context c, Intent i) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            c.startForegroundService(i);
        } else {
            c.startService(i);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        createChannel();
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        audioManager.registerAudioDeviceCallback(deviceCallback, handler);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Sempre entra em primeiro plano primeiro (exigência do Android).
        goForeground();

        String action = intent != null ? intent.getAction() : ACTION_START;
        SharedPreferences p = prefs(this);

        if (ACTION_STOP.equals(action)) {
            p.edit().putBoolean(KEY_ENABLED, false).apply();
            releaseEnhancer();
            releaseMix();
            stopForeground(true);
            stopSelf();
            running = false;
            notifyListener();
            return START_NOT_STICKY;
        } else if (ACTION_TOGGLE.equals(action)) {
            p.edit().putBoolean(KEY_ENABLED, !p.getBoolean(KEY_ENABLED, false)).apply();
        } else if (ACTION_SET_ENABLED.equals(action)) {
            p.edit().putBoolean(KEY_ENABLED, intent.getBooleanExtra(EXTRA_ENABLED, false)).apply();
        }

        applyEffect();
        goForeground();
        notifyListener();
        return START_STICKY;
    }

    private void applyEffect() {
        SharedPreferences p = prefs(this);
        boolean enabled = p.getBoolean(KEY_ENABLED, false);
        int level = p.getInt(KEY_LEVEL, 50);

        applyMix();

        if (!enabled || level <= 0) {
            releaseEnhancer();
            return;
        }
        try {
            if (enhancer == null) {
                enhancer = new LoudnessEnhancer(0);
            }
            enhancer.setTargetGain(level * MAX_GAIN_MB / 100);
            enhancer.setEnabled(true);
        } catch (Throwable t) {
            releaseEnhancer();
        }
    }

    /** Equalizador, reforço de grave e surround na saída global. */
    private void applyMix() {
        SharedPreferences p = prefs(this);
        if (!p.getBoolean(Mix.KEY_MIX_ENABLED, false)) {
            releaseMix();
            return;
        }
        try {
            if (equalizer == null) {
                equalizer = new Equalizer(0, 0);
                Mix.saveBands(this, equalizer);
            }
            int[] levels = Mix.levels(this, Mix.bands(this));
            short n = equalizer.getNumberOfBands();
            for (short i = 0; i < n && i < levels.length; i++) {
                equalizer.setBandLevel(i, (short) levels[i]);
            }
            equalizer.setEnabled(true);
        } catch (Throwable t) {
            if (equalizer != null) { try { equalizer.release(); } catch (Throwable ignored) { } }
            equalizer = null;
        }

        int bass = p.getInt(Mix.KEY_BASS, 0);
        try {
            if (bass > 0) {
                if (bassBoost == null) bassBoost = new BassBoost(0, 0);
                if (bassBoost.getStrengthSupported()) bassBoost.setStrength((short) bass);
                bassBoost.setEnabled(true);
            } else if (bassBoost != null) {
                bassBoost.setEnabled(false);
            }
        } catch (Throwable t) {
            if (bassBoost != null) { try { bassBoost.release(); } catch (Throwable ignored) { } }
            bassBoost = null;
        }

        int virt = p.getInt(Mix.KEY_VIRT, 0);
        try {
            if (virt > 0) {
                if (virtualizer == null) virtualizer = new Virtualizer(0, 0);
                if (virtualizer.getStrengthSupported()) virtualizer.setStrength((short) virt);
                virtualizer.setEnabled(true);
            } else if (virtualizer != null) {
                virtualizer.setEnabled(false);
            }
        } catch (Throwable t) {
            if (virtualizer != null) { try { virtualizer.release(); } catch (Throwable ignored) { } }
            virtualizer = null;
        }
    }

    private void releaseMix() {
        try { if (equalizer != null) { equalizer.setEnabled(false); equalizer.release(); } } catch (Throwable ignored) { }
        try { if (bassBoost != null) { bassBoost.setEnabled(false); bassBoost.release(); } } catch (Throwable ignored) { }
        try { if (virtualizer != null) { virtualizer.setEnabled(false); virtualizer.release(); } } catch (Throwable ignored) { }
        equalizer = null;
        bassBoost = null;
        virtualizer = null;
    }

    /** Ao conectar/desconectar o fone Bluetooth, recria o efeito na nova saída. */
    private void reapplySoon() {
        handler.removeCallbacks(reapply);
        handler.postDelayed(reapply, 800);
    }

    private final Runnable reapply = () -> {
        releaseEnhancer();
        releaseMix();
        applyEffect();
    };

    private void releaseEnhancer() {
        if (enhancer != null) {
            try {
                enhancer.setEnabled(false);
                enhancer.release();
            } catch (Throwable ignored) { }
            enhancer = null;
        }
    }

    private void goForeground() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private Notification buildNotification() {
        SharedPreferences p = prefs(this);
        boolean enabled = p.getBoolean(KEY_ENABLED, false);
        int level = p.getInt(KEY_LEVEL, 50);
        String mixText = p.getBoolean(Mix.KEY_MIX_ENABLED, false)
                ? " · Mixagem: " + p.getString(Mix.KEY_PRESET, "Normal") : "";

        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), piFlags);
        PendingIntent toggle = servicePending(1, ACTION_TOGGLE, piFlags);
        PendingIntent stop = servicePending(2, ACTION_STOP, piFlags);

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        b.setSmallIcon(R.drawable.ic_speaker)
                .setContentTitle(enabled ? "Boost ATIVADO ✔" : "Boost desativado")
                .setContentText((enabled ? "Volume extra: " + level + "%" : "Boost desligado") + mixText)
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setColor(0xFF7C5CFF)
                .addAction(new Notification.Action.Builder(null,
                        enabled ? "✖ Desativar" : "✔ Ativar", toggle).build())
                .addAction(new Notification.Action.Builder(null, "Fechar", stop).build());
        return b.build();
    }

    private PendingIntent servicePending(int req, String action, int flags) {
        Intent i = new Intent(this, BoostService.class).setAction(action);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return PendingIntent.getForegroundService(this, req, i, flags);
        }
        return PendingIntent.getService(this, req, i, flags);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Volume Booster",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    private void notifyListener() {
        if (listener != null) handler.post(() -> { if (listener != null) listener.onStateChanged(); });
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(reapply);
        audioManager.unregisterAudioDeviceCallback(deviceCallback);
        releaseEnhancer();
        releaseMix();
        running = false;
        notifyListener();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
