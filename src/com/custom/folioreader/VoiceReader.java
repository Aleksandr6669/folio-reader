package com.custom.folioreader;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Dual-engine VoiceReader with zero-echo synchronization and full Google/Android voice selection:
 * - "online_google": Online Google Neural TTS (streams MP3 sentence-by-sentence)
 * - Any installed Android/Google TTS voice (female/male/network/local) via tts.getVoices()
 */
public class VoiceReader {
    public static final String VOICE_ONLINE_GOOGLE = "online_google";
    public static final String VOICE_ONLINE_MAXIM = "online_se_Maxim";
    public static final String VOICE_ONLINE_TATYANA = "online_se_Tatyana";
    public static final String VOICE_ONLINE_BRIAN = "online_se_Brian";
    public static final String VOICE_ONLINE_JOANNA = "online_se_Joanna";

    public static class VoiceOption {
        public final String id;
        public final String label;
        public VoiceOption(String id, String label) { this.id = id; this.label = label; }
    }

    public interface Listener {
        void onStateChanged(boolean playing);
        void onPageFinished();
        void onHighlightRange(int start, int end);
    }

    private final Context ctx;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object mediaLock = new Object();
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private MediaPlayer mediaPlayer;
    private android.media.AudioTrack keepAliveTrack;
    private String selectedVoiceId = VOICE_ONLINE_GOOGLE;
    private String voiceLang = "auto";
    private float speed = 1.0f;
    private volatile boolean playing = false;
    private volatile int sessionId = 0;
    private Listener listener;

    private void startKeepAlive() {
        try {
            if (keepAliveTrack != null) return;
            int minBuf = android.media.AudioTrack.getMinBufferSize(
                    16000, android.media.AudioFormat.CHANNEL_OUT_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(minBuf, 3200);
            keepAliveTrack = new android.media.AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAudioFormat(new android.media.AudioFormat.Builder()
                            .setSampleRate(16000)
                            .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(bufSize)
                    .setTransferMode(android.media.AudioTrack.MODE_STATIC)
                    .build();
            byte[] silence = new byte[bufSize];
            keepAliveTrack.write(silence, 0, silence.length);
            keepAliveTrack.setLoopPoints(0, bufSize / 2, -1);
            keepAliveTrack.play();
        } catch (Exception ignored) {}
    }

    private void stopKeepAlive() {
        if (keepAliveTrack != null) {
            try { keepAliveTrack.pause(); } catch (Exception ignored) {}
            try { keepAliveTrack.release(); } catch (Exception ignored) {}
            keepAliveTrack = null;
        }
    }

    public VoiceReader(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        tts = new TextToSpeech(this.ctx, status -> {
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true;
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {}
                    @Override public void onRangeStart(String id, int start, int end, int frame) {
                        if (("page_" + sessionId).equals(id) && playing) {
                            mainHandler.post(() -> {
                                if (listener != null) listener.onHighlightRange(start, end);
                            });
                        }
                    }
                    @Override public void onError(String id) {
                        if (("page_" + sessionId).equals(id)) {
                            mainHandler.post(() -> {
                                playing = false;
                                if (listener != null) {
                                    listener.onHighlightRange(-1, -1);
                                    listener.onStateChanged(false);
                                }
                            });
                        }
                    }
                    @Override public void onDone(String id) {
                        if (("page_" + sessionId).equals(id)) {
                            mainHandler.post(() -> {
                                if (listener != null) listener.onHighlightRange(-1, -1);
                                if (playing && listener != null) listener.onPageFinished();
                            });
                        }
                    }
                });
            }
        });
    }

    public void setListener(Listener l) { this.listener = l; }
    public void setVoiceId(String id) { this.selectedVoiceId = (id != null && !id.isEmpty()) ? id : VOICE_ONLINE_GOOGLE; }
    public String getVoiceId() { return selectedVoiceId; }
    public boolean isOnlineVoice() { return selectedVoiceId != null && selectedVoiceId.startsWith("online_"); }
    public void setVoiceLang(String l) { this.voiceLang = (l != null && !l.isEmpty()) ? l : "auto"; }
    private int pauseMode = 0; // 0=Seamless (overlap), 1=Short (0ms gap), 2=Normal (260ms)
    private boolean paragraphMode = false; // false=Sentence, true=Paragraph
    private MediaPlayer nextMediaPlayer;

    public void setPauseMode(int m) { this.pauseMode = m; }
    public int getPauseMode() { return pauseMode; }
    public void setParagraphMode(boolean p) { this.paragraphMode = p; }
    public boolean isParagraphMode() { return paragraphMode; }
    public String getVoiceLang() { return voiceLang; }
    public void setSpeed(float s) { this.speed = s; }
    public float getSpeed() { return speed; }
    public boolean isPlaying() { return playing; }

    public List<VoiceOption> getAvailableVoices(boolean langEn) {
        List<VoiceOption> list = new ArrayList<>();
        list.add(new VoiceOption(VOICE_ONLINE_GOOGLE,
                langEn ? "Online: Google (Female)" : "Онлайн: Google (Женский)"));
        list.add(new VoiceOption(VOICE_ONLINE_MAXIM,
                langEn ? "Online: Maxim (RU · Male)" : "Онлайн: Максим (Мужской)"));
        list.add(new VoiceOption(VOICE_ONLINE_TATYANA,
                langEn ? "Online: Tatyana (RU · Female)" : "Онлайн: Татьяна (Женский)"));
        list.add(new VoiceOption(VOICE_ONLINE_BRIAN,
                langEn ? "Online: Brian (EN · Male)" : "Онлайн: Brian (EN · Мужской)"));
        list.add(new VoiceOption(VOICE_ONLINE_JOANNA,
                langEn ? "Online: Joanna (EN · Female)" : "Онлайн: Joanna (EN · Женский)"));
        if (ttsReady && tts != null) {
            try {
                Set<Voice> voices = tts.getVoices();
                if (voices != null) {
                    List<Voice> filtered = new ArrayList<>();
                    for (Voice v : voices) {
                        if (v == null || v.getLocale() == null) continue;
                        String l = v.getLocale().getLanguage();
                        if ("ru".equals(l) || "en".equals(l)) filtered.add(v);
                    }
                    Collections.sort(filtered, Comparator.comparing(v -> v.getLocale().getLanguage() + "_" + v.getName()));
                    int ruIdx = 1, enIdx = 1;
                    for (Voice v : filtered) {
                        String l = v.getLocale().getLanguage();
                        boolean net = v.isNetworkConnectionRequired();
                        String tag = net ? (langEn ? "Neural/Net" : "Нейро/Сеть") : (langEn ? "Offline" : "Офлайн");
                        String shortCode = v.getName();
                        if (shortCode.length() > 14) shortCode = shortCode.substring(shortCode.length() - 10);
                        String label;
                        if ("ru".equals(l)) {
                            label = (langEn ? "Google RU #" : "Google RU · Голос ") + (ruIdx++) + " (" + tag + ")";
                        } else {
                            label = (langEn ? "Google EN #" : "Google EN · Голос ") + (enIdx++) + " (" + tag + ")";
                        }
                        list.add(new VoiceOption(v.getName(), label));
                        if (list.size() >= 18) break;
                    }
                }
            } catch (Exception ignored) {}
        }
        return list;
    }

    public void stop() {
        synchronized (mediaLock) {
            sessionId++;
            playing = false;
            if (tts != null) {
                try { tts.stop(); } catch (Exception ignored) {}
            }
            if (mediaPlayer != null) {
                try { mediaPlayer.setVolume(0f, 0f); } catch (Exception ignored) {}
                try { if (mediaPlayer.isPlaying()) mediaPlayer.pause(); } catch (Exception ignored) {}
            }
            if (nextMediaPlayer != null) {
                try { nextMediaPlayer.setVolume(0f, 0f); } catch (Exception ignored) {}
                try { nextMediaPlayer.release(); } catch (Exception ignored) {}
                nextMediaPlayer = null;
            }
        }
        mainHandler.post(() -> {
            if (listener != null) {
                listener.onHighlightRange(-1, -1);
                listener.onStateChanged(false);
            }
        });
    }

    private void releasePlayerLocked() {
        if (mediaPlayer != null) {
            try { mediaPlayer.setVolume(0f, 0f); } catch (Exception ignored) {}
            try { mediaPlayer.reset(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        if (nextMediaPlayer != null) {
            try { nextMediaPlayer.setVolume(0f, 0f); } catch (Exception ignored) {}
            try { nextMediaPlayer.release(); } catch (Exception ignored) {}
            nextMediaPlayer = null;
        }
    }

    public void speak(String rawText) {
        final int mySession;
        synchronized (mediaLock) {
            sessionId++;
            mySession = sessionId;
            if (tts != null) {
                try { tts.stop(); } catch (Exception ignored) {}
            }
            if (mediaPlayer != null) {
                try { mediaPlayer.setVolume(0f, 0f); } catch (Exception ignored) {}
                try { if (mediaPlayer.isPlaying()) mediaPlayer.pause(); } catch (Exception ignored) {}
            }
            if (rawText == null || rawText.trim().isEmpty()) {
                playing = false;
                return;
            }
            startKeepAlive();
            playing = true;
            mainHandler.post(() -> {
                if (listener != null) listener.onStateChanged(true);
            });

            String lang = (voiceLang != null && !"auto".equals(voiceLang)) ? voiceLang : detectLang(rawText);
            if (isOnlineVoice()) {
                speakOnline(rawText, lang, mySession);
            } else {
                speakDevice(rawText, lang, mySession);
            }
        }
    }

    private void speakDevice(String text, String lang, int mySession) {
        if (!ttsReady || tts == null || mySession != sessionId || !playing) {
            stop();
            return;
        }
        boolean voiceSet = false;
        if (selectedVoiceId != null && !isOnlineVoice()) {
            try {
                Set<Voice> voices = tts.getVoices();
                if (voices != null) {
                    for (Voice v : voices) {
                        if (selectedVoiceId.equals(v.getName())) {
                            tts.setVoice(v);
                            voiceSet = true;
                            break;
                        }
                    }
                }
            } catch (Exception ignored) {}
        }
        if (!voiceSet) {
            tts.setLanguage("ru".equals(lang) ? new Locale("ru", "RU") : Locale.US);
        }
        String cleaned = cleanForSpeech(text);
        if (cleaned.isEmpty()) {
            mainHandler.post(() -> { if (playing && listener != null) listener.onPageFinished(); });
            return;
        }
        tts.setSpeechRate(speed);
        tts.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, "page_" + mySession);
    }

    private MediaPlayer preparePlayer(File file) {
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.prepare();
            if (Math.abs(speed - 1.0f) > 0.05f) {
                try { mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed)); } catch (Exception ignored) {}
            }
            mp.setVolume(0.82f, 0.82f);
            return mp;
        } catch (Exception e) {
            return null;
        }
    }

    private void speakOnline(String rawText, String lang, int mySession) {
        List<int[]> spans = splitChunkSpans(rawText, 195, paragraphMode);
        new Thread(() -> {
            java.util.concurrent.ExecutorService prefetchPool = java.util.concurrent.Executors.newFixedThreadPool(2);
            List<java.util.concurrent.Future<File>> futures = new ArrayList<>();
            List<int[]> activeSpans = new ArrayList<>();
            try {
                List<String> texts = new ArrayList<>();
                for (int[] sp : spans) {
                    String chunk = cleanForSpeech(rawText.substring(sp[0], sp[1]));
                    if (!chunk.isEmpty()) {
                        activeSpans.add(sp);
                        texts.add(chunk);
                    }
                }
                if (activeSpans.isEmpty()) {
                    if (mySession == sessionId && playing) {
                        mainHandler.post(() -> {
                            if (mySession == sessionId && playing && listener != null) listener.onPageFinished();
                        });
                    }
                    return;
                }

                // Prefetch first 3 chunks immediately in parallel
                int prefetched = 0;
                while (prefetched < Math.min(3, texts.size())) {
                    final String cText = texts.get(prefetched);
                    futures.add(prefetchPool.submit(() -> downloadOnlineTts(cText, lang)));
                    prefetched++;
                }

                MediaPlayer prepped = null;
                File preppedFile = null;

                for (int i = 0; i < activeSpans.size(); i++) {
                    if (mySession != sessionId || !playing) {
                        if (prepped != null) try { prepped.release(); } catch (Exception ignored) {}
                        if (preppedFile != null) preppedFile.delete();
                        return;
                    }
                    while (prefetched < Math.min(i + 4, texts.size())) {
                        final String cText = texts.get(prefetched);
                        futures.add(prefetchPool.submit(() -> downloadOnlineTts(cText, lang)));
                        prefetched++;
                    }
                    final int sIdx = activeSpans.get(i)[0];
                    final int eIdx = activeSpans.get(i)[1];

                    MediaPlayer curPlayer = prepped;
                    File curFile = preppedFile;
                    prepped = null;
                    preppedFile = null;

                    if (curPlayer == null) {
                        curFile = futures.get(i).get();
                        if (mySession != sessionId || !playing) {
                            if (curFile != null) curFile.delete();
                            return;
                        }
                        if (curFile == null) {
                            synchronized (mediaLock) {
                                if (mySession == sessionId && playing) {
                                    speakDevice(cleanForSpeech(rawText.substring(sIdx)), lang, mySession);
                                }
                            }
                            return;
                        }
                        curPlayer = preparePlayer(curFile);
                    }
                    if (curPlayer == null) {
                        if (curFile != null) curFile.delete();
                        continue;
                    }

                    // Start current player immediately!
                    final Object doneLock = new Object();
                    final boolean[] done = {false};
                    curPlayer.setOnCompletionListener(mp -> {
                        synchronized (doneLock) { done[0] = true; doneLock.notifyAll(); }
                    });
                    curPlayer.setOnErrorListener((mp, w, ex) -> {
                        synchronized (doneLock) { done[0] = true; doneLock.notifyAll(); }
                        return true;
                    });
                    synchronized (mediaLock) {
                        if (mySession != sessionId || !playing) {
                            try { curPlayer.release(); } catch (Exception ignored) {}
                            if (curFile != null) curFile.delete();
                            return;
                        }
                        if (mediaPlayer != null) {
                            try { mediaPlayer.release(); } catch (Exception ignored) {}
                        }
                        mediaPlayer = curPlayer;
                        curPlayer.start();
                    }
                    mainHandler.post(() -> {
                        if (mySession == sessionId && playing && listener != null) {
                            listener.onHighlightRange(sIdx, eIdx);
                        }
                    });

                    // While curPlayer is playing, pre-prepare NEXT player in background (ping-pong!)
                    if (i + 1 < activeSpans.size()) {
                        try {
                            File nf = futures.get(i + 1).get();
                            if (nf != null && mySession == sessionId && playing) {
                                MediaPlayer nmp = preparePlayer(nf);
                                if (nmp != null) {
                                    prepped = nmp;
                                    preppedFile = nf;
                                    synchronized (mediaLock) { nextMediaPlayer = nmp; }
                                } else {
                                    nf.delete();
                                }
                            }
                        } catch (Exception ignored) {}
                    }

                    // Wait for curPlayer to finish (or overlap by 140ms in Seamless mode to cut trailing silence!)
                    int dur = 0;
                    try { dur = curPlayer.getDuration(); } catch (Exception ignored) {}
                    int overlapMs = (pauseMode == 0 && prepped != null && dur > 450) ? 140 : 0;
                    synchronized (doneLock) {
                        while (!done[0] && mySession == sessionId && playing) {
                            if (overlapMs > 0) {
                                try {
                                    int pos = curPlayer.getCurrentPosition();
                                    if (dur - pos <= overlapMs) break;
                                } catch (Exception ignored) {}
                            }
                            try { doneLock.wait(30); } catch (InterruptedException ignored) { break; }
                        }
                    }
                    if (curFile != null) curFile.delete();

                    // Optional normal pause (260ms) when pauseMode == 2
                    if (pauseMode == 2 && i + 1 < activeSpans.size() && mySession == sessionId && playing) {
                        try { Thread.sleep(260); } catch (InterruptedException ignored) {}
                    }
                }
                if (mySession == sessionId && playing) {
                    mainHandler.post(() -> {
                        if (listener != null) listener.onHighlightRange(-1, -1);
                        if (mySession == sessionId && playing && listener != null) listener.onPageFinished();
                    });
                }
            } catch (Exception e) {
                synchronized (mediaLock) {
                    if (mySession == sessionId && playing) speakDevice(cleanForSpeech(rawText), lang, mySession);
                }
            } finally {
                prefetchPool.shutdownNow();
            }
        }).start();
    }

    /** Removes decorative dividers (***, ---, ___, •••) while keeping punctuation for natural intonation. */
    private static String cleanForSpeech(String s) {
        if (s == null) return "";
        String c = s.replaceAll("[\\*\\u2022\\u25CF\\u25AA\\u2605\\u273B\\u273D\\u274B~_=+#]{2,}", " ");
        c = c.replaceAll("(?m)^\\s*[\\*\\-\\u2014\\u2013_=•·\\s]{2,}\\s*$", " ");
        c = c.replaceAll("[\\*#•·~]", " ");
        c = c.replaceAll("\\s+", " ").trim();
        // Skip if only punctuation/symbols remain (no letters or digits)
        boolean hasWord = false;
        for (int i = 0; i < c.length(); i++) {
            if (Character.isLetterOrDigit(c.charAt(i))) { hasWord = true; break; }
        }
        return hasWord ? c : "";
    }

    /** Splits text by full sentences or full paragraphs (never splitting mid-sentence unless > maxLen). */
    private static List<int[]> splitChunkSpans(String text, int maxLen, boolean byParagraph) {
        List<int[]> res = new ArrayList<>();
        int n = text.length();
        int i = 0;
        while (i < n) {
            while (i < n && Character.isWhitespace(text.charAt(i))) i++;
            if (i >= n) break;

            // Find end of current sentence
            int sentEnd = i;
            while (sentEnd < n) {
                char c = text.charAt(sentEnd);
                sentEnd++;
                if (c == '.' || c == '!' || c == '?' || c == '…' || c == '\n') {
                    // Consume trailing quotes/brackets/ellipsis
                    while (sentEnd < n) {
                        char nx = text.charAt(sentEnd);
                        if (nx == '.' || nx == '!' || nx == '?' || nx == '»' || nx == '"' || nx == ')' || nx == '”') {
                            sentEnd++;
                        } else break;
                    }
                    break;
                }
            }

            if (sentEnd - i <= maxLen) {
                if (byParagraph) {
                    // Pack consecutive full sentences within the same paragraph up to maxLen
                    while (sentEnd < n && text.charAt(sentEnd - 1) != '\n') {
                        int peek = sentEnd;
                        while (peek < n && Character.isWhitespace(text.charAt(peek)) && text.charAt(peek) != '\n') peek++;
                        if (peek >= n || text.charAt(peek) == '\n') break;
                        int nextEnd = peek;
                        while (nextEnd < n) {
                            char c = text.charAt(nextEnd);
                            nextEnd++;
                            if (c == '.' || c == '!' || c == '?' || c == '…' || c == '\n') {
                                while (nextEnd < n) {
                                    char nx = text.charAt(nextEnd);
                                    if (nx == '.' || nx == '!' || nx == '?' || nx == '»' || nx == '"' || nx == ')' || nx == '”') nextEnd++;
                                    else break;
                                }
                                break;
                            }
                        }
                        if (nextEnd - i <= maxLen) sentEnd = nextEnd;
                        else break;
                    }
                }
                res.add(new int[]{i, sentEnd});
                i = sentEnd;
            } else {
                // Sentence is longer than maxLen: split cleanly at clause boundary (, ; : —)
                int subStart = i;
                while (subStart < sentEnd) {
                    while (subStart < sentEnd && Character.isWhitespace(text.charAt(subStart))) subStart++;
                    if (subStart >= sentEnd) break;
                    int subEnd = Math.min(sentEnd, subStart + maxLen);
                    if (subEnd < sentEnd) {
                        int clause = -1;
                        for (int j = subEnd; j > subStart + 30; j--) {
                            char c = text.charAt(j - 1);
                            if (c == ',' || c == ';' || c == ':' || c == '—' || c == '–') { clause = j; break; }
                        }
                        if (clause < 0) {
                            for (int j = subEnd; j > subStart + 15; j--) {
                                if (Character.isWhitespace(text.charAt(j))) { clause = j; break; }
                            }
                        }
                        if (clause > subStart) subEnd = clause;
                    }
                    res.add(new int[]{subStart, subEnd});
                    subStart = subEnd;
                }
                i = sentEnd;
            }
        }
        return res;
    }

    private File downloadOnlineTts(String text, String lang) {
        try {
            String enc = URLEncoder.encode(text, "UTF-8");
            if (selectedVoiceId != null && selectedVoiceId.startsWith("online_se_")) {
                String seVoice = selectedVoiceId.substring("online_se_".length());
                File f = fetchMp3("https://api.streamelements.com/kappa/v2/speech?voice=" + seVoice + "&text=" + enc);
                if (f != null) return f;
            }
            return fetchMp3("https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=" + lang + "&q=" + enc);
        } catch (Exception e) {
            return null;
        }
    }

    private File fetchMp3(String urlStr) {
        HttpURLConnection conn = null;
        try {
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
        final Object doneLock = new Object();
        final boolean[] done = {false};
        synchronized (mediaLock) {
            if (mySession != sessionId || !playing) return;
            try {
                if (mediaPlayer == null) {
                    mediaPlayer = new MediaPlayer();
                } else {
                    mediaPlayer.reset();
                }
                mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
                mediaPlayer.setDataSource(file.getAbsolutePath());
                mediaPlayer.setOnCompletionListener(mp -> {
                    synchronized (doneLock) { done[0] = true; doneLock.notifyAll(); }
                });
                mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                    synchronized (doneLock) { done[0] = true; doneLock.notifyAll(); }
                    return true;
                });
                mediaPlayer.prepare();
                if (Math.abs(speed - 1.0f) > 0.05f) {
                    try {
                        mediaPlayer.setPlaybackParams(mediaPlayer.getPlaybackParams().setSpeed(speed));
                    } catch (Exception ignored) {}
                }
                if (mySession == sessionId && playing) {
                    mediaPlayer.setVolume(0.82f, 0.82f);
                    mediaPlayer.start();
                } else {
                    return;
                }
            } catch (Exception e) {
                releasePlayerLocked();
                return;
            }
        }
        synchronized (doneLock) {
            while (!done[0] && mySession == sessionId && playing) {
                try { doneLock.wait(50); } catch (InterruptedException ignored) { break; }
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
        synchronized (mediaLock) {
            if (tts != null) {
                try { tts.shutdown(); } catch (Exception ignored) {}
                tts = null;
            }
        }
    }
}
