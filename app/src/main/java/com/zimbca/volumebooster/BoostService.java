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
import android.media.audiofx.LoudnessEnhancer;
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

    /** Ao conectar/desconectar o fone Bluetooth, recria o efeito na nova saída. */
    private void reapplySoon() {
        handler.removeCallbacks(reapply);
        handler.postDelayed(reapply, 800);
    }

    private final Runnable reapply = () -> {
        releaseEnhancer();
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
                .setContentText(enabled ? "Volume extra: " + level + "%" : "Toque em Ativar para ligar o boost")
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
        running = false;
        notifyListener();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
