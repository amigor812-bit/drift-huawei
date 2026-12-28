package dev.drift.launcher;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Insets;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The assistant over any app: a see-through window with the same sheet as on the home screen. It is opened
 * by the wake phrase or when Drift is the phone's default assistant (power-button / home long press), and it
 * works without the home screen being alive: apps are found through the system, not through the launcher core.
 */
public final class AssistantActivity extends Activity implements VoiceAssistant.Host, AssistantSheet.Actions {
    /** Set when the wake phrase opened the window: if nobody says anything it was probably a false alarm. */
    static final String EXTRA_FROM_WAKE = "drift.from_wake";

    private VoiceAssistant voice;
    private AssistantSheet sheet;
    private String lastHeard = "";

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(LocaleHelper.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        FrameLayout root = new FrameLayout(this);
        sheet = new AssistantSheet(this);
        sheet.setActions(this);
        sheet.setPalette(Appearance.read(this).pal);
        sheet.setTerminal(AssistantSheet.terminalOn(this));
        root.addView(sheet, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, wi) -> {
            Insets bars = wi.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Insets ime = wi.getInsets(WindowInsets.Type.ime());
            sheet.setInsets(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsets.CONSUMED;
        });
        voice = new VoiceAssistant(this, this);
        begin();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        sheet.setHeard("");
        sheet.setReply("");
        begin(); // already open (second wake phrase or button press): listen again
    }

    private void begin() {
        WakeService.setPaused(true); // one microphone user at a time
        sheet.show();
        voice.setEmptyLimit(getIntent().getBooleanExtra(EXTRA_FROM_WAKE, false) ? 1 : 2);
        voice.setHandsFree(true);
        voice.listenNow();
    }

    @Override protected void onDestroy() {
        if (voice != null) voice.destroy();
        WakeService.setPaused(false);
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (voice != null) voice.onPermissionResult(requestCode, grantResults);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (voice != null) voice.onActivityResult(requestCode, resultCode, data);
    }

    // AssistantSheet.Actions

    @Override public void onOrbTap() {
        voice.toggle();
    }

    @Override public void onText(String text) {
        voice.runText(text);
    }

    @Override public void onMenu() {
        ActionsMenu.show(this, this::themeChanged);
    }

    @Override public void onSheetClosed() {
        voice.cancel();
        finish();
    }

    // VoiceAssistant.Host

    @Override public String[] searchApps(String query) {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> all = pm.queryIntentActivities(
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        String q = fold(query);
        ArrayList<String> starts = new ArrayList<>();
        ArrayList<String> contains = new ArrayList<>();
        for (ResolveInfo ri : all) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || starts.contains(pkg) || contains.contains(pkg)) continue;
            String label = fold(ri.loadLabel(pm).toString());
            if (label.startsWith(q)) {
                starts.add(pkg);
            } else if (label.contains(q)) {
                contains.add(pkg);
            }
        }
        starts.addAll(contains);
        return starts.toArray(new String[0]);
    }

    private static String fold(String s) {
        return s.toLowerCase(Locale.ROOT).replace('\u0451', '\u0435').trim();
    }

    @Override public String labelOf(String key) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(key, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return key;
        }
    }

    @Override public void launchApp(String key) {
        Intent i = getPackageManager().getLaunchIntentForPackage(key);
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
        }
        finish();
    }

    @Override public void openAppList() {
        Intent i = new Intent(this, LauncherActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra(LauncherActivity.EXTRA_OPEN_DRAWER, true);
        startActivity(i);
        finish();
    }

    @Override public void closeAssistant() {
        sheet.hideNow();
        finish();
    }

    @Override public void goHome() {
        Intent h = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(h);
        finish();
    }

    @Override public void goBack() {
        finish();
        // After this window is gone, so Back reaches the app underneath it.
        new Handler(Looper.getMainLooper()).postDelayed(
            () -> ThumbService.globalAction(AccessibilityService.GLOBAL_ACTION_BACK), 300);
    }

    @Override public void openDriftSettings() {
        Intent i = new Intent(this, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        finish();
    }

    @Override public void openActionsMenu() {
        ActionsMenu.show(this, this::themeChanged);
    }

    @Override public void themeChanged() {
        sheet.setPalette(Appearance.read(this).pal);
    }

    @Override public void onState(int state) {
        sheet.setState(state);
    }

    @Override public void onHeard(String text) {
        lastHeard = text == null ? "" : text;
        sheet.setHeard(lastHeard);
    }

    @Override public void onReply(String text) {
        sheet.setReply(text);
        sheet.addExchange(lastHeard, text);
        lastHeard = "";
    }

    @Override public void onStatus(String text) {
        sheet.setReply(text);
    }
}
