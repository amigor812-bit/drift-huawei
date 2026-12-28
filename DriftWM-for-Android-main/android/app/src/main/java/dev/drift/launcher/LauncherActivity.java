package dev.drift.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.graphics.Typeface;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;

/**
 * Home screen. Owns no workspace logic: it forwards touches to the Rust core,
 * draws its display list, and carries out the events the core emits (start an
 * app, open the app list, show the dock menu, save).
 */
public final class LauncherActivity extends Activity
    implements CanvasView.Host, DrawerView.Callback, FolderView.Callback, VoiceAssistant.Host, AssistantSheet.Actions {
    /** Set by the assistant window ("open the app list"): open the app list when the home screen comes forward. */
    static final String EXTRA_OPEN_DRAWER = "drift.open_drawer";
    private static final String PREFS_DRIFT = "drift";
    private static final String K_MIC_ON = "mic_on";
    private static final String K_MIC_CORNER = "mic_corner";
    private static final String K_MIC_SIZE = "mic_size";
    private static final String K_MIC_DX = "mic_dx";
    private static final String K_MIC_DY = "mic_dy";
    private static final String K_BAR_ON = "bar_on";
    private static final String K_BAR_POS = "bar_pos";

    private static final long SAVE_DEBOUNCE_MS = 400;

    private AppRepo repo;
    private IconCache icons;
    private ThumbCache thumbs;
    private CanvasView canvas;
    private DrawerView drawer;
    private FolderView folder;
    private boolean resumed;
    private String langAtCreate = "";
    private FrameLayout root;
    private Toast toast;
    // Voice assistant: created on first use, so the home screen starts exactly as before.
    private VoiceAssistant voice;
    private AssistantSheet sheet;
    private MicButton mic;
    private RiceBar bar;
    private String lastHeard = "";
    private int insL;
    private int insT;
    private int insR;
    private int insB;
    private int insBar;

    private HandlerThread saveThread;
    private Handler saveHandler;
    private final Runnable saveTask = Native::save; // runs on the save thread only
    private OnBackInvokedCallback backCallback;

    private boolean ready;

    private Appearance appearance = Appearance.defaults();
    private long appearanceRev = -1;
    private int appearanceGen;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LocaleHelper.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        PerfStats.activityCreated();
        langAtCreate = LocaleHelper.forced(this);
        installCrashRecorder();
        String previous = readCrash();
        if (previous != null) {
            showCrash(previous);
            return;
        }
        try {
            setUp();
            ready = true;
            offerPreviews();
        } catch (Throwable t) {
            String text = describe(Thread.currentThread(), t);
            writeCrash(text);
            showCrash(text);
        }
    }

    private void setUp() {
        Window w = getWindow();
        w.setDecorFitsSystemWindows(false);
        w.setNavigationBarContrastEnforced(false);

        File stateFile = new File(getFilesDir(), "workspace.json");
        int loaded = Native.init(stateFile.getAbsolutePath());
        if (loaded == 2) {
            toast(getString(R.string.toast_restored_backup));
        } else if (loaded == 3) {
            toast(getString(R.string.toast_state_unreadable));
        }

        saveThread = new HandlerThread("drift-save");
        saveThread.start();
        saveHandler = new Handler(saveThread.getLooper());

        float density = getResources().getDisplayMetrics().density;
        repo = new AppRepo(this);
        icons = new IconCache(this, repo, density);
        repo.attachIcons(icons);
        thumbs = new ThumbCache(this);
        ThumbStore.setListener(thumbs);
        thumbs.setListener(() -> canvas.invalidate());
        canvas = new CanvasView(this, icons, thumbs);
        drawer = new DrawerView(this, repo, icons);
        folder = new FolderView(this, repo, icons);
        canvas.setHost(this);
        drawer.setCallback(this);
        folder.setCallback(this);
        icons.setListener(() -> {
            canvas.invalidate();
            drawer.iconsLoaded();
            folder.iconsLoaded();
        });
        repo.setListener(() -> {
            drawer.refresh();
            folder.refresh();
            canvas.invalidate();
        });

        root = new FrameLayout(this);
        root.addView(canvas, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(folder, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(drawer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        bar = new RiceBar(this); // optional Waybar-style status bar (Settings > Extras)
        bar.setVisibility(View.GONE);
        root.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(28 * density)));
        mic = new MicButton(this);
        mic.setVisibility(View.GONE); // shown only when switched on in Settings
        int micSize = Math.round(44 * density);
        FrameLayout.LayoutParams micLp = new FrameLayout.LayoutParams(micSize, micSize);
        micLp.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
        root.addView(mic, micLp);
        mic.setOnClickListener(v -> showAssistant());
        mic.setOnLongClickListener(v -> {
            showActionsMenu();
            return true;
        });
        root.setOnApplyWindowInsetsListener((v, wi) -> {
            int bars = WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
            Insets sb = wi.getInsets(bars);
            Insets sg = wi.getInsets(WindowInsets.Type.systemGestures());
            Insets ime = wi.getInsets(WindowInsets.Type.ime());
            // Keep the dock out of the back-gesture zones at the sides.
            ThumbStore.cropTop = sb.top;
            ThumbStore.cropBottom = sb.bottom;
            canvas.setInsets(Math.max(sb.left, sg.left), sb.top, Math.max(sb.right, sg.right), sb.bottom);
            drawer.setInsets(sb.left, sb.top, sb.right, Math.max(sb.bottom, ime.bottom));
            folder.setInsets(sb.left, sb.top, sb.right, sb.bottom);
            insL = sb.left;
            insT = sb.top;
            insR = sb.right;
            insB = Math.max(sb.bottom, ime.bottom);
            insBar = sb.bottom;
            placeMic();
            placeBar();
            if (sheet != null) sheet.setInsets(insL, insT, insR, insB);
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
        refreshAppearance();

        if (Build.VERSION.SDK_INT >= 33) {
            backCallback = this::handleBack;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        }
        repo.start();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!ready) return;
        long t0 = System.nanoTime();
        PerfStats.resumeStarted();
        resumed = true;
        if (!LocaleHelper.forced(this).equals(langAtCreate)) { // language was changed in settings
            recreate();
            return;
        }
        Native.resetClock();
        if (WakeService.canRun(this) && !WakeService.isRunning()) WakeService.start(this); // the optional wake phrase
        AutoTheme.applyIfNeeded(this); // day/night theme, if switched on
        placeMic();
        placeBar();
        updateMic();
        refreshAppearance(); // may have changed in Drift settings
        repo.refreshIfStale(); // LauncherApps callbacks keep the list current; full read at most once a minute
        icons.retryFailed();
        canvas.invalidate();
        PerfStats.RESUME.add(System.nanoTime() - t0, 0);
    }

    @Override protected void onPause() {
        resumed = false;
        // The process can be killed while another app is in front: persist now, but without file I/O
        // on the main thread. The snapshot is taken here (memory only); the save thread writes it.
        if (ready) {
            saveHandler.removeCallbacks(saveTask);
            final String json = Native.snapshot();
            if (json != null) saveHandler.post(() -> Native.writeSnapshot(json));
        }
        super.onPause();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!ready) return;
        boolean alreadyHome = resumed; // Home pressed while the launcher is already in front
        if (sheet != null && sheet.isShowing()) sheet.dismiss();
        if (drawer.isShowing()) drawer.hide();
        if (folder.isShowing()) folder.close();
        if (alreadyHome) {
            Native.homePressed(); // deselect / back to the home view
        } else {
            Native.onHome(); // returning from an app: never move the camera
        }
        if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_DRAWER, false)) showDrawer(-1);
        canvas.invalidate();
    }

    @Override protected void onDestroy() {
        if (repo != null) repo.stop();
        if (voice != null) voice.destroy();
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
        }
        ThumbStore.setListener(null);
        if (saveThread != null) saveThread.quitSafely();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        // Only reached below API 33 (or without the predictive-back callback).
        handleBack();
    }

    private void handleBack() {
        if (!ready) return;
        if (sheet != null && sheet.isShowing()) {
            sheet.dismiss();
        } else if (drawer.isShowing()) {
            drawer.hide();
        } else if (folder.isShowing()) {
            folder.close();
        } else if (Native.onBack()) {
            canvas.invalidate();
        }
        // A home screen has nothing to go back to: swallow the gesture.
    }

    // ---- events from the core --------------------------------------------------

    @Override public void onCoreEvents(List<String> events) {
        for (String ev : events) {
            String[] p = ev.split("\t", 2);
            String arg = p.length > 1 ? p[1] : "";
            switch (p[0]) {
                case "launch":
                    launch(arg);
                    break;
                case "drawer":
                    showDrawer(parseInt(arg, -1));
                    break;
                case "dockmenu": {
                    int slot = parseInt(arg, 0);
                    if (canvas.folderIdAtSlot(slot) >= 0) showFolderMenu(slot, canvas.folderIdAtSlot(slot));
                    else showDockMenu(slot);
                    break;
                }
                case "dockempty":
                    showEmptySlotMenu(parseInt(arg, 0));
                    break;
                case "folder":
                    openFolder(parseInt(arg, -1));
                    break;
                case "toast":
                    coreToast(arg);
                    break;
                case "haptic":
                    canvas.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    break;
                case "save":
                    saveHandler.removeCallbacks(saveTask);
                    saveHandler.postDelayed(saveTask, SAVE_DEBOUNCE_MS);
                    break;
                default:
                    break;
            }
        }
    }

    private void launch(String key) {
        if (drawer.isShowing()) {
            drawer.hide();
        }
        if (!repo.launch(key)) {
            toast(getString(R.string.toast_cant_open, repo.label(key)));
            repo.scheduleRefresh();
        }
    }

    /** Reloads colours and the background picture when Drift settings changed them. */
    private void refreshAppearance() {
        final long rev = Appearance.rev(this);
        if (rev == appearanceRev) return;
        appearanceRev = rev;
        final int gen = ++appearanceGen; // any load still running for an older state is dropped
        Appearance quick = Appearance.read(this);
        // With a picture on screen, keep it until the new one is decoded instead of flashing plain colours.
        if (quick.source != Appearance.SOURCE_IMAGE || appearance.bitmap == null) applyAppearance(quick);
        if (quick.source != Appearance.SOURCE_IMAGE) return;
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            Appearance full = Appearance.readWithBitmap(app);
            runOnUiThread(() -> {
                if (!isDestroyed() && gen == appearanceGen) applyAppearance(full);
            });
        }, "drift-appearance").start();
    }

    private void applyAppearance(Appearance a) {
        appearance = a;
        canvas.setAppearance(a);
        drawer.setAppearance(a);
        mic.setPalette(a.pal);
        if (bar != null) bar.setPalette(a.pal, a.theme != null ? a.theme.name : "");
        if (sheet != null) sheet.setPalette(a.pal);
        updateBars();
    }

    /**
     * System-bar icons must stay readable: dark icons over a light background, light icons over a
     * dark one. While the app list is open it is the list's colour that sits behind the bars.
     * Must run after setContentView: before that the window has no decor view (NPE on some Samsung builds).
     */
    private void updateBars() {
        try {
            WindowInsetsController ic = getWindow().getInsetsController();
            if (ic == null) return;
            boolean lightStatus;
            boolean lightNav;
            if (drawer != null && drawer.isShowing()) {
                lightStatus = appearance.pal.light;
                lightNav = lightStatus;
            } else {
                lightStatus = appearance.barLum > 0.6f;
                lightNav = (appearance.bitmap != null ? Appearance.lum(appearance.avg) : appearance.barLum) > 0.6f;
            }
            ic.setSystemBarsAppearance(lightStatus ? WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            ic.setSystemBarsAppearance(lightNav ? WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0,
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } catch (RuntimeException ignored) {
            // cosmetic only
        }
    }

    /** One-time (up to three times) explanation of the optional preview service. */
    private void offerPreviews() {
        if (ThumbService.isEnabled(this)) return;
        android.content.SharedPreferences prefs = getSharedPreferences("drift", MODE_PRIVATE);
        int asked = prefs.getInt("preview_prompts", 0);
        if (asked >= 3) return;
        prefs.edit().putInt("preview_prompts", asked + 1).apply();
        dialog()
            .setTitle(R.string.previews_title)
            .setMessage(R.string.previews_message)
            .setPositiveButton(R.string.action_open_settings, (d, i) ->
                startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)))
            .setNeutralButton(R.string.action_app_info, (d, i) ->
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName()))))
            .setNegativeButton(R.string.action_not_now, null)
            .show();
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    private void showDrawer(int slot) {
        drawer.show(slot);
        updateMic();
        updateBars();
    }

    private void showDockMenu(int slot) {
        String[] items = {getString(R.string.dock_replace), getString(R.string.dock_create_folder),
            getString(R.string.dock_remove)};
        dialog().setTitle(getString(R.string.dock_slot_title, slot + 1))
            .setItems(items, (d, which) -> {
                if (which == 0) {
                    Native.dockReplace(slot);
                } else if (which == 1) {
                    createFolder(slot);
                } else {
                    Native.dockRemove(slot);
                }
                canvas.invalidate();
            })
            .show();
    }

    private void showEmptySlotMenu(int slot) {
        String[] items = {getString(R.string.dock_add_app), getString(R.string.dock_create_folder)};
        dialog().setTitle(getString(R.string.dock_slot_title, slot + 1))
            .setItems(items, (d, which) -> {
                if (which == 0) Native.dockReplace(slot);
                else createFolder(slot);
                canvas.invalidate();
            })
            .show();
    }

    private void showFolderMenu(int slot, int id) {
        String[] items = {getString(R.string.folder_menu_open_folder), getString(R.string.folder_rename),
            getString(R.string.dock_remove)};
        dialog().setTitle(folderName(id))
            .setItems(items, (d, which) -> {
                if (which == 0) openFolder(id);
                else if (which == 1) showRename(id);
                else confirmRemoveFolder(slot, id);
            })
            .show();
    }

    private String folderName(int id) {
        String n = Native.dockFolderName(id);
        return n == null || n.isEmpty() ? getString(R.string.folder_default_name) : n;
    }

    private void createFolder(int slot) {
        int id = Native.dockCreateFolder(slot);
        if (id < 0) {
            toast(getString(R.string.toast_folder_failed));
            return;
        }
        canvas.invalidate();
        openFolder(id); // the slot's app is its first app
    }

    private void openFolder(int id) {
        if (id < 0) return;
        folder.open(id);
        updateMic();
    }

    /** Removing a folder from the dock keeps its apps in the app list; ask first when it is not empty. */
    private void confirmRemoveFolder(int slot, int id) {
        String[] apps = Native.dockFolderApps(id);
        int n = apps == null ? 0 : apps.length;
        Runnable remove = () -> {
            Native.dockRemove(slot);
            canvas.invalidate();
        };
        if (n == 0) {
            remove.run();
            return;
        }
        dialog().setMessage(getString(R.string.confirm_remove_folder, folderName(id), n))
            .setPositiveButton(R.string.action_remove, (d, w) -> remove.run())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void showRename(int id) {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(32)});
        String cur = Native.dockFolderName(id);
        input.setText(cur == null ? "" : cur);
        input.setSelectAllOnFocus(true);
        input.setHint(R.string.folder_default_name);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        dialog().setTitle(R.string.folder_rename)
            .setView(box)
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                Native.dockRenameFolder(id, input.getText().toString().trim());
                folder.refresh();
                canvas.invalidate();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    // ---- folder callbacks ------------------------------------------------------

    @Override public void onLaunch(String key) {
        folder.close();
        launch(key);
    }

    @Override public void onAddApp(int folderId) {
        drawer.showForFolder(folderId, folderName(folderId));
        updateBars();
    }

    @Override public void onRename(int folderId) {
        showRename(folderId);
    }

    @Override public void onChanged() {
        canvas.invalidate();
    }

    @Override public void onClosed() {
        updateMic();
        canvas.invalidate();
    }

    // ---- drawer callbacks ------------------------------------------------------

    @Override public void onPick(String key) {
        int fid = drawer.folderMode();
        if (fid >= 0) { // adding to a dock folder: the core owns the dock, Java only reports
            int res = Native.dockAddApp(fid, key);
            drawer.hide();
            if (res == 1) toast(getString(R.string.msg_folder_already_has_app));
            else if (res == 2) toast(getString(R.string.msg_folder_gone));
            else if (res == 3) toast(getString(R.string.msg_dock_app_not_installed));
            if (res == 2) folder.close();
            else folder.refresh();
            canvas.invalidate();
            return;
        }
        // The core decides: jump to an existing card, create + launch, or fill a dock slot.
        Native.drawerPick(key);
        drawer.hide();
        canvas.invalidate();
    }

    @Override public void onClose() {
        Native.drawerClosed();
        updateMic();
        updateBars();
        canvas.invalidate();
    }

    @Override public void onSettings() {
        drawer.hide();
        startActivity(new Intent(this, SettingsActivity.class));
    }

    // ---- voice assistant, themes and system actions ---------------------------

    /** The microphone button is shown on the home screen only, not over the app list, folders or the sheet. */
    private android.content.SharedPreferences driftPrefs() {
        return getSharedPreferences(PREFS_DRIFT, MODE_PRIVATE);
    }

    /** The on-screen microphone button is optional (Settings > Voice assistant); the assistant also opens by voice. */
    private void updateMic() {
        updateBar();
        if (mic == null) return;
        boolean busy = drawer.isShowing() || folder.isShowing() || (sheet != null && sheet.isShowing());
        boolean wanted = driftPrefs().getInt(K_MIC_ON, 0) != 0;
        mic.setVisibility(wanted && !busy ? View.VISIBLE : View.GONE);
    }

    private void updateBar() {
        if (bar == null) return;
        boolean busy = drawer.isShowing() || folder.isShowing();
        bar.setVisibility(driftPrefs().getInt(K_BAR_ON, 0) != 0 && !busy ? View.VISIBLE : View.GONE);
    }

    /** At the top or the bottom, inside the system bars. */
    private void placeBar() {
        if (bar == null) return;
        float dm = getResources().getDisplayMetrics().density;
        boolean top = driftPrefs().getInt(K_BAR_POS, 0) == 0;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bar.getLayoutParams();
        lp.gravity = (top ? android.view.Gravity.TOP : android.view.Gravity.BOTTOM) | android.view.Gravity.CENTER_HORIZONTAL;
        lp.topMargin = top ? insT + Math.round(6 * dm) : 0;
        lp.bottomMargin = top ? 0 : insBar + Math.round(6 * dm);
        lp.leftMargin = insL + Math.round(10 * dm);
        lp.rightMargin = insR + Math.round(10 * dm);
        bar.setLayoutParams(lp);
    }

    /** Corner, size and distance from the edges come from Settings. */
    private void placeMic() {
        if (mic == null) return;
        android.content.SharedPreferences p = driftPrefs();
        float dm = getResources().getDisplayMetrics().density;
        int corner = p.getInt(K_MIC_CORNER, 0); // 0 top right, 1 top left, 2 bottom right, 3 bottom left
        int size = Math.round(p.getInt(K_MIC_SIZE, 44) * dm);
        int dx = Math.round(p.getInt(K_MIC_DX, 12) * dm);
        int dy = Math.round(p.getInt(K_MIC_DY, 8) * dm);
        boolean top = corner == 0 || corner == 1;
        boolean right = corner == 0 || corner == 2;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mic.getLayoutParams();
        lp.width = size;
        lp.height = size;
        lp.gravity = (top ? android.view.Gravity.TOP : android.view.Gravity.BOTTOM)
            | (right ? android.view.Gravity.END : android.view.Gravity.START);
        lp.topMargin = top ? insT + dy : 0;
        lp.bottomMargin = top ? 0 : insBar + dy;
        lp.rightMargin = right ? insR + dx : 0;
        lp.leftMargin = right ? 0 : insL + dx;
        mic.setLayoutParams(lp);
    }

    private VoiceAssistant voice() {
        if (voice == null) voice = new VoiceAssistant(this, this);
        return voice;
    }

    private void showAssistant() {
        if (sheet == null) {
            sheet = new AssistantSheet(this);
            sheet.setActions(this);
            sheet.setPalette(appearance.pal);
            sheet.setInsets(insL, insT, insR, insB);
            root.addView(sheet, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        sheet.setTerminal(AssistantSheet.terminalOn(this));
        sheet.setHeard("");
        sheet.setReply("");
        sheet.show();
        updateMic();
        WakeService.setPaused(true); // one microphone user at a time
        voice().setHandsFree(true); // a conversation: it keeps listening after each answer
        voice().listenNow(); // like a phone assistant: it starts listening as it opens
    }

    /** Hides the sheet for a command that leaves it, and gives the microphone back to the wake phrase. */
    private void hideSheet() {
        if (sheet != null) sheet.hideNow();
        if (voice != null) {
            voice.setHandsFree(false);
            voice.cancel();
        }
        WakeService.setPaused(false);
        updateMic();
    }

    // AssistantSheet.Actions

    @Override public void onOrbTap() {
        voice().toggle();
    }

    @Override public void onText(String text) {
        voice().runText(text);
    }

    @Override public void onMenu() {
        showActionsMenu();
    }

    @Override public void onSheetClosed() {
        if (voice != null) {
            voice.setHandsFree(false);
            voice.cancel();
        }
        WakeService.setPaused(false);
        updateMic();
    }

    private void showActionsMenu() {
        ActionsMenu.show(this, this::refreshAppearance);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (voice != null) voice.onPermissionResult(requestCode, grantResults);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (voice != null) voice.onActivityResult(requestCode, resultCode, data);
    }

    // VoiceAssistant.Host

    @Override public String[] searchApps(String query) {
        return Native.searchApps(query);
    }

    @Override public void launchApp(String key) {
        hideSheet();
        launch(key);
    }

    @Override public void openAppList() {
        hideSheet();
        showDrawer(-1);
    }

    @Override public void closeAssistant() {
        if (sheet != null && sheet.isShowing()) {
            sheet.dismiss(); // goes through onSheetClosed: stops listening, frees the microphone
        }
    }

    @Override public String labelOf(String key) {
        return repo.label(key);
    }

    @Override public void goHome() {
        hideSheet();
        if (drawer.isShowing()) drawer.hide();
        if (folder.isShowing()) folder.close();
        Native.homePressed();
        canvas.invalidate();
    }

    @Override public void goBack() {
        hideSheet();
        if (drawer.isShowing()) {
            drawer.hide();
        } else if (folder.isShowing()) {
            folder.close();
        } else if (Native.onBack()) {
            canvas.invalidate();
        }
    }

    @Override public void openDriftSettings() {
        hideSheet();
        startActivity(new Intent(this, SettingsActivity.class));
    }

    @Override public void openActionsMenu() {
        showActionsMenu();
    }

    @Override public void themeChanged() {
        refreshAppearance();
    }

    @Override public void onState(int state) {
        if (sheet != null) sheet.setState(state);
    }

    @Override public void onHeard(String text) {
        lastHeard = text == null ? "" : text;
        if (sheet != null) sheet.setHeard(lastHeard);
    }

    @Override public void onReply(String text) {
        if (sheet == null) return;
        sheet.setReply(text);
        sheet.addExchange(lastHeard, text);
        lastHeard = "";
    }

    @Override public void onStatus(String text) {
        if (sheet != null) sheet.setReply(text);
    }

    // ---- crash report: a home app that dies silently leaves the user with no launcher ----

    private File crashFile() {
        return new File(getFilesDir(), "crash.txt");
    }

    private static String describe(Thread t, Throwable e) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        pw.println("Thread: " + t.getName());
        pw.println("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + "), "
            + Build.MANUFACTURER + " " + Build.MODEL + ", ABIs " + java.util.Arrays.toString(Build.SUPPORTED_ABIS));
        e.printStackTrace(pw);
        pw.flush();
        return sw.toString();
    }

    private void writeCrash(String text) {
        try (FileWriter w = new FileWriter(crashFile())) {
            w.write(text);
        } catch (IOException ignored) {
            // nothing more we can do
        }
    }

    private void installCrashRecorder() {
        Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            writeCrash(describe(t, e));
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    private String readCrash() {
        File f = crashFile();
        if (!f.exists()) return null;
        try {
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private void showCrash(String text) {
        int p = Math.round(16 * getResources().getDisplayMetrics().density);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(p, p * 3, p, p * 3);
        col.setBackgroundColor(0xFF101216);
        TextView head = new TextView(this);
        head.setText(R.string.crash_title);
        head.setTextColor(0xFFE5766B);
        head.setTextSize(15);
        col.addView(head);
        TextView body = new TextView(this);
        body.setText(text);
        body.setTextColor(0xFFE6E8EC);
        body.setTextSize(11);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(this);
        sv.addView(body);
        col.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        Button retry = new Button(this);
        retry.setText(R.string.crash_retry);
        retry.setOnClickListener(v -> {
            crashFile().delete();
            recreate();
        });
        col.addView(retry);
        setContentView(col);
    }

    // ---- helpers ---------------------------------------------------------------

    /** Toast event from the core: "<code>\t<arg>" is shown from the string resource msg_<code>. */
    private void coreToast(String payload) {
        String[] p = payload.split("\t", 2);
        int id = getResources().getIdentifier("msg_" + p[0], "string", getPackageName());
        String arg = p.length > 1 ? p[1] : "";
        if (id == 0) return; // unknown code: checked by tools/check_l10n.py, never show raw core text
        toast(getString(id, arg));
    }

    private void toast(String msg) {
        if (toast != null) toast.cancel();
        toast = Toast.makeText(this, msg, Toast.LENGTH_SHORT);
        toast.show();
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
