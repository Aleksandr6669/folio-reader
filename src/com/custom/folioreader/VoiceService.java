package com.custom.folioreader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * Foreground service that keeps VoiceReader playing in the background
 * and shows Prev / Play-Pause / Next / Stop controls in the notification shade.
 */
public class VoiceService extends Service {
    public static final String CHANNEL_ID = "folio_voice_channel";
    public static final int NOTIF_ID = 4041;

    public static final String ACTION_START = "com.custom.folioreader.VOICE_START";
    public static final String ACTION_PREV = "com.custom.folioreader.VOICE_PREV";
    public static final String ACTION_TOGGLE = "com.custom.folioreader.VOICE_TOGGLE";
    public static final String ACTION_NEXT = "com.custom.folioreader.VOICE_NEXT";
    public static final String ACTION_STOP = "com.custom.folioreader.VOICE_STOP";

    public interface ControlCallback {
        void onNotifPrev();
        void onNotifToggle();
        void onNotifNext();
        void onNotifStop();
    }

    private static ControlCallback callback;
    private static String curTitle = "Folio Reader";
    private static String curSubtitle = "";
    private static boolean curPlaying = false;

    public static void setCallback(ControlCallback cb) { callback = cb; }

    public static void updateNotification(Context ctx, String title, String subtitle, boolean playing) {
        curTitle = title != null ? title : "Folio Reader";
        curSubtitle = subtitle != null ? subtitle : "";
        curPlaying = playing;
        Intent i = new Intent(ctx, VoiceService.class);
        i.setAction(ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Exception ignored) {}
    }

    public static void stopService(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, VoiceService.class));
        } catch (Exception ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_PREV.equals(action)) {
            if (callback != null) callback.onNotifPrev();
            return START_STICKY;
        } else if (ACTION_TOGGLE.equals(action)) {
            if (callback != null) callback.onNotifToggle();
            return START_STICKY;
        } else if (ACTION_NEXT.equals(action)) {
            if (callback != null) callback.onNotifNext();
            return START_STICKY;
        } else if (ACTION_STOP.equals(action)) {
            if (callback != null) callback.onNotifStop();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        ensureChannel();
        startForeground(NOTIF_ID, buildNotification());
        return START_STICKY;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Folio Reader Voice", NotificationManager.IMPORTANCE_LOW);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private PendingIntent actionPi(String action, int req) {
        Intent i = new Intent(this, VoiceService.class);
        i.setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getService(this, req, i, flags);
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent contentPi = PendingIntent.getActivity(this, 0, openIntent, flags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        b.setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentTitle(curTitle)
                .setContentText(curSubtitle.isEmpty() ? (curPlaying ? "Озвучка..." : "Пауза") : curSubtitle)
                .setContentIntent(contentPi)
                .setOngoing(curPlaying)
                .addAction(android.R.drawable.ic_media_previous, "‹ Назад", actionPi(ACTION_PREV, 1))
                .addAction(curPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        curPlaying ? "Пауза" : "Далее", actionPi(ACTION_TOGGLE, 2))
                .addAction(android.R.drawable.ic_media_next, "Вперёд ›", actionPi(ACTION_NEXT, 3))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Стоп", actionPi(ACTION_STOP, 4));
        return b.build();
    }
}
