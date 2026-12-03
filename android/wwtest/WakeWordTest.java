import my.raj.jarvis.WakeWord;
import java.io.*;
import java.nio.*;
import java.nio.file.*;

/** Runs the phone's detector on WAV clips (16 kHz mono) and prints the best score. */
public class WakeWordTest {
    public static void main(String[] args) throws Exception {
        String m = args[0];
        WakeWord ww = new WakeWord(Files.readAllBytes(Paths.get(m, "melspectrogram.onnx")),
            Files.readAllBytes(Paths.get(m, "embedding_model.onnx")), Files.readAllBytes(Paths.get(m, "hey_jarvis_v0.1.onnx")));
        boolean failed = false;
        for (int a = 1; a < args.length; a++) {
            byte[] wav = Files.readAllBytes(Paths.get(args[a]));
            int at = 12;
            ByteBuffer h = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
            while (!(wav[at] == 'd' && wav[at + 1] == 'a' && wav[at + 2] == 't' && wav[at + 3] == 'a')) at += 8 + h.getInt(at + 4);
            int len = Math.min(h.getInt(at + 4), wav.length - at - 8);
            ByteBuffer b = ByteBuffer.wrap(wav, at + 8, len).order(ByteOrder.LITTLE_ENDIAN);
            short[] pcm = new short[16000 + len / 2 + 16000];
            for (int i = 16000; b.remaining() >= 2; i++) pcm[i] = b.getShort();
            ww.reset();
            float best = 0;
            short[] chunk = new short[WakeWord.CHUNK];
            for (int i = 0; i + WakeWord.CHUNK <= pcm.length; i += WakeWord.CHUNK) {
                System.arraycopy(pcm, i, chunk, 0, WakeWord.CHUNK);
                best = Math.max(best, ww.process(chunk));
            }
            boolean positive = args[a].contains("jarvis");
            boolean ok = positive ? best > 0.5f : best < 0.2f;
            failed |= !ok;
            System.out.printf("%s best %.3f %s%n", args[a], best, ok ? "OK" : "FAIL");
        }
        if (failed) System.exit(1);
    }
}
