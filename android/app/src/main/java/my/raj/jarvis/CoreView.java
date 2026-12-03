package my.raj.jarvis;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** The glowing core in the middle of the screen. It moves differently for each state. */
public class CoreView extends View {
    static final int OFF = 0, IDLE = 1, LISTENING = 2, THINKING = 3, SPEAKING = 4;
    private static final int CYAN = 0xFF46D7FF, WHITE = 0xFFE1FAFF, AMBER = 0xFFFFB347;

    private int state = OFF;
    private float spin, tickSpin, pulse;
    private long last;
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path hex = new Path();

    public CoreView(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null); // needed for the glow
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.BUTT);
        glow.setStyle(Paint.Style.STROKE);
        setClickable(true);
    }

    void setState(int s) {
        state = s;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int size = MeasureSpec.getSize(w);
        setMeasuredDimension(size, size);
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = System.nanoTime();
        float dt = last == 0 ? 0 : Math.min((now - last) / 1e9f, 0.05f);
        last = now;
        float speed = state == THINKING ? 220 : state == LISTENING ? 70 : state == SPEAKING ? 40 : state == IDLE ? 14 : 4;
        spin = (spin + speed * dt) % 360;
        tickSpin = (tickSpin - speed * 0.25f * dt + 360) % 360;
        pulse += dt * (state == SPEAKING ? 9 : state == LISTENING ? 5 : 1.6f);

        float cx = getWidth() / 2f, cy = getHeight() / 2f, R = getWidth() / 2f * 0.92f;
        boolean on = state != OFF;
        int color = state == THINKING ? AMBER : CYAN;
        float level = on ? 1f : 0.35f;
        float beat = (float) (0.5 + 0.5 * Math.sin(pulse));

        // soft light behind everything
        fill.setShader(new RadialGradient(cx, cy, R, withAlpha(color, (int) (70 * level + 30 * beat * level)), 0x00000000, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, R, fill);
        fill.setShader(null);

        // outer ring and ticks
        stroke(c, cx, cy, R, R * 0.012f, withAlpha(color, (int) (120 * level)), false);
        c.save();
        c.rotate(tickSpin, cx, cy);
        for (int i = 0; i < 72; i++) {
            boolean big = i % 6 == 0;
            double a = Math.toRadians(i * 5);
            float r1 = R * 0.91f, r2 = big ? R * 0.82f : R * 0.865f;
            line.setColor(withAlpha(color, (int) ((big ? 210 : 110) * level)));
            line.setStrokeWidth(R * (big ? 0.016f : 0.009f));
            c.drawLine(cx + r1 * (float) Math.cos(a), cy + r1 * (float) Math.sin(a), cx + r2 * (float) Math.cos(a), cy + r2 * (float) Math.sin(a), line);
        }
        c.restore();

        // five arcs that turn
        float ar = R * 0.72f;
        box.set(cx - ar, cy - ar, cx + ar, cy + ar);
        for (int k = 0; k < 5; k++) {
            float start = spin + k * 72 + 8;
            float sweep = state == LISTENING ? 40 + 14 * beat : 52;
            arc(c, start, sweep, R * 0.075f, withAlpha(color, (int) (255 * level)));
        }

        // inner ring, counter turning dashes
        float ir = R * 0.55f;
        box.set(cx - ir, cy - ir, cx + ir, cy + ir);
        for (int k = 0; k < 24; k++) arc(c, -spin * 0.6f + k * 15, 9, R * 0.018f, withAlpha(color, (int) (150 * level)));

        // hexagon core
        float hr = R * (0.38f + (state == SPEAKING ? 0.03f * beat : 0));
        hexagon(cx, cy, hr);
        glow.setStrokeWidth(R * 0.035f);
        glow.setColor(withAlpha(color, (int) (255 * level)));
        glow.setMaskFilter(new BlurMaskFilter(R * 0.05f, BlurMaskFilter.Blur.NORMAL));
        c.drawPath(hex, glow);
        line.setStrokeWidth(R * 0.03f);
        line.setColor(withAlpha(color, (int) (255 * level)));
        c.drawPath(hex, line);

        float cr = R * (0.2f + 0.02f * beat);
        hexagon(cx, cy, cr);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(withAlpha(color, (int) (255 * level)));
        fill.setMaskFilter(new BlurMaskFilter(R * 0.08f, BlurMaskFilter.Blur.NORMAL));
        c.drawPath(hex, fill);
        fill.setMaskFilter(null);
        hexagon(cx, cy, cr * 0.72f);
        fill.setColor(withAlpha(on ? WHITE : color, (int) (255 * level)));
        c.drawPath(hex, fill);

        postInvalidateOnAnimation();
    }

    private void arc(Canvas c, float start, float sweep, float width, int color) {
        glow.setStrokeWidth(width);
        glow.setColor(color);
        glow.setMaskFilter(new BlurMaskFilter(width * 0.9f, BlurMaskFilter.Blur.NORMAL));
        c.drawArc(box, start, sweep, false, glow);
        line.setStrokeWidth(width);
        line.setColor(color);
        c.drawArc(box, start, sweep, false, line);
    }

    private void stroke(Canvas c, float cx, float cy, float r, float w, int color, boolean blur) {
        line.setStrokeWidth(w);
        line.setColor(color);
        c.drawCircle(cx, cy, r, line);
    }

    private void hexagon(float cx, float cy, float r) {
        hex.reset();
        for (int i = 0; i < 6; i++) {
            double a = Math.toRadians(60 * i + 30);
            float x = cx + r * (float) Math.cos(a), y = cy + r * (float) Math.sin(a);
            if (i == 0) hex.moveTo(x, y); else hex.lineTo(x, y);
        }
        hex.close();
    }

    private static int withAlpha(int color, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (color & 0xFFFFFF);
    }
}
