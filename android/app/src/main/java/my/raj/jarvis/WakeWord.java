package my.raj.jarvis;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Iterator;

/**
 * "Hey Jarvis" detector, running fully on the phone with openWakeWord's models.
 * Feed it 1280 samples (80 ms of 16 kHz mono audio) at a time; it returns a
 * score from 0 to 1. Plain Java so it can be tested off the phone.
 */
public final class WakeWord implements AutoCloseable {
    public static final int CHUNK = 1280;
    private static final int CONTEXT = 480;
    private static final int MEL_WINDOW = 76;
    private static final int FEATURES = 16;

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession mel, embed, keyword;
    private final String melIn, embedIn, keywordIn;
    private final short[] raw = new short[CHUNK + CONTEXT];
    private final ArrayDeque<float[]> mels = new ArrayDeque<>();
    private final ArrayDeque<float[]> feats = new ArrayDeque<>();

    public WakeWord(byte[] melModel, byte[] embedModel, byte[] keywordModel) throws Exception {
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        opts.setIntraOpNumThreads(1);
        mel = env.createSession(melModel, opts);
        embed = env.createSession(embedModel, opts);
        keyword = env.createSession(keywordModel, opts);
        melIn = mel.getInputNames().iterator().next();
        embedIn = embed.getInputNames().iterator().next();
        keywordIn = keyword.getInputNames().iterator().next();
        reset();
    }

    /** Forget what was heard, e.g. after Jarvis has spoken. */
    public void reset() {
        java.util.Arrays.fill(raw, (short) 0);
        mels.clear();
        feats.clear();
        for (int i = 0; i < MEL_WINDOW; i++) {
            float[] ones = new float[32];
            java.util.Arrays.fill(ones, 1f);
            mels.add(ones);
        }
    }

    public float process(short[] chunk) throws Exception {
        System.arraycopy(raw, CHUNK, raw, 0, CONTEXT);
        System.arraycopy(chunk, 0, raw, CONTEXT, CHUNK);

        FloatBuffer audio = FloatBuffer.allocate(raw.length);
        for (short s : raw) audio.put(s);
        audio.rewind();
        try (OnnxTensor in = OnnxTensor.createTensor(env, audio, new long[] {1, raw.length});
             OrtSession.Result out = mel.run(Collections.singletonMap(melIn, in))) {
            float[][][][] m = (float[][][][]) out.get(0).getValue();
            for (float[] frame : m[0][0]) {
                float[] f = new float[32];
                for (int j = 0; j < 32; j++) f[j] = frame[j] / 10f + 2f;
                mels.add(f);
            }
        }
        while (mels.size() > MEL_WINDOW) mels.poll();

        FloatBuffer window = FloatBuffer.allocate(MEL_WINDOW * 32);
        for (float[] f : mels) window.put(f);
        window.rewind();
        try (OnnxTensor in = OnnxTensor.createTensor(env, window, new long[] {1, MEL_WINDOW, 32, 1});
             OrtSession.Result out = embed.run(Collections.singletonMap(embedIn, in))) {
            float[][][][] e = (float[][][][]) out.get(0).getValue();
            feats.add(e[0][0][0].clone());
        }
        while (feats.size() > FEATURES) feats.poll();
        if (feats.size() < FEATURES) return 0f;

        FloatBuffer recent = FloatBuffer.allocate(FEATURES * 96);
        for (Iterator<float[]> it = feats.iterator(); it.hasNext(); ) recent.put(it.next());
        recent.rewind();
        try (OnnxTensor in = OnnxTensor.createTensor(env, recent, new long[] {1, FEATURES, 96});
             OrtSession.Result out = keyword.run(Collections.singletonMap(keywordIn, in))) {
            float[][] score = (float[][]) out.get(0).getValue();
            return score[0][0];
        }
    }

    @Override
    public void close() throws Exception {
        mel.close();
        embed.close();
        keyword.close();
    }
}
