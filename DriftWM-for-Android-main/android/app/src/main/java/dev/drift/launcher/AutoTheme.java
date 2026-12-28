package dev.drift.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;

/**
 * Switches theme by the time of day: one theme for the day, another for the night. It changes only when the period
 * changes, so a theme you pick by hand stays until the next sunrise or sunset of your own schedule.
 */
final class AutoTheme {
    static final String K_ON = "auto_on";
    static final String K_DAY = "auto_day";
    static final String K_NIGHT = "auto_night";
    static final String K_FROM = "auto_day_hour";
    static final String K_TO = "auto_night_hour";
    private static final String K_LAST = "auto_last";
    private static final String PREFS = "drift";

    private AutoTheme() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isOn(Context c) {
        return prefs(c).getInt(K_ON, 0) != 0;
    }

    static OmarchyTheme day(Context c) {
        OmarchyTheme t = OmarchyTheme.byId(prefs(c).getString(K_DAY, null));
        return t != null ? t : OmarchyTheme.byId("catppuccin-latte");
    }

    static OmarchyTheme night(Context c) {
        OmarchyTheme t = OmarchyTheme.byId(prefs(c).getString(K_NIGHT, null));
        return t != null ? t : OmarchyTheme.byId("tokyo-night");
    }

    static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putInt(K_ON, on ? 1 : 0).putInt(K_LAST, 0).apply();
    }

    static void setTheme(Context c, boolean forDay, OmarchyTheme t) {
        prefs(c).edit().putString(forDay ? K_DAY : K_NIGHT, t.id).putInt(K_LAST, 0).apply();
    }

    /** Call when the home screen comes forward. */
    static void applyIfNeeded(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getInt(K_ON, 0) == 0) return;
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int from = p.getInt(K_FROM, 7);
        int to = p.getInt(K_TO, 21);
        boolean isDay = from < to ? hour >= from && hour < to : hour >= from || hour < to;
        int period = isDay ? 1 : 2;
        if (p.getInt(K_LAST, 0) == period) return;
        p.edit().putInt(K_LAST, period).apply();
        OmarchyTheme t = isDay ? day(c) : night(c);
        if (t != null && OmarchyTheme.current(c) != t) t.apply(c);
    }
}
