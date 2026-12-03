package my.raj.jarvis;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/** Setup screen: pair once, switch listening on, and see what was said. */
public class MainActivity extends Activity implements ListenService.Listener {
    private static final int GOLD = 0xFFE8B45A, BG = 0xFF0B1014, DIM = 0xFF8A9BA8, TEXT = 0xFFE6EDF2, PANEL = 0xFF131B21;

    private SharedPreferences prefs;
    private LinearLayout pairBox, mainBox;
    private TextView status, log, battery;
    private Button toggle;
    private EditText code, typed;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("jarvis", Context.MODE_PRIVATE);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        LinearLayout root = column();
        root.setPadding(dp(22), dp(36), dp(22), dp(22));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.addView(root);
        setContentView(scroll);

        TextView title = text("J A R V I S", 26, GOLD);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        root.addView(title);
        status = text("", 15, DIM);
        status.setPadding(0, dp(6), 0, dp(18));
        root.addView(status);

        // Pairing, once.
        pairBox = column();
        pairBox.addView(text("Pair this phone", 18, TEXT));
        pairBox.addView(text("Send /pair to Jarvis in Telegram, then type the 6 digit code here.", 14, DIM));
        code = field("Code", InputType.TYPE_CLASS_NUMBER);
        pairBox.addView(code);
        pairBox.addView(button("Pair", v -> pair()));
        root.addView(pairBox);

        // Everyday screen.
        mainBox = column();
        toggle = button("", v -> toggle());
        mainBox.addView(toggle);
        mainBox.addView(button("Talk now", v -> startService(new Intent(this, ListenService.class).setAction(ListenService.TALK))));

        typed = field("Or type to Jarvis", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        mainBox.addView(typed);
        mainBox.addView(button("Send", v -> sendTyped()));

        TextView sens = text("", 14, DIM);
        sens.setPadding(0, dp(18), 0, 0);
        mainBox.addView(sens);
        SeekBar bar = new SeekBar(this);
        bar.setMax(50);
        float thr = prefs.getFloat("threshold", 0.5f);
        bar.setProgress(Math.round((0.8f - thr) * 100));
        sens.setText(sensLabel(thr));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) {
                float t = 0.8f - p / 100f;
                prefs.edit().putFloat("threshold", t).apply();
                sens.setText(sensLabel(t));
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        mainBox.addView(bar);

        battery = text("", 14, GOLD);
        battery.setPadding(0, dp(14), 0, dp(4));
        battery.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))));
        mainBox.addView(battery);

        log = text("", 15, TEXT);
        log.setPadding(dp(14), dp(12), dp(14), dp(12));
        log.setBackground(panel());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(16);
        mainBox.addView(log, lp);
        mainBox.addView(button("Unpair this phone", v -> { prefs.edit().putBoolean("paired", false).apply(); stopService(new Intent(this, ListenService.class)); refresh(); }));
        root.addView(mainBox);

        requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ListenService.listener = this;
        refresh();
    }

    @Override
    protected void onPause() {
        ListenService.listener = null;
        super.onPause();
    }

    private void refresh() {
        boolean paired = prefs.getBoolean("paired", false);
        pairBox.setVisibility(paired ? View.GONE : View.VISIBLE);
        mainBox.setVisibility(paired ? View.VISIBLE : View.GONE);
        toggle.setText(ListenService.running ? "Stop listening" : "Start listening");
        status.setText(paired ? (ListenService.running ? ListenService.status : "Off. Tap Start listening.") : "Not paired yet");
        boolean free = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        battery.setText(free ? "Battery: unrestricted ✓" : "Tap here so Android doesn't stop Jarvis in the background");
        if (log.getText().length() == 0) log.setText(prefs.getString("last", "Say \"Hey Jarvis\", wait for the beep, then speak."));
    }

    private void toggle() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        if (ListenService.running) stopService(new Intent(this, ListenService.class));
        else startForegroundService(new Intent(this, ListenService.class));
        status.postDelayed(this::refresh, 400);
    }

    private void pair() {
        String c = code.getText().toString().trim();
        if (c.length() != 6) { status.setText("The code has 6 digits."); return; }
        status.setText("Pairing…");
        new Thread(() -> {
            String result;
            try {
                JarvisApi.Reply r = JarvisApi.pair(c);
                if (r.status == 200) {
                    prefs.edit().putBoolean("paired", true).apply();
                    result = null;
                } else result = r.error;
            } catch (Exception e) {
                result = "No connection: " + e.getMessage();
            }
            String err = result;
            runOnUiThread(() -> {
                refresh();
                if (err != null) status.setText(err);
                else { status.setText("Paired. Tap Start listening."); code.setText(""); }
            });
        }).start();
    }

    private void sendTyped() {
        String t = typed.getText().toString().trim();
        if (t.isEmpty()) return;
        typed.setText("");
        status.setText("Thinking…");
        new Thread(() -> {
            String say;
            try {
                JarvisApi.Reply r = JarvisApi.askText(t);
                if (r.status == 401) { prefs.edit().putBoolean("paired", false).apply(); say = "Not paired any more. Pair again."; }
                else say = r.error != null ? r.error : r.json().optString("say");
            } catch (Exception e) {
                say = "No connection: " + e.getMessage();
            }
            String s = say;
            runOnUiThread(() -> { onExchange(t, s); refresh(); });
        }).start();
    }

    @Override
    public void onStatus(String s) {
        runOnUiThread(() -> { status.setText(s); toggle.setText(ListenService.running ? "Stop listening" : "Start listening"); });
    }

    @Override
    public void onExchange(String heard, String say) {
        String line = "You: " + heard + "\n\nJarvis: " + say;
        prefs.edit().putString("last", line).apply();
        runOnUiThread(() -> log.setText(line));
    }

    private String sensLabel(float t) {
        return "Wake word sensitivity: " + (t <= 0.4f ? "high (may wake by mistake)" : t >= 0.65f ? "low (say it clearly)" : "normal");
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private EditText field(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setTextColor(TEXT);
        e.setHintTextColor(DIM);
        e.setBackground(panel());
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(14);
        e.setLayoutParams(lp);
        return e;
    }

    private Button button(String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(BG);
        b.setTextSize(16);
        GradientDrawable g = new GradientDrawable();
        g.setColor(GOLD);
        g.setCornerRadius(dp(12));
        b.setBackground(g);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
    }

    private GradientDrawable panel() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(PANEL);
        g.setCornerRadius(dp(12));
        g.setStroke(dp(1), 0x33E8B45A);
        return g;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
