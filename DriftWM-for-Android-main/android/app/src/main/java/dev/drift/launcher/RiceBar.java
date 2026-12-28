package dev.drift.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Build;
import android.view.View;

import java.text.DateFormat;
import java.util.Date;

/**
 * A thin status bar in the style of Waybar on a tiling desktop: the theme name on the left, the clock in the middle,
 * the battery on the right, all in monospace and in the theme's colours. Purely decorative: it does not take touches,
 * so the canvas underneath works as before. Optional (Settings > Extras).
 */
final class RiceBar extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float d;
    private Appearance.Palette pal = Appearance.Palette.of(Appearance.DEFAULT_UI);
    private String left = "drift";
    private String clock = "";
    private int battery = -1;
    private boolean charging;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent != null && Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) readBattery(intent);
            refreshClock();
            invalidate();
        }
    };

    RiceBar(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(12f * d);
        setClickable(false); // purely visual: touches fall through to the canvas
        setFocusable(false);
        refreshClock();
    }

    void setPalette(Appearance.Palette p, String themeName) {
        pal = p;
        left = themeName == null || themeName.isEmpty() ? "drift" : "drift  " + themeName.toLowerCase(java.util.Locale.ROOT);
        invalidate();
    }

    private void refreshClock() {
        clock = DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date());
    }

    private void readBattery(Intent st) {
        int level = st.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = st.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = st.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
        battery = level < 0 || scale <= 0 ? -1 : Math.round(level * 100f / scale);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        Intent sticky;
        if (Build.VERSION.SDK_INT >= 33) {
            sticky = getContext().registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            sticky = getContext().registerReceiver(receiver, f);
        }
        if (sticky != null) readBattery(sticky);
        refreshClock();
    }

    @Override protected void onDetachedFromWindow() {
        try {
            getContext().unregisterReceiver(receiver);
        } catch (RuntimeException ignored) {
            // was not registered
        }
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        box.set(0, 0, w, h);
        fill.setColor(Appearance.withAlpha(pal.pill, 235));
        c.drawRoundRect(box, h * 0.3f, h * 0.3f, fill);
        float baseline = h / 2f - (text.ascent() + text.descent()) / 2f;
        float pad = 10f * d;

        text.setColor(pal.accent);
        text.setTextAlign(Paint.Align.LEFT);
        c.drawText(left, pad, baseline, text);

        text.setColor(pal.text);
        text.setTextAlign(Paint.Align.CENTER);
        c.drawText(clock, w / 2f, baseline, text);

        if (battery >= 0) {
            text.setColor(battery <= 20 && !charging ? 0xFFE5534B : pal.text);
            text.setTextAlign(Paint.Align.RIGHT);
            c.drawText((charging ? "+" : "") + battery + "%", w - pad, baseline, text);
        }
    }
}
