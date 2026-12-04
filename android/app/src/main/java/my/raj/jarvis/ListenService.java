package my.raj.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.IBinder;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Keeps the microphone open in the background, even with the screen off,
 * and wakes up on "Hey Jarvis". Nothing leaves the phone until the wake word
 * is heard; then only what you say next is sent to Jarvis.
 */
public class ListenService extends Service {
    static final String STOP = "my.raj.jarvis.STOP";
    static final String TALK = "my.raj.jarvis.TALK";
    private static final String TAG = "Jarvis";
    private static final int RATE = 16000;
    private static final int ONGOING_ID = 1, ANSWER_ID = 2;

    interface Listener { void onStatus(String status); void onExchange(String heard, String say); }
    static volatile Listener listener;
    static volatile boolean running;
    static volatile String status = "Off";

    private volatile boolean stop, talkNow;
    private Thread loop;
    private PowerManager.WakeLock wake;
    private TextToSpeech tts;
    private volatile boolean ttsReady;
    private volatile android.speech.tts.Voice maleVoice;

    /** Google's British male voices, offline ones first. */
    private android.speech.tts.Voice pickMaleVoice() {
        try {
            String[] male = {"gbd", "rjs", "gbb"};
            android.speech.tts.Voice best = null;
            for (String m : male) {
                for (android.speech.tts.Voice v : tts.getVoices()) {
                    String n = v.getName().toLowerCase(Locale.ROOT);
                    if (!n.startsWith("en-gb") || !n.contains(m)) continue;
                    if (!v.isNetworkConnectionRequired()) return v;
                    if (best == null) best = v;
                }
            }
            return best;
        } catch (Exception e) {
            return null;
        }
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("listen", "Listening", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("answer", "Answers", NotificationManager.IMPORTANCE_DEFAULT));
        tts = new TextToSpeech(this, s -> {
            if (s != TextToSpeech.SUCCESS) return;
            tts.setLanguage(new Locale("en", "GB"));
            maleVoice = pickMaleVoice();
            if (maleVoice != null) tts.setVoice(maleVoice);
            tts.setSpeechRate(1.05f);
            ttsReady = true;
        }, "com.google.android.tts");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (STOP.equals(action)) { prefs().edit().putBoolean("listen", false).apply(); stopSelf(); return START_NOT_STICKY; }
        startForeground(ONGOING_ID, ongoing("Say \"Hey Jarvis\""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        if (TALK.equals(action)) talkNow = true;
        if (loop == null) {
            stop = false;
            running = true;
            wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:listen");
            wake.acquire();
            loop = new Thread(this::run, "jarvis-listen");
            loop.start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stop = true;
        running = false;
        if (loop != null) loop.interrupt();
        loop = null;
        if (wake != null && wake.isHeld()) wake.release();
        if (tts != null) tts.shutdown();
        setStatus("Off");
        super.onDestroy();
    }

    private Notification ongoing(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent off = PendingIntent.getService(this, 1, new Intent(this, ListenService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent talk = PendingIntent.getService(this, 2, new Intent(this, ListenService.class).setAction(TALK), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "listen")
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Jarvis")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Talk", talk).build())
                .addAction(new Notification.Action.Builder(null, "Stop", off).build())
                .build();
    }

    private void setStatus(String s) {
        status = s;
        Listener l = listener;
        if (l != null) l.onStatus(s);
        if (running) getSystemService(NotificationManager.class).notify(ONGOING_ID, ongoing(s));
    }

    private void run() {
        WakeWord ww = null;
        AudioRecord rec = null;
        try {
            ww = new WakeWord(asset("melspectrogram.onnx"), asset("embedding_model.onnx"), asset("hey_jarvis.onnx"));
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, WakeWord.CHUNK * 2 * 8));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("Microphone unavailable");
            rec.startRecording();
            setStatus("Say \"Hey Jarvis\"");
            short[] chunk = new short[WakeWord.CHUNK];
            float noise = 200f;
            while (!stop) {
                if (!readFully(rec, chunk)) continue;
                float rms = rms(chunk);
                if (rms < noise * 2f) noise = noise * 0.95f + rms * 0.05f;
                float threshold = prefs().getFloat("wake_threshold", 0.5f);
                boolean woke = ww.process(chunk) >= threshold;
                if (!woke && !talkNow) continue;
                talkNow = false;
                // A conversation: keep going while he keeps talking.
                int startWait = 50; // 4 seconds to begin speaking after the wake word
                while (!stop) {
                    rec.stop(); // so the beep itself isn't recorded
                    beep(startWait > 50 ? 60 : 120);
                    rec.startRecording();
                    setStatus("Listening…");
                    byte[] wav = record(rec, chunk, noise, startWait);
                    if (wav == null) break;
                    rec.stop();
                    boolean more = answer(wav);
                    rec.startRecording();
                    if (!more) break;
                    startWait = 70; // 5.6 seconds for a follow-up such as "yes, send it"
                }
                ww.reset();
                if (!prefs().getBoolean("listen", true)) break; // he only tapped to talk
                setStatus("Say \"Hey Jarvis\"");
            }
        } catch (Exception e) {
            Log.e(TAG, "listen loop", e);
            setStatus("Stopped: " + e.getMessage());
        } finally {
            if (rec != null) { try { rec.stop(); } catch (Exception ignored) {} rec.release(); }
            if (ww != null) { try { ww.close(); } catch (Exception ignored) {} }
            stopSelf();
        }
    }

    /** Records until he stops talking. Null if he never started. */
    private byte[] record(AudioRecord rec, short[] chunk, float noise, int startWait) {
        float speech = Math.max(noise * 3f, 350f);
        List<short[]> got = new ArrayList<>();
        boolean started = false;
        int quiet = 0, loudCount = 1;
        for (int i = 0; i < 160 && !stop; i++) { // 12.8 seconds at most
            if (!readFully(rec, chunk)) continue;
            boolean loud = rms(chunk) > speech;
            if (!started) {
                got.add(chunk.clone());
                if (got.size() > 4) got.remove(0); // keep a little lead-in
                if (loud) started = true;
                else if (i >= startWait) return null;
                continue;
            }
            got.add(chunk.clone());
            if (loud) loudCount++;
            quiet = loud ? 0 : quiet + 1;
            if (quiet >= 9) break; // about 0.7 s of silence
        }
        if (!started || loudCount < 5) return null; // under 0.4 s of speech: a noise, not a request
        return wav(got);
    }

    /** Sends what he said and speaks the answer. True if Jarvis expects a reply. */
    private boolean answer(byte[] wav) {
        setStatus("Thinking…");
        try {
            JarvisApi.Reply r = JarvisApi.askAudio(wav);
            if (r.status == 401) {
                prefs().edit().putBoolean("paired", false).apply();
                notifyAnswer("Jarvis isn't paired", "Open the app and pair again (send /pair in Telegram).", null);
                setStatus("Not paired");
                stop = true;
                return false;
            }
            if (r.error != null) { speakLocal("Sorry sir, I couldn't reach my brain."); return false; }
            JSONObject j = r.json();
            if (j.optBoolean("silent")) return false;
            String heard = j.optString("heard"), say = j.optString("say");
            Listener l = listener;
            if (l != null) l.onExchange(heard, say);
            JSONArray buttons = j.optJSONArray("buttons");
            String link = buttons != null && buttons.length() > 0 ? buttons.getJSONObject(0).optString("url", null) : null;
            String label = buttons != null && buttons.length() > 0 ? buttons.getJSONObject(0).optString("text", "Open") : null;
            notifyAnswer(heard, say, link == null ? null : new String[] {label, link});
            setStatus("Speaking…");
            speak(say);
            return j.optBoolean("waiting"); // only keep listening when Jarvis asked him to confirm
        } catch (Exception e) {
            Log.e(TAG, "answer", e);
            speakLocal("Sorry sir, no connection.");
            return false;
        }
    }

    private void speak(String say) {
        if (say == null || say.isEmpty()) return;
        if (ttsReady && maleVoice != null) { speakLocal(say); return; }
        try {
            JarvisApi.Reply v = JarvisApi.voice(say);
            if (v.status == 200 && v.body.length > 0) {
                File f = new File(getCacheDir(), "answer.mp3");
                try (FileOutputStream o = new FileOutputStream(f)) { o.write(v.body); }
                CountDownLatch done = new CountDownLatch(1);
                MediaPlayer mp = new MediaPlayer();
                mp.setDataSource(f.getPath());
                mp.setOnCompletionListener(p -> done.countDown());
                mp.setOnErrorListener((p, a, b) -> { done.countDown(); return true; });
                mp.prepare();
                mp.start();
                done.await(120, TimeUnit.SECONDS);
                mp.release();
                return;
            }
        } catch (Exception e) {
            Log.w(TAG, "server voice failed", e);
        }
        speakLocal(say);
    }

    private void speakLocal(String say) {
        if (!ttsReady) return;
        CountDownLatch done = new CountDownLatch(1);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) { done.countDown(); }
            @Override public void onError(String id) { done.countDown(); }
        });
        tts.speak(say, TextToSpeech.QUEUE_FLUSH, null, "a");
        try { done.await(120, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
    }

    private void notifyAnswer(String heard, String say, String[] button) {
        Notification.Builder b = new Notification.Builder(this, "answer")
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(heard == null || heard.isEmpty() ? "Jarvis" : "“" + heard + "”")
                .setContentText(say)
                .setStyle(new Notification.BigTextStyle().bigText(say))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(this, 3, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (button != null) {
            PendingIntent go = PendingIntent.getActivity(this, 4, new Intent(Intent.ACTION_VIEW, Uri.parse(button[1])), PendingIntent.FLAG_IMMUTABLE);
            b.addAction(new Notification.Action.Builder(null, button[0], go).build());
        }
        getSystemService(NotificationManager.class).notify(ANSWER_ID, b.build());
    }

    private void beep(int ms) {
        try {
            ToneGenerator t = new ToneGenerator(AudioManager.STREAM_MUSIC, 60);
            t.startTone(ToneGenerator.TONE_PROP_BEEP, ms);
            Thread.sleep(ms + 40);
            t.release();
        } catch (Exception ignored) {}
    }

    private SharedPreferences prefs() { return getSharedPreferences("jarvis", Context.MODE_PRIVATE); }

    private byte[] asset(String name) throws Exception {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toByteArray();
        }
    }

    private static boolean readFully(AudioRecord rec, short[] buf) {
        int off = 0;
        while (off < buf.length) {
            int n = rec.read(buf, off, buf.length - off);
            if (n <= 0) return false;
            off += n;
        }
        return true;
    }

    private static float rms(short[] s) {
        double sum = 0;
        for (short v : s) sum += (double) v * v;
        return (float) Math.sqrt(sum / s.length);
    }

    private static byte[] wav(List<short[]> chunks) {
        int samples = chunks.size() * WakeWord.CHUNK;
        ByteBuffer b = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + samples * 2).put("WAVE".getBytes());
        b.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1).putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes()).putInt(samples * 2);
        for (short[] c : chunks) for (short v : c) b.putShort(v);
        return b.array();
    }
}
