package dev.drift.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.DisplayMetrics;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/**
 * "neofetch" for the phone: a logo and the system facts in a terminal layout, in the colours of the current theme.
 * Purely informational. Open it by voice ("neofetch", "system info"), from the actions menu or from Settings.
 */
public final class NeofetchActivity extends Activity {
    private static final String[] LOGO = {
        " ____       _  __ _   ",
        "|  _ \\ _ __(_)/ _| |_ ",
        "| | | | '__| | |_| __|",
        "| |_| | |  | |  _| |_ ",
        "|____/|_|  |_|_|  \\__|",
    };

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(LocaleHelper.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        Appearance.Palette pal = Appearance.read(this).pal;

        TextView tv = new TextView(this);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(12.5f);
        tv.setTextColor(pal.text);
        tv.setTextIsSelectable(false);
        tv.setPadding(dp(18), dp(18), dp(18), dp(18));
        tv.setText(build(pal));
        tv.setOnClickListener(v -> finish());

        ScrollView scroll = new ScrollView(this);
        scroll.addView(tv, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000 | pal.base);
        root.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setOnApplyWindowInsetsListener((v, wi) -> {
            Insets b = wi.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private CharSequence build(Appearance.Palette pal) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (String line : LOGO) {
            color(sb, line + "\n", pal.accent);
        }
        sb.append('\n');
        String user = "drift@" + clean(Build.MODEL);
        color(sb, user, pal.accent);
        sb.append('\n');
        color(sb, repeat('-', user.length()) + "\n", pal.textDim);

        line(sb, pal, "OS", "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        line(sb, pal, "Host", Build.MANUFACTURER + " " + Build.MODEL);
        line(sb, pal, "Kernel", System.getProperty("os.version", "?"));
        line(sb, pal, "Uptime", uptime());
        line(sb, pal, "Shell", "Drift " + version());
        line(sb, pal, "WM", "DriftWM (infinite canvas)");
        OmarchyTheme theme = OmarchyTheme.current(this);
        line(sb, pal, "Theme", theme != null ? theme.name : "custom");
        DisplayMetrics dm = getResources().getDisplayMetrics();
        line(sb, pal, "Resolution", dm.widthPixels + "x" + dm.heightPixels + " @ " + dm.densityDpi + "dpi");
        line(sb, pal, "CPU", cpu());
        line(sb, pal, "Memory", memory());
        line(sb, pal, "Disk", disk());
        line(sb, pal, "Battery", battery());
        line(sb, pal, "Apps", apps());
        sb.append('\n');
        int[] swatch = {pal.base, pal.card, pal.stroke, pal.textDim, pal.text, pal.accent};
        for (int c : swatch) color(sb, "\u2588\u2588\u2588", 0xFF000000 | c);
        sb.append('\n');
        return sb;
    }

    private static void color(SpannableStringBuilder sb, String text, int color) {
        int start = sb.length();
        sb.append(text);
        sb.setSpan(new ForegroundColorSpan(color), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static void line(SpannableStringBuilder sb, Appearance.Palette pal, String label, String value) {
        color(sb, label + ": ", pal.accent);
        sb.append(value).append('\n');
    }

    private static String repeat(char ch, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(ch);
        return sb.toString();
    }

    private static String clean(String s) {
        return s == null ? "phone" : s.replace(' ', '-').toLowerCase(Locale.ROOT);
    }

    private String uptime() {
        long minutes = SystemClock.elapsedRealtime() / 60000;
        long days = minutes / 1440;
        long hours = minutes % 1440 / 60;
        long mins = minutes % 60;
        StringBuilder sb = new StringBuilder();
        if (days > 0) sb.append(days).append("d ");
        if (hours > 0 || days > 0) sb.append(hours).append("h ");
        sb.append(mins).append("m");
        return sb.toString();
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private String cpu() {
        String soc = Build.HARDWARE;
        if (Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL != null && !Build.SOC_MODEL.isEmpty()
            && !Build.UNKNOWN.equals(Build.SOC_MODEL)) {
            soc = Build.SOC_MODEL;
        }
        return soc + " (" + Runtime.getRuntime().availableProcessors() + ")";
    }

    private String memory() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return "?";
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        long total = mi.totalMem / (1024 * 1024);
        long used = total - mi.availMem / (1024 * 1024);
        return used + "MiB / " + total + "MiB";
    }

    private String disk() {
        try {
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            double total = fs.getTotalBytes() / 1e9;
            double used = total - fs.getAvailableBytes() / 1e9;
            return String.format(Locale.ROOT, "%.1fG / %.1fG", used, total);
        } catch (RuntimeException e) {
            return "?";
        }
    }

    private String battery() {
        Intent st = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (st == null) return "?";
        int level = st.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = st.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = st.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
        int pct = level < 0 || scale <= 0 ? -1 : Math.round(level * 100f / scale);
        return pct < 0 ? "?" : pct + "%" + (charging ? " (charging)" : "");
    }

    private String apps() {
        try {
            return String.valueOf(getPackageManager().queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).size());
        } catch (RuntimeException e) {
            return "?";
        }
    }
}
