package com.custom.folioreader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;

/**
 * Foreground service that keeps VoiceReader playing in the background
 * and shows a MediaStyle notification with full-bleed book cover artwork
 * and Prev / Stop / Next controls.
 */
public class VoiceService extends Service {
    public static final String CHANNEL_ID = "folio_voice_media_v2";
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
    public static boolean langEn = false;
    private static String curTitle = "Folio Reader";
    private static String curSubtitle = "";
    private static boolean curPlaying = false;
    private static Bitmap curCover = null;

    private MediaSession mediaSession;

    public static void setCallback(ControlCallback cb) { callback = cb; }

    public static void updateNotification(Context ctx, String title, String subtitle, boolean playing) {
        updateNotification(ctx, title, subtitle, playing, curCover);
    }

    public static void updateNotification(Context ctx, String title, String subtitle, boolean playing, Bitmap cover) {
        curTitle = title != null ? title : "Folio Reader";
        curSubtitle = subtitle != null ? subtitle : "";
        curPlaying = playing;
        if (cover != null && !cover.isRecycled()) curCover = cover;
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
    public void onCreate() {
        super.onCreate();
        try {
            mediaSession = new MediaSession(this, "FolioReaderVoice");
            mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override public void onSkipToPrevious() { if (callback != null) callback.onNotifPrev(); }
                @Override public void onSkipToNext() { if (callback != null) callback.onNotifNext(); }
                @Override public void onStop() {
                    if (callback != null) callback.onNotifStop();
                    stopForeground(true);
                    stopSelf();
                }
                @Override public void onPause() { onStop(); }
            });
            mediaSession.setActive(true);
        } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        try {
            if (mediaSession != null) {
                mediaSession.setActive(false);
                mediaSession.release();
                mediaSession = null;
            }
        } catch (Exception ignored) {}
        super.onDestroy();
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
        updateMediaSession();
        startForeground(NOTIF_ID, buildNotification());
        return START_STICKY;
    }

    private void updateMediaSession() {
        if (mediaSession == null) return;
        try {
            MediaMetadata.Builder mb = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, curTitle)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, curSubtitle.isEmpty() ? "Folio Reader" : curSubtitle)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, -1L);
            if (curCover != null && !curCover.isRecycled()) {
                mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, curCover);
                mb.putBitmap(MediaMetadata.METADATA_KEY_ART, curCover);
            }
            mediaSession.setMetadata(mb.build());

            PlaybackState.Builder pb = new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_SKIP_TO_PREVIOUS
                            | PlaybackState.ACTION_STOP
                            | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_SKIP_TO_NEXT)
                    .setState(curPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_STOPPED,
                            PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f);
            mediaSession.setPlaybackState(pb.build());
        } catch (Exception ignored) {}
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Folio Reader Voice", NotificationManager.IMPORTANCE_DEFAULT);
                ch.setSound(null, null);
                ch.enableVibration(false);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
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

        Notification.MediaStyle style = new Notification.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2);
        if (mediaSession != null) {
            style.setMediaSession(mediaSession.getSessionToken());
        }

        b.setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentTitle(curTitle)
                .setContentText(curSubtitle.isEmpty() ? (langEn ? "Reading..." : "Чтение...") : curSubtitle)
                .setContentIntent(contentPi)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setStyle(style)
                .addAction(android.R.drawable.ic_media_previous, langEn ? "Prev" : "Назад", actionPi(ACTION_PREV, 1))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, langEn ? "Stop" : "Стоп", actionPi(ACTION_STOP, 4))
                .addAction(android.R.drawable.ic_media_next, langEn ? "Next" : "Вперёд", actionPi(ACTION_NEXT, 3));

        if (curCover != null && !curCover.isRecycled()) {
            b.setLargeIcon(curCover);
        }
        if (Build.VERSION.SDK_INT >= 26) {
            b.setColorized(true);
        }
        return b.build();
    }
}
