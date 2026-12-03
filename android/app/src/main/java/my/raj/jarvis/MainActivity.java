package my.raj.jarvis;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/** The HUD: the core in the middle, tap it to talk. Listening switches itself on. */
public class MainActivity extends Activity implements ListenService.Listener {
    private static final int CYAN = 0xFF46D7FF, BG = 0xFF060D14, DIM = 0xFF7F95A6, TEXT = 0xFFE3F4FB, PANEL = 0xFF0C1822;

    private SharedPreferences prefs;
    private LinearLayout pairBox, mainBox, settings;
    private TextView status, log, battery, listenSwitch;
    private CoreView core;
    private EditText code, typed;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("jarvis", Context.MODE_PRIVATE);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        LinearLayout root = column();
        root.setPadding(dp(20), dp(28), dp(20), dp(28));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.addView(root);
        setContentView(scroll);

        TextView title = text("J . A . R . V . I . S", 15, CYAN);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(0.2f);
        title.setGravity(Gravity.CENTER);
        root.addView(title, full());

        core = new CoreView(this);
        core.setOnClickListener(v -> talk());
        LinearLayout.LayoutParams cp = full();
        cp.topMargin = dp(10);
        root.addView(core, cp);

        status = text("", 17, TEXT);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(4), 0, dp(2));
        root.addView(status, full());
        TextView hint = text("Say \"Hey Jarvis\" or tap the core", 13, DIM);
        hint.setGravity(Gravity.CENTER);
        root.addView(hint, full());

        // Pairing, once.
        pairBox = column();
        pairBox.setPadding(0, dp(18), 0, 0);
        pairBox.addView(text("Pair this phone", 18, TEXT));
        pairBox.addView(text("Send /pair to Jarvis in Telegram, then type the 6 digit code.", 14, DIM));
        code = field("Code", InputType.TYPE_CLASS_NUMBER);
        pairBox.addView(code);
        pairBox.addView(button("Pair", v -> pair(), true));
        root.addView(pairBox);

        // Everyday.
        mainBox = column();
        listenSwitch = pill();
        listenSwitch.setOnClickListener(v -> toggle());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.gravity = Gravity.CENTER_HORIZONTAL;
        sp.topMargin = dp(16);
        mainBox.addView(listenSwitch, sp);

        log = text("", 15, TEXT);
        log.setPadding(dp(16), dp(14), dp(16), dp(14));
        log.setBackground(panel(0x5546D7FF));
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(18);
        mainBox.addView(log, lp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        typed = field("Type to Jarvis", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        typed.setImeOptions(EditorInfo.IME_ACTION_SEND);
        typed.setOnEditorActionListener((v, id, e) -> { if (id == EditorInfo.IME_ACTION_SEND) { sendTyped(); return true; } return false; });
        row.addView(typed, new LinearLayout.LayoutParams(0, -2, 1));
        Button send = button("➤", v -> sendTyped(), true);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(54), dp(50));
        bp.leftMargin = dp(10);
        bp.topMargin = dp(14);
        row.addView(send, bp);
        mainBox.addView(row, full());

        TextView more = text("Settings ▾", 14, DIM);
        more.setPadding(0, dp(22), 0, dp(6));
        more.setGravity(Gravity.CENTER);
        more.setOnClickListener(v -> settings.setVisibility(settings.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        mainBox.addView(more, full());

        settings = column();
        settings.setVisibility(View.GONE);
        TextView sens = text("", 14, DIM);
        settings.addView(sens);
        SeekBar bar = new SeekBar(this);
        bar.setMax(50);
        float thr = prefs.getFloat("wake_threshold", 0.5f);
        bar.setProgress(Math.round((0.8f - thr) * 100));
        sens.setText(sensLabel(thr));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) {
                float t = 0.8f - p / 100f;
                prefs.edit().putFloat("wake_threshold", t).apply();
                sens.setText(sensLabel(t));
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        settings.addView(bar);
        battery = text("", 14, CYAN);
        battery.setPadding(0, dp(14), 0, dp(4));
        battery.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))));
        settings.addView(battery);
        settings.addView(text("Samsung: also add Jarvis to Settings > Battery > Background usage limits > Never sleeping apps.", 13, DIM));
        settings.addView(button("Unpair this phone", v -> {
            prefs.edit().putBoolean("paired", false).apply();
            stopService(new Intent(this, ListenService.class));
            refresh();
        }, false));
        mainBox.addView(settings, full());
        root.addView(mainBox, full());

        requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ListenService.listener = this;
        autoStart();
        refresh();
    }

    @Override
    protected void onPause() {
        ListenService.listener = null;
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        autoStart();
        refresh();
    }

    private boolean micOk() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** Listening is on unless he switched it off. */
    private void autoStart() {
        if (prefs.getBoolean("paired", false) && prefs.getBoolean("listen", true) && micOk() && !ListenService.running) {
            startForegroundService(new Intent(this, ListenService.class));
        }
    }

    private void refresh() {
        boolean paired = prefs.getBoolean("paired", false);
        pairBox.setVisibility(paired ? View.GONE : View.VISIBLE);
        mainBox.setVisibility(paired ? View.VISIBLE : View.GONE);
        boolean on = ListenService.running || (paired && prefs.getBoolean("listen", true) && micOk());
        listenSwitch.setText(on ? "●  Always listening: ON" : "○  Always listening: OFF");
        listenSwitch.setTextColor(on ? BG : DIM);
        listenSwitch.setBackground(on ? solid(CYAN) : panel(0x667F95A6));
        if (!paired) { status.setText("Not paired yet"); core.setState(CoreView.OFF); }
        else if (!micOk()) { status.setText("Allow the microphone to use Jarvis"); core.setState(CoreView.OFF); }
        else if (ListenService.running) onStatus(ListenService.status);
        else { status.setText(on ? "Starting…" : "Sleeping. Tap the core to talk."); core.setState(on ? CoreView.IDLE : CoreView.OFF); }
        boolean free = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        battery.setText(free ? "Battery: unrestricted ✓" : "⚠ Tap here so Android doesn't stop Jarvis in the background");
        if (log.getText().length() == 0) log.setText(prefs.getString("last", "Good evening, sir. Say \"Hey Jarvis\", wait for the beep, then speak."));
    }

    private void toggle() {
        if (!micOk()) { requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1); return; }
        boolean on = !prefs.getBoolean("listen", true);
        prefs.edit().putBoolean("listen", on).apply();
        if (on) startForegroundService(new Intent(this, ListenService.class));
        else stopService(new Intent(this, ListenService.class));
        status.postDelayed(this::refresh, 300);
    }

    private void talk() {
        if (!prefs.getBoolean("paired", false)) return;
        if (!micOk()) { requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1); return; }
        startForegroundService(new Intent(this, ListenService.class).setAction(ListenService.TALK));
    }

    private void pair() {
        String c = code.getText().toString().trim();
        if (c.length() != 6) { status.setText("The code has 6 digits."); return; }
        status.setText("Pairing…");
        new Thread(() -> {
            String result;
            try {
                JarvisApi.Reply r = JarvisApi.pair(c);
                if (r.status == 200) { prefs.edit().putBoolean("paired", true).putBoolean("listen", true).apply(); result = null; }
                else result = r.error;
            } catch (Exception e) {
                result = "No connection: " + e.getMessage();
            }
            String err = result;
            runOnUiThread(() -> {
                if (err == null) { code.setText(""); autoStart(); }
                refresh();
                if (err != null) status.setText(err);
            });
        }).start();
    }

    private void sendTyped() {
        String t = typed.getText().toString().trim();
        if (t.isEmpty()) return;
        typed.setText("");
        status.setText("Thinking…");
        core.setState(CoreView.THINKING);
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
        runOnUiThread(() -> {
            status.setText(s);
            core.setState(s.startsWith("Listening") ? CoreView.LISTENING : s.startsWith("Thinking") ? CoreView.THINKING
                    : s.startsWith("Speaking") ? CoreView.SPEAKING : ListenService.running ? CoreView.IDLE : CoreView.OFF);
        });
    }

    @Override
    public void onExchange(String heard, String say) {
        String line = "You: " + heard + "\n\nJarvis: " + say;
        prefs.edit().putString("last", line).apply();
        runOnUiThread(() -> log.setText(line));
    }

    private String sensLabel(float t) {
        return "Wake word sensitivity: " + (t <= 0.4f ? "high (may wake by mistake)" : t >= 0.65f ? "low (say it clearly)" : "normal (recommended)");
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams full() { return new LinearLayout.LayoutParams(-1, -2); }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private TextView pill() {
        TextView t = text("", 15, BG);
        t.setPadding(dp(22), dp(10), dp(22), dp(10));
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private EditText field(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setTextColor(TEXT);
        e.setHintTextColor(DIM);
        e.setBackground(panel(0x4446D7FF));
        e.setPadding(dp(16), dp(13), dp(16), dp(13));
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(14);
        e.setLayoutParams(lp);
        return e;
    }

    private Button button(String label, View.OnClickListener click, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(primary ? BG : CYAN);
        b.setBackground(primary ? solid(CYAN) : panel(0x8846D7FF));
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(50));
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
    }

    private GradientDrawable solid(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(26));
        return g;
    }

    private GradientDrawable panel(int border) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(PANEL);
        g.setCornerRadius(dp(16));
        g.setStroke(dp(1), border);
        return g;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
