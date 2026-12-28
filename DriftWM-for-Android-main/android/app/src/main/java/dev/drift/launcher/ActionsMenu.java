package dev.drift.launcher;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

/**
 * The "Drift actions" menu: themes, system actions (recents, notifications, lock, screenshot), previous/next app,
 * battery settings and diagnostics. Shared by the home screen, the assistant window and Settings, so it is reachable
 * even when the on-screen microphone button is switched off.
 */
final class ActionsMenu {
    private ActionsMenu() {}

    /** {@code onAppearanceChanged} runs after a theme was applied (may be null). */
    static void show(Activity a, Runnable onAppearanceChanged) {
        String[] items = {
            a.getString(R.string.act_themes), a.getString(R.string.act_next_theme),
            a.getString(R.string.act_recents), a.getString(R.string.act_notifications),
            a.getString(R.string.act_quick), a.getString(R.string.act_lock), a.getString(R.string.act_screenshot),
            a.getString(R.string.act_a11y), a.getString(R.string.act_battery), a.getString(R.string.diag_label),
            a.getString(R.string.act_prev_app), a.getString(R.string.act_next_app), a.getString(R.string.neo_title)
        };
        builder(a).setTitle(R.string.act_title).setItems(items, (d, which) -> {
            switch (which) {
                case 0:
                    pickTheme(a, onAppearanceChanged);
                    break;
                case 1:
                    OmarchyTheme.step(OmarchyTheme.current(a), 1).apply(a);
                    if (onAppearanceChanged != null) onAppearanceChanged.run();
                    break;
                case 2:
                    systemAction(a, AccessibilityService.GLOBAL_ACTION_RECENTS);
                    break;
                case 3:
                    systemAction(a, AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
                    break;
                case 4:
                    systemAction(a, AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
                    break;
                case 5:
                    systemAction(a, AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
                    break;
                case 6:
                    systemAction(a, AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT);
                    break;
                case 7:
                    open(a, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    break;
                case 8:
                    openBatterySettings(a);
                    break;
                case 9:
                    a.startActivity(new Intent(a, DiagnosticsActivity.class));
                    break;
                case 10:
                    switchRecent(a, true);
                    break;
                case 11:
                    switchRecent(a, false);
                    break;
                default:
                    a.startActivity(new Intent(a, NeofetchActivity.class));
                    break;
            }
        }).show();
    }

    /** Omarchy-style menu: pick a theme and the whole interface changes at once. */
    static void pickTheme(Activity a, Runnable onAppearanceChanged) {
        String[] names = new String[OmarchyTheme.ALL.length];
        for (int i = 0; i < names.length; i++) names[i] = OmarchyTheme.ALL[i].name;
        builder(a).setTitle(R.string.themes_pick_title).setItems(names, (d, which) -> {
            OmarchyTheme.ALL[which].apply(a);
            if (onAppearanceChanged != null) onAppearanceChanged.run();
        }).show();
    }

    static void switchRecent(Activity a, boolean previous) {
        if (ThumbService.switchRecent(previous)) return;
        if (ThumbService.isRunning()) {
            Toast.makeText(a, R.string.va_no_recent, Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(a, R.string.va_need_service, Toast.LENGTH_LONG).show();
            open(a, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        }
    }

    private static void systemAction(Activity a, int action) {
        if (ThumbService.globalAction(action)) return;
        Toast.makeText(a, R.string.va_need_service, Toast.LENGTH_LONG).show();
        open(a, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    /**
     * Phones stop background services of apps they do not know. Opens the maker's own autostart / battery screen when
     * this phone has one, otherwise the standard "ignore battery optimisation" screen, otherwise the app's info page.
     */
    static void openBatterySettings(Activity a) {
        String[][] vendor = {
            {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
            {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
            {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
            {"com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"},
            {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
            {"com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"},
        };
        String maker = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(java.util.Locale.ROOT);
        for (String[] v : vendor) {
            // Only try the screen that belongs to this phone's maker; others would just fail.
            boolean mine = maker.contains("huawei") || maker.contains("honor") ? v[0].contains("huawei")
                : maker.contains("xiaomi") || maker.contains("redmi") || maker.contains("poco") ? v[0].contains("miui")
                : maker.contains("oppo") || maker.contains("realme") || maker.contains("oneplus") ? v[0].contains("coloros") || v[0].contains("oplus")
                : maker.contains("vivo") || maker.contains("iqoo") ? v[0].contains("vivo")
                : maker.contains("samsung") && v[0].contains("samsung");
            if (!mine) continue;
            try {
                Intent i = new Intent();
                i.setClassName(v[0], v[1]);
                a.startActivity(i);
                return;
            } catch (RuntimeException ignored) {
                // not on this software version: fall through to the standard screens
            }
        }
        try {
            a.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (RuntimeException e) {
            open(a, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.getPackageName())));
        }
    }

    private static void open(Activity a, Intent i) {
        try {
            a.startActivity(i);
        } catch (ActivityNotFoundException | SecurityException ignored) {
            // this phone has no such screen
        }
    }

    private static AlertDialog.Builder builder(Activity a) {
        return new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }
}
