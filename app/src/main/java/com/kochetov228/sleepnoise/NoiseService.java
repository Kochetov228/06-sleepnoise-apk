package com.kochetov228.sleepnoise;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/** Foreground service that keeps the synthesized noise alive with the screen off. */
public class NoiseService extends Service {
    public static final String ACTION_START = "com.kochetov228.sleepnoise.START";
    public static final String ACTION_UPDATE = "com.kochetov228.sleepnoise.UPDATE";
    public static final String ACTION_PAUSE = "com.kochetov228.sleepnoise.PAUSE";
    public static final String ACTION_STOP = "com.kochetov228.sleepnoise.STOP";

    private static final String CHANNEL_ID = "sleep_noise_playback";
    private static final int NOTIFICATION_ID = 11;

    private NoiseEngine engine;
    private PowerManager.WakeLock wakeLock;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private AudioManager.OnAudioFocusChangeListener focusListener;

    private final NoiseEngine.Listener engineListener = this::syncState;

    public static void start(Context context) {
        ContextCompat.startForegroundService(context,
                new Intent(context, NoiseService.class).setAction(ACTION_START));
    }

    public static void update(Context context) {
        context.startService(new Intent(context, NoiseService.class).setAction(ACTION_UPDATE));
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, NoiseService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        engine = NoiseEngine.get(this);
        engine.addListener(engineListener);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        focusListener = change -> {
            if (change == AudioManager.AUDIOFOCUS_LOSS
                    || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                if (engine.isPlaying()) engine.pause();
            }
        };

        PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sleepnoise:audio");
        wakeLock.setReferenceCounted(false);

        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_START.equals(action)) {
            engine.play();
            goForeground();
        } else if (ACTION_UPDATE.equals(action)) {
            if (engine.isPlaying()) {
                goForeground();
            } else {
                stopSelf();
            }
        } else if (ACTION_PAUSE.equals(action)) {
            engine.pause();
            stopSelf();
        } else if (ACTION_STOP.equals(action)) {
            engine.pause();
            stopSelf();
        } else {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void syncState() {
        if (engine != null && engine.isPlaying()) {
            goForeground();
        } else {
            stopSelf();
        }
    }

    private void goForeground() {
        acquireWakeLock();
        requestFocus();
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void acquireWakeLock() {
        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire(8L * 60L * 60L * 1000L);
        }
    }

    private void requestFocus() {
        if (audioManager == null || focusRequest != null) return;
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusListener)
                .build();
        audioManager.requestAudioFocus(focusRequest);
    }

    private void abandonFocus() {
        if (audioManager != null && focusRequest != null) {
            audioManager.abandonAudioFocusRequest(focusRequest);
            focusRequest = null;
        }
    }

    private void createChannel() {
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Звук для сна", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Управление фоновым шумом и таймером");
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class)
                        .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause = PendingIntent.getService(this, 1,
                new Intent(this, NoiseService.class).setAction(ACTION_PAUSE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, NoiseService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String text = engine.getPreset().title;
        int left = engine.getTimerSecondsLeft();
        if (left > 0) {
            text += left >= 60
                    ? " · таймер " + (left / 60) + " мин"
                    : " · таймер " + left + " с";
        }

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_noise)
                .setContentTitle("Шум для сна")
                .setContentText(text)
                .setColor(ContextCompat.getColor(this, R.color.accent))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(0, "Пауза", pause)
                .addAction(0, "Стоп", stop)
                .build();
    }

    @Override
    public void onDestroy() {
        if (engine != null) {
            engine.removeListener(engineListener);
            if (engine.isPlaying()) engine.pause();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        abandonFocus();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
