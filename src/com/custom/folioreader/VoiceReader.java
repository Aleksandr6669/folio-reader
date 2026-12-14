package com.custom.folioreader;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Dual-engine voice reader for Folio Reader:
 * - ENGINE_DEVICE (0): Native Android TextToSpeech (supports any installed 3rd-party TTS engine)
 * - ENGINE_ONLINE (1): Online Neural/Natural Voice (streams natural MP3 speech sentence-by-sentence)
 */
public class VoiceReader {
    public static final int ENGINE_DEVICE = 0;
    public static final int ENGINE_ONLINE = 1;

    public interface Listener {
        void onStateChanged(boolean playing);
        void onPageFinished();
    }

    private final Context ctx;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private MediaPlayer mediaPlayer;
    private int engine = ENGINE_ONLINE;
    private float speed = 1.0f;
    private boolean playing = false;
    private volatile int sessionId = 0;
    private Listener listener;

    public VoiceReader(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        tts = new TextToSpeech(this.ctx, status -> {
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true;
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {}
                    @Override public void onError(String id) {
                        mainHandler.post(() -> {
                            playing = false;
                            if (listener != null) listener.onStateChanged(false);
                        });
                    }
                    @Override public void onDone(String id) {
                        if (("page_" + sessionId).equals(id)) {
                            mainHandler.post(() -> {
                                if (playing && listener != null) listener.onPageFinished();
                            });
                        }
                    }
                });
            }
        });
    }

    public void setListener(Listener l) { this.listener = l; }
    public void setEngine(int e) { this.engine = e; }
    public int getEngine() { return engine; }
    public void setSpeed(float s) { this.speed = s; }
    public float getSpeed() { return speed; }
    public boolean isPlaying() { return playing; }

    public void stop() {
        sessionId++;
        playing = false;
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) {}
        }
        releasePlayer();
        mainHandler.post(() -> {
            if (listener != null) listener.onStateChanged(false);
        });
    }

    private void releasePlayer() {
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
    }

    public void speak(String rawText) {
        stop();
        if (rawText == null) return;
        String clean = rawText.replaceAll("\\s+", " ").trim();
        if (clean.isEmpty()) return;

        playing = true;
        final int mySession = ++sessionId;
        mainHandler.post(() -> {
            if (listener != null) listener.onStateChanged(true);
        });

        String lang = detectLang(clean);
        if (engine == ENGINE_ONLINE) {
            speakOnline(clean, lang, mySession);
        } else {
            speakDevice(clean, lang, mySession);
        }
    }

    private void speakDevice(String text, String lang, int mySession) {
        if (!ttsReady || tts == null) {
            stop();
            return;
        }
        tts.setLanguage("ru".equals(lang) ? new Locale("ru", "RU") : Locale.US);
        tts.setSpeechRate(speed);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "page_" + mySession);
    }

    private void speakOnline(String text, String lang, int mySession) {
        List<String> chunks = splitChunks(text, 175);
        new Thread(() -> {
            try {
                for (int i = 0; i < chunks.size(); i++) {
                    if (mySession != sessionId || !playing) return;
                    String chunk = chunks.get(i);
                    File mp3 = downloadOnlineTts(chunk, lang);
                    if (mp3 == null || mySession != sessionId || !playing) {
                        // Fallback to device TTS if offline
                        if (mySession == sessionId && playing) {
                            StringBuilder rem = new StringBuilder();
                            for (int j = i; j < chunks.size(); j++) rem.append(chunks.get(j)).append(" ");
                            speakDevice(rem.toString().trim(), lang, mySession);
                        }
                        return;
                    }
                    playFileSync(mp3, mySession);
                    mp3.delete();
                }
                if (mySession == sessionId && playing) {
                    mainHandler.post(() -> {
                        if (playing && listener != null) listener.onPageFinished();
                    });
                }
            } catch (Exception e) {
                if (mySession == sessionId && playing) {
                    speakDevice(text, lang, mySession);
                }
            }
        }).start();
    }

    private File downloadOnlineTts(String text, String lang) {
        HttpURLConnection conn = null;
        try {
            String enc = URLEncoder.encode(text, "UTF-8");
            String urlStr = "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=" + lang + "&q=" + enc;
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36");
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(10000);
            if (conn.getResponseCode() != 200) return null;
            File out = File.createTempFile("tts_", ".mp3", ctx.getCacheDir());
            try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
            }
            return out.length() > 100 ? out : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void playFileSync(File file, int mySession) {
        final Object lock = new Object();
        final boolean[] done = {false};
        mainHandler.post(() -> {
            if (mySession != sessionId || !playing) {
                synchronized (lock) { done[0] = true; lock.notifyAll(); }
                return;
            }
            try {
                releasePlayer();
                mediaPlayer = new MediaPlayer();
                mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
                mediaPlayer.setDataSource(file.getAbsolutePath());
                mediaPlayer.setOnCompletionListener(mp -> {
                    synchronized (lock) { done[0] = true; lock.notifyAll(); }
                });
                mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                    synchronized (lock) { done[0] = true; lock.notifyAll(); }
                    return true;
                });
                mediaPlayer.prepare();
                try {
                    mediaPlayer.setPlaybackParams(mediaPlayer.getPlaybackParams().setSpeed(speed));
                } catch (Exception ignored) {}
                mediaPlayer.start();
            } catch (Exception e) {
                synchronized (lock) { done[0] = true; lock.notifyAll(); }
            }
        });
        synchronized (lock) {
            while (!done[0] && mySession == sessionId && playing) {
                try { lock.wait(250); } catch (InterruptedException ignored) { break; }
            }
        }
    }

    private static String detectLang(String s) {
        int cyr = 0, lat = 0;
        for (int i = 0; i < Math.min(s.length(), 200); i++) {
            char c = s.charAt(i);
            if ((c >= 'А' && c <= 'я') || c == 'ё' || c == 'Ё') cyr++;
            else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) lat++;
        }
        return cyr >= lat ? "ru" : "en";
    }

    private static List<String> splitChunks(String text, int maxLen) {
        List<String> res = new ArrayList<>();
        String[] sentences = text.split("(?<=[.!?…])\\s+");
        StringBuilder cur = new StringBuilder();
        for (String s : sentences) {
            if (cur.length() + s.length() + 1 > maxLen && cur.length() > 0) {
                res.add(cur.toString().trim());
                cur.setLength(0);
            }
            if (s.length() > maxLen) {
                String[] words = s.split("\\s+");
                for (String w : words) {
                    if (cur.length() + w.length() + 1 > maxLen && cur.length() > 0) {
                        res.add(cur.toString().trim());
                        cur.setLength(0);
                    }
                    if (cur.length() > 0) cur.append(' ');
                    cur.append(w);
                }
            } else {
                if (cur.length() > 0) cur.append(' ');
                cur.append(s);
            }
        }
        if (cur.length() > 0) res.add(cur.toString().trim());
        return res;
    }

    public void destroy() {
        stop();
        if (tts != null) {
            try { tts.shutdown(); } catch (Exception ignored) {}
            tts = null;
        }
    }
}
