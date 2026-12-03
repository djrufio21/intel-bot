package my.raj.jarvis;

import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import org.json.JSONObject;

/** Talks to the Jarvis brain on Cloudflare. Every request is signed by the phone. */
final class JarvisApi {
    static final String BASE = "https://intel-bot-grab.raj-intel.workers.dev";
    private static long lastTs = 0;

    static final class Reply {
        int status;
        byte[] body;
        String error;
        JSONObject json() {
            try { return new JSONObject(new String(body, "UTF-8")); } catch (Exception e) { return new JSONObject(); }
        }
    }

    static Reply pair(String code) throws Exception {
        DeviceKey.create();
        JSONObject req = new JSONObject()
                .put("code", code.trim())
                .put("public_key", DeviceKey.publicKey())
                .put("name", Build.MANUFACTURER + " " + Build.MODEL);
        return post("/jarvis/device/pair", "application/json", req.toString().getBytes("UTF-8"), false);
    }

    static Reply askAudio(byte[] wav) throws Exception {
        return post("/jarvis/device/ask", "audio/wav", wav, true);
    }

    static Reply askText(String text) throws Exception {
        return post("/jarvis/device/ask", "application/json", new JSONObject().put("text", text).toString().getBytes("UTF-8"), true);
    }

    static Reply voice(String text) throws Exception {
        return post("/jarvis/device/voice", "application/json", new JSONObject().put("text", text).toString().getBytes("UTF-8"), true);
    }

    private static synchronized long nextTs() {
        long ts = Math.max(System.currentTimeMillis(), lastTs + 1);
        lastTs = ts;
        return ts;
    }

    private static Reply post(String path, String type, byte[] body, boolean signed) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", type);
        c.setRequestProperty("User-Agent", "JarvisAndroid/1");
        if (signed) {
            long ts = nextTs();
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest(body)) hex.append(String.format("%02x", b));
            c.setRequestProperty("X-Jarvis-Ts", Long.toString(ts));
            c.setRequestProperty("X-Jarvis-Sig", DeviceKey.sign(ts + "\n" + path + "\n" + hex));
        }
        try (OutputStream o = c.getOutputStream()) { o.write(body); }
        Reply r = new Reply();
        r.status = c.getResponseCode();
        InputStream in = r.status >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        if (in != null) {
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
            in.close();
        }
        r.body = buf.toByteArray();
        if (r.status >= 400) r.error = r.json().optString("error", "HTTP " + r.status);
        c.disconnect();
        return r;
    }
}
