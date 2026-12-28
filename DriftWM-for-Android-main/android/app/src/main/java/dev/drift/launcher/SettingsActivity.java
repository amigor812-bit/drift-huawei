package dev.drift.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.ImageDecoder;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * "Drift settings": live preview, colour themes, background picture, dock size, language,
 * status of the preview service and of battery / background restrictions, help, diagnostics, About.
 * Appearance changes are visible in the preview immediately; the home screen picks them up when it
 * comes back to the front (see LauncherActivity.onResume). Nothing here changes a system setting by
 * itself: system screens are only opened when the user taps the matching row.
 */
public final class SettingsActivity extends Activity {
    static final String PROJECT_URL = "https://github.com/StepaandAlex69/DriftWM-for-Android";
    /** The official page of this build (Drift for Huawei). */
    static final String OFFICIAL_URL = "https://github.com/amigor812-bit/drift-huawei";
    private static final int REQ_WAKE = 7002;
    private static final String PREFS_DRIFT = "drift";
    private static final String K_WAKE = "wake_on";
    private static final String K_PHRASE = "wake_phrase";
    private static final String K_SENS = "wake_sens";
    private static final String K_BAR_ON = "bar_on";
    private static final String K_BAR_POS = "bar_pos";
    private static final String K_TERM = "term_style";
    private static final String K_ASKED_NOTIF = "asked_notif";
    private static final String K_MIC_ON = "mic_on";
    private static final String K_MIC_CORNER = "mic_corner";
    private static final String K_MIC_SIZE = "mic_size";
    private static final String K_MIC_DX = "mic_dx";
    private static final String K_MIC_DY = "mic_dy";
    private static final int REQ_NOTIF = 7003;
    private static final int REQ_TEST = 7004;
    private static final int REQ_IMAGE = 7001;

    /** Ready-made looks: {background, dots, interface color}. Names: the theme_* strings. */
    private static final int[][] THEMES = {
        {0xFF101216, 0xFF343944, 0xFF7AA2FF},
        {0xFF0F1A14, 0xFF2C4A3A, 0xFF6FD39A},
        {0xFF1E1215, 0xFF4A2A33, 0xFFFF8A65},
        {0xFF0B1A24, 0xFF22435A, 0xFF4FC3F7},
        {0xFF17121F, 0xFF3E3358, 0xFFB388FF},
        {0xFFF3F1EA, 0xFFCFCBBE, 0xFF2F5BD9},
    };
    private static final int[] THEME_NAMES = {
        R.string.theme_midnight, R.string.theme_forest, R.string.theme_sunset,
        R.string.theme_ocean, R.string.theme_violet, R.string.theme_paper,
    };

    private float d;
    private Appearance a;
    private Appearance.Palette pal;
    private ScrollView scroll;
    private LinearLayout root;
    private LinearLayout content;
    private PreviewView preview;
    private int previewGen;
    private long previewRev = -1;
    private String statePath;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LocaleHelper.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        d = getResources().getDisplayMetrics().density;
        statePath = new File(getFilesDir(), "workspace.json").getAbsolutePath();
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        preview = new PreviewView(this);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(168));
        pp.setMargins(dp(16), dp(12), dp(16), dp(4));
        root.addView(preview, pp);
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.setOnApplyWindowInsetsListener((v, wi) -> {
            android.graphics.Insets b = wi.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
        Native.ensureInit(statePath);
        rebuild();
    }

    @Override protected void onResume() {
        super.onResume();
        if (content != null) rebuild(); // statuses may have changed in the system screens
    }

    // ---- page ------------------------------------------------------------------

    private void rebuild() {
        a = Appearance.read(this);
        pal = a.pal;
        root.setBackgroundColor(pal.base);
        updatePreview();
        try {
            WindowInsetsController ic = getWindow().getInsetsController();
            if (ic != null) {
                int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ic.setSystemBarsAppearance(pal.light ? bars : 0, bars);
            }
        } catch (RuntimeException ignored) {
            // cosmetic only
        }
        int keep = scroll.getScrollY();
        content.removeAllViews();
        int p = dp(16);
        content.setPadding(p, dp(8), p, dp(24));

        content.addView(text(getString(R.string.settings_title), 22, pal.text, true), lp(0, 4));
        content.addView(caption(getString(R.string.settings_live_hint)), lp(0, 8));

        // --- Themes ---
        content.addView(section(getString(R.string.section_themes)), lp(12, 6));
        content.addView(themeGrid(), lp(0, 8));
        content.addView(section(getString(R.string.section_omarchy)), lp(12, 6));
        content.addView(caption(getString(R.string.omarchy_hint)), lp(0, 8));
        content.addView(omarchyGrid(), lp(0, 8));

        // --- Background ---
        content.addView(section(getString(R.string.section_background)), lp(12, 6));
        boolean image = a.source == Appearance.SOURCE_IMAGE;
        content.addView(segmented(getString(R.string.bg_colors), !image, () -> {
            Appearance.putInt(this, Appearance.K_SOURCE, Appearance.SOURCE_COLORS);
            rebuild();
        }, getString(R.string.bg_image), image, () -> {
            if (Appearance.hasImage(this)) {
                Appearance.putInt(this, Appearance.K_SOURCE, Appearance.SOURCE_IMAGE);
                rebuild();
            } else {
                pickImage();
            }
        }), lp(0, 8));

        if (!image) {
            content.addView(colorRow(getString(R.string.bg_color), a.bg, Appearance.DEFAULT_BG, Appearance.K_BG), lp(0, 8));
            content.addView(colorRow(getString(R.string.dots_color), a.dot, Appearance.DEFAULT_DOT, Appearance.K_DOT), lp(0, 8));
        } else {
            content.addView(row(getString(R.string.bg_picture),
                getString(Appearance.hasImage(this) ? R.string.bg_picture_change : R.string.bg_picture_none), null,
                v -> pickImage()), lp(0, 8));
            boolean tiled = a.imageMode == Appearance.IMAGE_INFINITE;
            content.addView(segmented(getString(R.string.bg_static), !tiled, () -> {
                Appearance.putInt(this, Appearance.K_IMAGE_MODE, Appearance.IMAGE_STATIC);
                rebuild();
            }, getString(R.string.bg_infinite), tiled, () -> {
                Appearance.putInt(this, Appearance.K_IMAGE_MODE, Appearance.IMAGE_INFINITE);
                rebuild();
            }), lp(0, 6));
            content.addView(caption(getString(tiled ? R.string.bg_infinite_hint : R.string.bg_static_hint)), lp(0, 8));
            content.addView(row(getString(R.string.bg_remove), getString(R.string.bg_remove_sub), null, v -> {
                //noinspection ResultOfMethodCallIgnored
                Appearance.imageFile(this).delete();
                Appearance.putInt(this, Appearance.K_SOURCE, Appearance.SOURCE_COLORS);
                rebuild();
            }), lp(0, 8));
        }

        // --- Workspace fine-tuning ---
        content.addView(section(getString(R.string.tune_section)), lp(12, 6));
        content.addView(caption(getString(R.string.tune_hint)), lp(0, 8));
        content.addView(caption(getString(R.string.tune_cards)), lp(4, 4));
        content.addView(slider(Tuning.RADIUS), lp(0, 6));
        content.addView(slider(Tuning.CARD_ALPHA), lp(0, 6));
        content.addView(slider(Tuning.BORDER), lp(0, 6));
        content.addView(slider(Tuning.SHADOW), lp(0, 6));
        content.addView(slider(Tuning.ICON), lp(0, 6));
        content.addView(toggle(getString(R.string.tune_labels), Tuning.K_LABELS, a.tune.labels), lp(0, 6));
        content.addView(caption(getString(R.string.tune_grid)), lp(8, 4));
        content.addView(toggle(getString(R.string.tune_dots), Tuning.K_DOTS, a.tune.dots), lp(0, 6));
        if (a.tune.dots) {
            content.addView(slider(Tuning.DOT_SIZE), lp(0, 6));
            content.addView(slider(Tuning.DOT_ALPHA), lp(0, 6));
            content.addView(slider(Tuning.DOT_SPACE), lp(0, 6));
        }
        content.addView(caption(getString(R.string.tune_picture_dock)), lp(8, 4));
        if (image) content.addView(slider(Tuning.DIM), lp(0, 6));
        content.addView(slider(Tuning.DOCK_ALPHA), lp(0, 6));
        content.addView(row(getString(R.string.tune_reset), getString(R.string.tune_reset_sub), null, v -> {
            Appearance.resetTuning(this);
            rebuild();
        }), lp(4, 8));

        // --- Interface ---
        content.addView(section(getString(R.string.section_interface)), lp(12, 6));
        content.addView(colorRow(getString(R.string.ui_color), a.ui, Appearance.DEFAULT_UI, Appearance.K_UI), lp(0, 6));
        content.addView(caption(getString(R.string.ui_color_hint)), lp(0, 8));
        content.addView(dockRow(), lp(0, 4));
        content.addView(caption(getString(R.string.dock_count_hint)), lp(0, 8));
        content.addView(row(getString(R.string.language), languageName(), null, v -> chooseLanguage()), lp(0, 8));
        content.addView(row(getString(R.string.reset_appearance), getString(R.string.reset_appearance_sub), null, v ->
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage(R.string.reset_appearance_confirm)
                .setPositiveButton(R.string.action_reset, (dlg, w) -> {
                    Appearance.reset(this);
                    rebuild();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show()), lp(0, 8));

        // --- Status ---
        content.addView(section(getString(R.string.section_status)), lp(12, 6));
        addStatusRows();

        // --- Help ---
        content.addView(section(getString(R.string.section_help)), lp(12, 6));
        content.addView(row(getString(R.string.help_gestures), getString(R.string.help_gestures_sub), null, v ->
            showHelp(R.string.help_gestures, new int[] {R.string.hg_t1, R.string.hg_t2, R.string.hg_t3, R.string.hg_t4,
                R.string.hg_t5, R.string.hg_t6}, new int[] {R.string.hg_b1, R.string.hg_b2, R.string.hg_b3,
                R.string.hg_b4, R.string.hg_b5, R.string.hg_b6})), lp(0, 8));
        content.addView(row(getString(R.string.help_folders), getString(R.string.help_folders_sub), null, v ->
            showHelp(R.string.help_folders, new int[] {R.string.hf_t1, R.string.hf_t2, R.string.hf_t3, R.string.hf_t4,
                R.string.hf_t5, R.string.hf_t6, R.string.hf_t7}, new int[] {R.string.hf_b1, R.string.hf_b2,
                R.string.hf_b3, R.string.hf_b4, R.string.hf_b5, R.string.hf_b6, R.string.hf_b7})), lp(0, 8));

        // --- Voice assistant ---
        final String vlang = OfflineSpeech.lang(this);
        final boolean haveModel = OfflineSpeech.hasModel(this, vlang);
        final android.content.SharedPreferences drift = driftPrefs();
        final boolean wakeOn = drift.getInt(K_WAKE, 0) != 0;
        final boolean micOn = drift.getInt(K_MIC_ON, 0) != 0;
        content.addView(section(getString(R.string.voice_section)), lp(12, 6));
        content.addView(caption(getString(R.string.voice_hint)), lp(0, 8));
        content.addView(row(getString(R.string.voice_model),
            haveModel ? getString(R.string.voice_model_ready) : getString(R.string.voice_model_missing, OfflineSpeech.sizeMb(vlang)),
            null, v -> {
                if (haveModel) {
                    confirmDeleteModel(vlang);
                } else {
                    confirmDownload(vlang);
                }
            }), lp(0, 6));
        content.addView(driftToggle(getString(R.string.voice_prefer_offline), getString(R.string.voice_prefer_offline_sub),
            "voice_offline", drift.getInt("voice_offline", 0) != 0), lp(0, 6));

        // Wake phrase: on/off with a live status, the phrase itself, and a test that shows what the phone hears.
        TextView wakeState = text(getString(wakeOn ? R.string.tune_on : R.string.tune_off), 14,
            wakeOn ? pal.accent : pal.textDim, true);
        content.addView(row(getString(R.string.voice_wake), wakeStatusText(wakeOn), wakeState, v -> setWake(!wakeOn)), lp(0, 6));
        content.addView(row(getString(R.string.wake_phrase_title), WakeService.phrase(this), null, v -> choosePhrase()), lp(0, 6));
        final int sens = WakeService.sensitivity(this);
        content.addView(row(getString(R.string.wake_sens_title), sensName(sens), null, v -> chooseSensitivity(sens)), lp(0, 6));
        content.addView(row(getString(R.string.wake_test_title), getString(R.string.wake_test_sub), null, v -> testWake()), lp(0, 6));

        // The on-screen microphone button is optional; the assistant also opens by voice, the power button or the tile.
        content.addView(driftToggle(getString(R.string.mic_button), getString(R.string.mic_button_sub), K_MIC_ON, micOn), lp(0, 6));
        if (micOn) {
            final int corner = drift.getInt(K_MIC_CORNER, 0);
            content.addView(row(getString(R.string.mic_corner), cornerName(corner), null, v -> chooseCorner(corner)), lp(0, 6));
            content.addView(driftSlider(K_MIC_SIZE, R.string.mic_size, 32, 64, 44, "dp"), lp(0, 6));
            content.addView(driftSlider(K_MIC_DX, R.string.mic_dx, 0, 120, 12, "dp"), lp(0, 6));
            content.addView(driftSlider(K_MIC_DY, R.string.mic_dy, 0, 240, 8, "dp"), lp(0, 6));
        }
        content.addView(row(getString(R.string.voice_default), getString(R.string.voice_default_sub), null,
            v -> openAssistantSettings()), lp(0, 6));
        content.addView(row(getString(R.string.voice_try), getString(R.string.voice_tile_hint), null,
            v -> startActivity(new Intent(this, AssistantActivity.class))), lp(0, 6));
        content.addView(row(getString(R.string.act_title), getString(R.string.act_menu_sub), null,
            v -> ActionsMenu.show(this, this::rebuild)), lp(0, 8));

        // --- Extras ---
        content.addView(section(getString(R.string.extras_section)), lp(12, 6));
        content.addView(caption(getString(R.string.extras_hint)), lp(0, 8));
        content.addView(caption(getString(R.string.profiles_title)), lp(4, 4));
        content.addView(row(getString(R.string.profiles_save), getString(R.string.profiles_save_sub), null, v -> askProfileName()), lp(0, 6));
        for (final String profile : LookProfiles.names(this)) {
            content.addView(row(profile, getString(R.string.profiles_tap), null, v -> profileActions(profile)), lp(0, 6));
        }
        content.addView(caption(getString(R.string.auto_title)), lp(8, 4));
        final boolean autoOn = AutoTheme.isOn(this);
        TextView autoState = text(getString(autoOn ? R.string.tune_on : R.string.tune_off), 14, autoOn ? pal.accent : pal.textDim, true);
        content.addView(row(getString(R.string.auto_title), getString(R.string.auto_sub), autoState, v -> {
            AutoTheme.setEnabled(this, !autoOn);
            rebuild();
        }), lp(0, 6));
        if (autoOn) {
            content.addView(row(getString(R.string.auto_day), AutoTheme.day(this).name, null, v -> pickAutoTheme(true)), lp(0, 6));
            content.addView(row(getString(R.string.auto_night), AutoTheme.night(this).name, null, v -> pickAutoTheme(false)), lp(0, 6));
            content.addView(driftSlider(AutoTheme.K_FROM, R.string.auto_from, 0, 23, 7, getString(R.string.unit_hour)), lp(0, 6));
            content.addView(driftSlider(AutoTheme.K_TO, R.string.auto_to, 0, 23, 21, getString(R.string.unit_hour)), lp(0, 6));
        }
        content.addView(caption(getString(R.string.rice_title)), lp(8, 4));
        content.addView(row(getString(R.string.alias_title), getString(R.string.alias_sub), null,
            v -> AppAliases.showManager(this, this::rebuild)), lp(0, 6));
        final boolean barOn = driftPrefs().getInt(K_BAR_ON, 0) != 0;
        content.addView(driftToggle(getString(R.string.bar_title), getString(R.string.bar_sub), K_BAR_ON, barOn), lp(0, 6));
        if (barOn) {
            final int barPos = driftPrefs().getInt(K_BAR_POS, 0);
            content.addView(row(getString(R.string.bar_pos), getString(barPos == 0 ? R.string.bar_top : R.string.bar_bottom), null,
                v -> chooseBarPosition(barPos)), lp(0, 6));
        }
        content.addView(driftToggle(getString(R.string.term_title), getString(R.string.term_sub), K_TERM,
            driftPrefs().getInt(K_TERM, 0) != 0), lp(0, 6));
        content.addView(row(getString(R.string.neo_title), getString(R.string.neo_sub), null,
            v -> startActivity(new Intent(this, NeofetchActivity.class))), lp(0, 8));

        // --- Diagnostics ---
        content.addView(section(getString(R.string.section_diagnostics)), lp(12, 6));
        content.addView(row(getString(R.string.diagnostics), getString(R.string.diagnostics_sub), null, v ->
            startActivity(new Intent(this, DiagnosticsActivity.class))), lp(0, 8));

        // --- About ---
        content.addView(section(getString(R.string.section_about)), lp(12, 6));
        content.addView(row(getString(R.string.about_original), PROJECT_URL.replace("https://", ""), null, v -> openUrl(PROJECT_URL)), lp(0, 8));
        content.addView(row(getString(R.string.about_official), OFFICIAL_URL.replace("https://", ""), null, v -> openUrl(OFFICIAL_URL)), lp(0, 8));

        scroll.post(() -> scroll.scrollTo(0, keep));
    }

    // ---- preview ---------------------------------------------------------------

    /** Pushes the current settings into the preview; a picture is decoded off the main thread. */
    private void updatePreview() {
        final int slots = Native.dockCount();
        if (a.source != Appearance.SOURCE_IMAGE || !Appearance.hasImage(this)) {
            previewGen++;
            preview.set(a, slots);
            return;
        }
        final long rev = Appearance.rev(this);
        if (rev == previewRev && preview.hasBitmap()) {
            preview.setSlots(slots);
            preview.setColors(a);
            return;
        }
        preview.set(a, slots); // colours at once, the picture follows
        final int gen = ++previewGen;
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            Appearance full = Appearance.readWithBitmap(app);
            runOnUiThread(() -> {
                if (isDestroyed() || gen != previewGen) return;
                previewRev = rev;
                preview.set(full, Native.dockCount());
            });
        }, "drift-preview").start();
    }

    /**
     * Miniature of the home screen. Every Paint, Path and Rect is created once; set() rebuilds only
     * the shader and the layout numbers, and onDraw allocates nothing.
     */
    private final class PreviewView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pic = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF box = new RectF();
        private final RectF tmp = new RectF();
        private final android.graphics.Matrix m = new android.graphics.Matrix();
        private final android.graphics.DashPathEffect dash = new android.graphics.DashPathEffect(new float[] {dp(3), dp(3)}, 0f);
        private Appearance ap = Appearance.defaults();
        private android.graphics.BitmapShader shader;
        private int slots = 5;
        private final float[] cards = new float[12]; // 3 cards: x, y, w, h
        private final float[] dock = new float[4]; // pill x, y, w, h
        private float slot;

        PreviewView(android.content.Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(1));
        }

        boolean hasBitmap() {
            return shader != null;
        }

        void setSlots(int n) {
            slots = n;
            layoutDock();
            invalidate();
        }

        void setColors(Appearance n) {
            ap = n;
            invalidate();
        }

        void set(Appearance n, int slotCount) {
            ap = n;
            slots = slotCount;
            shader = null;
            if (n.source == Appearance.SOURCE_IMAGE && n.bitmap != null) {
                shader = new android.graphics.BitmapShader(n.bitmap,
                    n.imageMode == Appearance.IMAGE_INFINITE ? Shader.TileMode.REPEAT : Shader.TileMode.CLAMP,
                    n.imageMode == Appearance.IMAGE_INFINITE ? Shader.TileMode.REPEAT : Shader.TileMode.CLAMP);
                fitShader();
            }
            layoutDock();
            invalidate();
        }

        private void fitShader() {
            if (shader == null || getWidth() == 0) return;
            Bitmap b = ap.bitmap;
            if (ap.imageMode == Appearance.IMAGE_INFINITE) {
                float k = Math.min(1f, dp(70) / (float) Math.max(b.getWidth(), b.getHeight()));
                m.setScale(k, k);
            } else {
                float k = Math.max(getWidth() / (float) b.getWidth(), getHeight() / (float) b.getHeight());
                m.setScale(k, k);
                m.postTranslate((getWidth() - b.getWidth() * k) / 2f, (getHeight() - b.getHeight() * k) / 2f);
            }
            shader.setLocalMatrix(m);
            pic.setShader(shader); // set again after every matrix change
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            float cw = w * 0.2f;
            float ch = h * 0.34f;
            cards[0] = w * 0.08f; cards[1] = h * 0.14f; cards[2] = cw; cards[3] = ch;
            cards[4] = w * 0.36f; cards[5] = h * 0.08f; cards[6] = cw; cards[7] = ch;
            cards[8] = w * 0.62f; cards[9] = h * 0.2f; cards[10] = cw; cards[11] = ch;
            layoutDock();
            fitShader();
        }

        private void layoutDock() {
            float w = getWidth();
            float h = getHeight();
            if (w == 0) return;
            float margin = w * 0.04f;
            float btn = h * 0.2f;
            float avail = w - margin * 2 - btn - margin - dp(6);
            slot = Math.min(h * 0.17f, (avail - dp(2) * (slots - 1)) / slots);
            float pw = slot * slots + dp(2) * (slots - 1) + dp(6);
            dock[0] = margin; dock[2] = pw; dock[3] = slot + dp(6); dock[1] = h - margin - dock[3];
        }

        @Override protected void onDraw(Canvas c) {
            Appearance.Palette pl = ap.pal;
            float w = getWidth();
            float h = getHeight();
            float r = dp(16);
            box.set(0, 0, w, h);
            if (shader != null) {
                c.drawRoundRect(box, r, r, pic);
            } else {
                fill.setColor(ap.source == Appearance.SOURCE_IMAGE ? ap.avg : ap.bg);
                c.drawRoundRect(box, r, r, fill);
                if (ap.source != Appearance.SOURCE_IMAGE && ap.tune.dots) {
                    fill.setColor(Appearance.withAlpha(ap.dot, ap.tune.dotAlpha));
                    float step = dp(14) * ap.tune.dotSpace;
                    float dr = Math.max(0.6f, dp(1) * ap.tune.dotSize);
                    for (float y = step / 2; y < h; y += step) {
                        for (float x = step / 2; x < w; x += step) c.drawCircle(x, y, dr, fill);
                    }
                }
            }
            if (ap.source == Appearance.SOURCE_IMAGE && ap.tune.dim > 0.005f) {
                box.set(0, 0, w, h);
                fill.setColor(Math.round(255 * ap.tune.dim) << 24);
                c.drawRoundRect(box, r, r, fill);
            }
            for (int i = 0; i < 3; i++) {
                float x = cards[i * 4], y = cards[i * 4 + 1], cw = cards[i * 4 + 2], ch = cards[i * 4 + 3];
                tmp.set(x, y, x + cw, y + ch);
                Tuning tn = ap.tune;
                float cr = dp(6) * (tn.radius / 0.16f); // 0.16 is the original corner radius
                int sa = Math.round(0x40 * tn.shadow);
                if (sa > 0) {
                    fill.setColor(sa << 24);
                    box.set(x - 1, y + 1, x + cw + 1, y + ch + 3);
                    c.drawRoundRect(box, cr + dp(1), cr + dp(1), fill);
                }
                fill.setColor(Appearance.withAlpha(pl.card, tn.cardAlpha));
                c.drawRoundRect(tmp, cr, cr, fill);
                float lw = i == 1 ? dp(2) : dp(1) * tn.border;
                if (lw > 0.05f) {
                    line.setColor(i == 1 ? pl.accent : pl.stroke);
                    line.setStrokeWidth(lw);
                    c.drawRoundRect(tmp, cr, cr, line);
                }
                fill.setColor(pl.placeholder);
                c.drawCircle(x + cw / 2f, y + ch * 0.4f, cw * 0.2f, fill);
                fill.setColor(pl.textDim);
                box.set(x + cw * 0.2f, y + ch * 0.78f, x + cw * 0.8f, y + ch * 0.78f + dp(3));
                c.drawRoundRect(box, dp(2), dp(2), fill);
            }
            // dock
            tmp.set(dock[0], dock[1], dock[0] + dock[2], dock[1] + dock[3]);
            fill.setColor(Appearance.withAlpha(pl.pill, ap.tune.dockAlpha));
            c.drawRoundRect(tmp, dock[3] * 0.4f, dock[3] * 0.4f, fill);
            line.setStrokeWidth(dp(1));
            line.setColor(pl.stroke);
            c.drawRoundRect(tmp, dock[3] * 0.4f, dock[3] * 0.4f, line);
            for (int i = 0; i < slots; i++) {
                float sx = dock[0] + dp(3) + i * (slot + dp(2));
                float sy = dock[1] + dp(3);
                if (i < 3) {
                    fill.setColor(pl.placeholder);
                    c.drawCircle(sx + slot / 2f, sy + slot / 2f, slot * 0.42f, fill);
                } else {
                    line.setColor(pl.textDim);
                    line.setPathEffect(dash);
                    box.set(sx + slot * 0.1f, sy + slot * 0.1f, sx + slot * 0.9f, sy + slot * 0.9f);
                    c.drawRoundRect(box, slot * 0.25f, slot * 0.25f, line);
                    line.setPathEffect(null);
                }
            }
            float bx = w - w * 0.04f - h * 0.1f;
            fill.setColor(pl.accent);
            c.drawCircle(bx, dock[1] + dock[3] / 2f, h * 0.1f, fill);
        }
    }

    // ---- themes ----------------------------------------------------------------

    private LinearLayout themeGrid() {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                final int[] t = THEMES[rowIdx * 3 + col];
                boolean on = a.source == Appearance.SOURCE_COLORS && a.bg == t[0] && a.dot == t[1] && a.ui == t[2];
                TextView chip = text(getString(THEME_NAMES[rowIdx * 3 + col]), 13, t[2], true);
                chip.setGravity(Gravity.CENTER);
                chip.setSingleLine(true);
                chip.setPadding(dp(4), dp(14), dp(4), dp(14));
                GradientDrawable g = rounded(t[0], 12);
                g.setStroke(on ? dp(2.5f) : dp(1), on ? t[2] : t[1]);
                chip.setBackground(g);
                chip.setOnClickListener(v -> {
                    Appearance.putInt(this, Appearance.K_SOURCE, Appearance.SOURCE_COLORS);
                    Appearance.putInt(this, Appearance.K_BG, t[0]);
                    Appearance.putInt(this, Appearance.K_DOT, t[1]);
                    Appearance.putInt(this, Appearance.K_UI, t[2]);
                    rebuild();
                });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                cp.setMargins(dp(3), dp(3), dp(3), dp(3));
                r.addView(chip, cp);
            }
            grid.addView(r);
        }
        return grid;
    }

    /** Omarchy-style themes: two columns of cards, each with its name and four colour swatches. */
    private LinearLayout omarchyGrid() {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        OmarchyTheme[] all = OmarchyTheme.ALL;
        for (int i = 0; i < all.length; i += 2) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            for (int k = 0; k < 2; k++) {
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                cp.setMargins(dp(3), dp(3), dp(3), dp(3));
                if (i + k < all.length) {
                    r.addView(omarchyCard(all[i + k]), cp);
                } else {
                    r.addView(new View(this), cp); // keeps the last card the same width
                }
            }
            grid.addView(r);
        }
        return grid;
    }

    private LinearLayout omarchyCard(OmarchyTheme t) {
        boolean on = a.theme == t;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable g = rounded(t.bg, 12);
        g.setStroke(on ? dp(2.5f) : dp(1), on ? t.accent : t.stroke);
        card.setBackground(g);
        TextView name = text(t.name, 14, t.text, true);
        name.setSingleLine(true);
        card.addView(name);
        LinearLayout sw = new LinearLayout(this);
        sw.setOrientation(LinearLayout.HORIZONTAL);
        int[] colors = {t.card, t.stroke, t.text, t.accent};
        for (int c : colors) {
            View dot = new View(this);
            GradientDrawable og = new GradientDrawable();
            og.setShape(GradientDrawable.OVAL);
            og.setColor(c);
            og.setStroke(dp(1), t.dim);
            dot.setBackground(og);
            LinearLayout.LayoutParams dp1 = new LinearLayout.LayoutParams(dp(18), dp(18));
            dp1.rightMargin = dp(6);
            sw.addView(dot, dp1);
        }
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(8);
        card.addView(sw, sp);
        card.setOnClickListener(v -> {
            t.apply(this);
            rebuild();
        });
        return card;
    }

    // ---- dock size -------------------------------------------------------------

    private LinearLayout dockRow() {
        final int n = Native.dockCount();
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        TextView minus = stepButton("\u2212", n > 3, () -> changeDock(n - 1));
        TextView value = text(String.valueOf(n), 18, pal.text, true);
        value.setGravity(Gravity.CENTER);
        TextView plus = stepButton("+", n < 8, () -> changeDock(n + 1));
        controls.addView(minus, new LinearLayout.LayoutParams(dp(40), dp(40)));
        controls.addView(value, new LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT));
        controls.addView(plus, new LinearLayout.LayoutParams(dp(40), dp(40)));
        return row(getString(R.string.dock_count), getString(R.string.dock_count_sub), controls, null);
    }

    private TextView stepButton(String label, boolean enabled, Runnable click) {
        TextView t = text(label, 20, enabled ? pal.ink : pal.textDim, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(rounded(enabled ? pal.accent : pal.pill, 20));
        if (enabled) t.setOnClickListener(v -> click.run());
        return t;
    }

    /** Growing is always safe. Shrinking asks first when the slots being removed are occupied. */
    private void changeDock(int count) {
        int current = Native.dockCount();
        if (count == current || count < 3 || count > 8) return;
        if (count > current) {
            applyDock(count);
            return;
        }
        int[] plan = Native.dockPlanResize(count);
        if (plan == null || plan[0] == 0) {
            applyDock(count);
            return;
        }
        // plan: {occupied slots being removed, items moved into free slots, items that would be lost, apps lost}
        String msg = plan[2] > 0
            ? getString(R.string.dock_shrink_loses, plan[0], plan[1], plan[2], plan[3])
            : getString(R.string.dock_shrink_moves, plan[0], plan[1]);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.dock_shrink_title)
            .setMessage(msg)
            .setPositiveButton(R.string.action_shrink, (dlg, w) -> applyDock(count))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void applyDock(int count) {
        Native.dockSetCount(count);
        // Saved with the layout; the file write happens off the main thread.
        final String json = Native.snapshot();
        if (json != null) new Thread(() -> Native.writeSnapshot(json), "drift-save-dock").start();
        rebuild();
    }

    // ---- language --------------------------------------------------------------

    private String languageName() {
        String f = LocaleHelper.forced(this);
        if (LocaleHelper.EN.equals(f)) return getString(R.string.lang_english);
        if (LocaleHelper.RU.equals(f)) return getString(R.string.lang_russian);
        return getString(R.string.lang_system);
    }

    private void chooseLanguage() {
        final String[] values = {LocaleHelper.SYSTEM, LocaleHelper.EN, LocaleHelper.RU};
        String[] names = {getString(R.string.lang_system), getString(R.string.lang_english), getString(R.string.lang_russian)};
        int checked = 0;
        for (int i = 0; i < values.length; i++) if (values[i].equals(LocaleHelper.forced(this))) checked = i;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.language)
            .setSingleChoiceItems(names, checked, (dlg, which) -> {
                dlg.dismiss();
                if (!values[which].equals(LocaleHelper.forced(this))) {
                    LocaleHelper.setForced(this, values[which]);
                    recreate(); // the launcher notices the change in onResume
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    // ---- status ----------------------------------------------------------------

    private void addStatusRows() {
        boolean svc = ThumbService.isEnabled(this);
        content.addView(row(getString(R.string.status_preview_service),
            getString(svc ? R.string.status_on : R.string.status_off_tap), null,
            v -> openSettings(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))), lp(0, 8));

        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        boolean unrestricted = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        content.addView(row(getString(R.string.status_battery),
            getString(unrestricted ? R.string.status_battery_unrestricted : R.string.status_battery_optimized), null,
            v -> openSettings(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))), lp(0, 8));

        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        boolean bgRestricted = am != null && am.isBackgroundRestricted();
        content.addView(row(getString(R.string.status_background),
            getString(bgRestricted ? R.string.status_bg_restricted : R.string.status_bg_free), null,
            v -> openSettings(appInfoIntent())), lp(0, 8));

        content.addView(row(getString(R.string.status_standby), standbyName(), null,
            v -> openSettings(appInfoIntent())), lp(0, 8));

        boolean home = false;
        try {
            android.app.role.RoleManager rm = getSystemService(android.app.role.RoleManager.class);
            home = rm != null && rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME);
        } catch (RuntimeException ignored) {
            // unknown: shown as "not selected"
        }
        content.addView(row(getString(R.string.status_home_app),
            getString(home ? R.string.status_home_yes : R.string.status_home_no), null,
            v -> openSettings(new Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))), lp(0, 8));

        content.addView(row(getString(R.string.status_app_info), getString(R.string.status_app_info_sub), null,
            v -> openSettings(appInfoIntent())), lp(0, 8));
        content.addView(caption(getString(R.string.status_hint)), lp(0, 8));
    }

    private Intent appInfoIntent() {
        return new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
    }

    /** Only ever opens a system screen the user tapped; never changes anything itself. */
    private void openSettings(Intent i) {
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                startActivity(appInfoIntent());
            } catch (ActivityNotFoundException | SecurityException e2) {
                Toast.makeText(this, R.string.toast_cant_open_settings, Toast.LENGTH_LONG).show();
            }
        }
    }

    private String standbyName() {
        try {
            android.app.usage.UsageStatsManager um = (android.app.usage.UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
            int b = um == null ? -1 : um.getAppStandbyBucket();
            if (b <= 10) return getString(R.string.bucket_active);
            if (b <= 20) return getString(R.string.bucket_working);
            if (b <= 30) return getString(R.string.bucket_frequent);
            if (b <= 40) return getString(R.string.bucket_rare);
            return getString(R.string.bucket_restricted);
        } catch (RuntimeException e) {
            return getString(R.string.status_unknown);
        }
    }

    // ---- help ------------------------------------------------------------------

    private void showHelp(int titleRes, int[] heads, int[] bodies) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        for (int i = 0; i < heads.length; i++) {
            int start = sb.length();
            sb.append(getString(heads[i]));
            sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), start, sb.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append("\n").append(getString(bodies[i])).append("\n\n");
        }
        TextView tv = new TextView(this);
        tv.setText(sb);
        tv.setTextSize(15);
        tv.setPadding(dp(20), dp(8), dp(20), dp(8));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(titleRes)
            .setView(sv)
            .setPositiveButton(android.R.string.ok, null)
            .show();
    }

    // ---- voice: model, wake phrase, default assistant --------------------------

    private android.content.SharedPreferences driftPrefs() {
        return getSharedPreferences(PREFS_DRIFT, MODE_PRIVATE);
    }

    private void confirmDownload(String lang) {
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.va_dl_title)
            .setMessage(getString(R.string.va_dl_message, OfflineSpeech.sizeMb(lang)))
            .setPositiveButton(R.string.va_dl_yes, (d, w) -> downloadModel(lang))
            .setNegativeButton(R.string.va_dl_no, null)
            .show();
    }

    private void downloadModel(String lang) {
        final TextView msg = text(getString(R.string.va_dl_progress, 0), 15, pal.text, false);
        msg.setPadding(dp(24), dp(16), dp(24), dp(8));
        final android.app.AlertDialog box = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.voice_model)
            .setView(msg)
            .setCancelable(false)
            .show();
        OfflineSpeech.download(this, lang, new OfflineSpeech.Progress() {
            @Override public void onProgress(int percent) {
                msg.setText(getString(R.string.va_dl_progress, percent));
            }

            @Override public void onDone(boolean ok) {
                if (box.isShowing()) box.dismiss();
                Toast.makeText(SettingsActivity.this, ok ? R.string.va_dl_done : R.string.va_dl_failed, Toast.LENGTH_LONG).show();
                if (!isFinishing()) rebuild();
            }
        });
    }

    private void confirmDeleteModel(String lang) {
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.voice_model)
            .setMessage(R.string.voice_delete_message)
            .setPositiveButton(R.string.voice_delete_yes, (d, w) -> {
                driftPrefs().edit().putInt(K_WAKE, 0).apply();
                WakeService.stop(this);
                OfflineSpeech.delete(this, lang);
                rebuild();
            })
            .setNegativeButton(R.string.va_dl_no, null)
            .show();
    }

    private String wakeStatusText(boolean on) {
        if (!on) return getString(R.string.voice_wake_sub);
        switch (WakeService.status(this)) {
            case WakeService.STATUS_NEED_MODEL:
                return getString(R.string.wake_status_need_model);
            case WakeService.STATUS_NEED_MIC:
                return getString(R.string.wake_status_need_mic);
            case WakeService.STATUS_LISTENING:
                return getString(R.string.wake_status_listening, WakeService.phrase(this));
            default:
                return getString(R.string.wake_status_waiting);
        }
    }

    /**
     * Wake phrase on/off. Needs the model and the microphone. The notification permission (Android 13+) is asked once
     * and never blocks switching it on: without it the service still runs, only its notification is hidden.
     */
    private void setWake(boolean on) {
        final android.content.SharedPreferences drift = driftPrefs();
        if (!on) {
            drift.edit().putInt(K_WAKE, 0).apply();
            WakeService.stop(this);
            rebuild();
            return;
        }
        if (!OfflineSpeech.hasModel(this, OfflineSpeech.lang(this))) {
            confirmDownload(OfflineSpeech.lang(this)); // offer the one-time download right away
            return;
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, REQ_WAKE);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            && !drift.getBoolean(K_ASKED_NOTIF, false)) {
            drift.edit().putBoolean(K_ASKED_NOTIF, true).apply();
            requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
        drift.edit().putInt(K_WAKE, 1).apply();
        WakeService.start(this);
        rebuild();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean micOk = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQ_WAKE) {
            if (micOk) {
                setWake(true);
            } else {
                Toast.makeText(this, R.string.va_no_mic_perm, Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_TEST) {
            if (micOk) {
                testWake();
            } else {
                Toast.makeText(this, R.string.va_no_mic_perm, Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_NOTIF && !isFinishing()) {
            rebuild(); // nothing else to do: the service runs either way
        }
    }

    private void choosePhrase() {
        final String[] presets = WakeService.presets(this);
        String[] items = new String[presets.length + 1];
        System.arraycopy(presets, 0, items, 0, presets.length);
        items[presets.length] = getString(R.string.wake_own);
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.wake_phrase_title)
            .setItems(items, (d, which) -> {
                if (which < presets.length) {
                    savePhrase(presets[which]);
                } else {
                    ownPhrase();
                }
            })
            .show();
    }

    private void ownPhrase() {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setText(WakeService.phrase(this));
        input.setSelectAllOnFocus(true);
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.wake_own)
            .setMessage(R.string.wake_own_hint)
            .setView(input)
            .setPositiveButton(R.string.wake_save, (d, w) -> {
                String p = WakeService.normalize(input.getText().toString());
                if (p.split(" ").length >= 2 && p.length() >= 6) {
                    savePhrase(p);
                } else {
                    Toast.makeText(this, R.string.wake_own_short, Toast.LENGTH_LONG).show();
                }
            })
            .setNegativeButton(R.string.va_dl_no, null)
            .show();
    }

    private void savePhrase(String phrase) {
        driftPrefs().edit().putString(K_PHRASE, WakeService.normalize(phrase)).apply();
        WakeService.reload();
        rebuild();
    }

    /** Listens for the phrase right now and shows what the phone hears, so a wrong word can be spotted at once. */
    private void testWake() {
        final String lang = OfflineSpeech.lang(this);
        if (!OfflineSpeech.hasModel(this, lang)) {
            confirmDownload(lang);
            return;
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, REQ_TEST);
            return;
        }
        final String phrase = WakeService.phrase(this);
        final TextView msg = text(getString(R.string.wake_test_loading), 16, pal.text, false);
        msg.setPadding(dp(24), dp(16), dp(24), dp(8));
        final android.app.AlertDialog box = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.wake_test_title)
            .setView(msg)
            .setNegativeButton(R.string.va_close, null)
            .create();
        final OfflineSpeech.Session[] session = new OfflineSpeech.Session[1];
        WakeService.setPaused(true); // the microphone is used by the test meanwhile
        box.setOnDismissListener(d -> {
            if (session[0] != null) session[0].stop();
            WakeService.setPaused(false);
        });
        box.show();
        final int sensitivity = WakeService.sensitivity(this);
        session[0] = OfflineSpeech.listen(this, lang, WakeService.grammar(phrase), 0, true, new OfflineSpeech.Listener() {
            private boolean done;

            @Override public void onReady() {
                msg.setText(getString(R.string.wake_test_say, phrase));
            }

            @Override public void onPartial(String text) {
                if (!done) msg.setText(getString(R.string.wake_test_heard, text, phrase));
            }

            // The same decision the service makes, so the test shows what would really happen.
            @Override public void onResultJson(String json) {
                if (WakeService.accepts(json, phrase, sensitivity)) {
                    done = true;
                    msg.setText(R.string.wake_test_ok);
                } else {
                    done = false;
                    msg.setText(getString(R.string.wake_test_filtered, textOf(json)));
                }
            }

            private String textOf(String json) {
                try {
                    return new org.json.JSONObject(json).optString("text", "");
                } catch (org.json.JSONException e) {
                    return "";
                }
            }

            @Override public void onResult(String text) {}

            @Override public void onEmpty() {}

            @Override public void onFailure(int messageRes) {
                msg.setText(messageRes);
            }
        });
    }

    private void askProfileName() {
        final android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.profiles_name_hint);
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.profiles_save)
            .setView(input)
            .setPositiveButton(R.string.wake_save, (d, w) -> {
                String n = input.getText().toString().trim();
                if (LookProfiles.save(this, n)) {
                    Toast.makeText(this, getString(R.string.profiles_saved, n), Toast.LENGTH_SHORT).show();
                    rebuild();
                }
            })
            .setNegativeButton(R.string.va_dl_no, null)
            .show();
    }

    private void profileActions(final String name) {
        String[] items = {getString(R.string.profiles_apply), getString(R.string.profiles_delete)};
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(name)
            .setItems(items, (d, which) -> {
                if (which == 0) {
                    LookProfiles.apply(this, name);
                } else {
                    LookProfiles.delete(this, name);
                }
                rebuild();
            })
            .show();
    }

    private void pickAutoTheme(final boolean forDay) {
        String[] names = new String[OmarchyTheme.ALL.length];
        for (int i = 0; i < names.length; i++) names[i] = OmarchyTheme.ALL[i].name;
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(forDay ? R.string.auto_day : R.string.auto_night)
            .setItems(names, (d, which) -> {
                AutoTheme.setTheme(this, forDay, OmarchyTheme.ALL[which]);
                rebuild();
            })
            .show();
    }

    private void chooseBarPosition(int current) {
        String[] names = {getString(R.string.bar_top), getString(R.string.bar_bottom)};
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.bar_pos)
            .setSingleChoiceItems(names, current, (d, which) -> {
                driftPrefs().edit().putInt(K_BAR_POS, which).apply();
                d.dismiss();
                rebuild();
            })
            .show();
    }

    private String sensName(int sens) {
        switch (sens) {
            case WakeService.SENS_NORMAL:
                return getString(R.string.wake_sens_normal);
            case WakeService.SENS_RELAXED:
                return getString(R.string.wake_sens_relaxed);
            default:
                return getString(R.string.wake_sens_strict);
        }
    }

    private void chooseSensitivity(int current) {
        String[] names = {sensName(WakeService.SENS_STRICT), sensName(WakeService.SENS_NORMAL), sensName(WakeService.SENS_RELAXED)};
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.wake_sens_title)
            .setSingleChoiceItems(names, current, (d, which) -> {
                driftPrefs().edit().putInt(K_SENS, which).apply();
                WakeService.reload();
                d.dismiss();
                rebuild();
            })
            .show();
    }

    private String cornerName(int corner) {
        switch (corner) {
            case 1:
                return getString(R.string.corner_top_left);
            case 2:
                return getString(R.string.corner_bottom_right);
            case 3:
                return getString(R.string.corner_bottom_left);
            default:
                return getString(R.string.corner_top_right);
        }
    }

    private void chooseCorner(int current) {
        String[] names = {cornerName(0), cornerName(1), cornerName(2), cornerName(3)};
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.mic_corner)
            .setSingleChoiceItems(names, current, (d, which) -> {
                driftPrefs().edit().putInt(K_MIC_CORNER, which).apply();
                d.dismiss();
                rebuild();
            })
            .show();
    }

    /** The phone's "default digital assistant" screen; where it is differs between phones, so fall back step by step. */
    private void openAssistantSettings() {
        Toast.makeText(this, R.string.voice_default_toast, Toast.LENGTH_LONG).show();
        String[] actions = {android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS,
            android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, android.provider.Settings.ACTION_SETTINGS};
        for (String action : actions) {
            try {
                startActivity(new Intent(action));
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // try the next screen
            }
        }
    }

    private void openUrl(String url) {
        Uri uri = Uri.parse(url);
        // Ask for the default browser itself, so an installed GitHub app does not take the link.
        Intent browser = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER);
        browser.setData(uri);
        browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(browser);
            return;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            // no app registered as the browser: fall through to a plain VIEW
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.toast_no_browser, Toast.LENGTH_LONG).show();
        }
    }

    // ---- picture ---------------------------------------------------------------

    private void pickImage() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*");
        try {
            startActivityForResult(i, REQ_IMAGE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.toast_no_picker, Toast.LENGTH_LONG).show();
        }
    }

    @SuppressWarnings("deprecation")
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQ_IMAGE || result != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        Toast.makeText(this, R.string.toast_loading_picture, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            boolean ok = importImage(uri);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (ok) {
                    Appearance.putInt(this, Appearance.K_SOURCE, Appearance.SOURCE_IMAGE);
                    rebuild();
                } else {
                    Toast.makeText(this, R.string.toast_bad_picture, Toast.LENGTH_LONG).show();
                }
            });
        }, "drift-image-import").start();
    }

    /**
     * Copies the picked image into the app's own storage, shrunk to a size that is enough for any
     * screen. After this Drift never needs the original Uri or any storage permission again.
     */
    private boolean importImage(Uri uri) {
        File tmp = new File(getFilesDir(), Appearance.IMAGE_FILE + ".tmp");
        try {
            Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), uri), (dec, info, src) -> {
                dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int w = info.getSize().getWidth();
                int h = info.getSize().getHeight();
                int m = Math.max(w, h);
                if (m > Appearance.STATIC_MAX_SIDE) {
                    float k = (float) Appearance.STATIC_MAX_SIDE / m;
                    dec.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)));
                }
            });
            boolean saved;
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                saved = b.hasAlpha()
                    ? b.compress(Bitmap.CompressFormat.PNG, 100, out)
                    : b.compress(Bitmap.CompressFormat.JPEG, 92, out);
            }
            b.recycle();
            if (!saved) return false;
            File dest = Appearance.imageFile(this);
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
            return tmp.renameTo(dest);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return false;
        } finally {
            if (tmp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    // ---- fine-tuning widgets ---------------------------------------------------

    private static String show(boolean tenths, String unit, int v) {
        return tenths ? String.format(java.util.Locale.ROOT, "%.1f px", v / 10f)
            : String.format(java.util.Locale.ROOT, "%d%s", v, unit);
    }

    /** A fine-tuning slider (stored with the colours: see {@link Tuning}). */
    private LinearLayout slider(Tuning.Knob k) {
        return sliderImpl(true, k.key, k.title, k.min, k.max, k.def, k.tenths, "%");
    }

    /** A slider for a plain Drift setting (gestures), stored in the "drift" preferences. */
    private LinearLayout driftSlider(String key, int title, int min, int max, int def, String unit) {
        return sliderImpl(false, key, title, min, max, def, false, unit);
    }

    /** Title and value on one line, a slider under it. Changes are saved at once and shown in the preview. */
    private LinearLayout sliderImpl(boolean appearance, String key, int titleRes, int min, int max, int def,
                                    boolean tenths, String unit) {
        final String prefsName = appearance ? "drift_appearance" : PREFS_DRIFT;
        int current = getSharedPreferences(prefsName, MODE_PRIVATE).getInt(key, def);
        current = Math.max(min, Math.min(max, current));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(6));
        box.setBackground(rounded(pal.card, 14));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(text(getString(titleRes), 16, pal.text, false),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView value = text(show(tenths, unit, current), 14, pal.accent, true);
        head.addView(value);
        box.addView(head);
        android.widget.SeekBar bar = new android.widget.SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(current - min);
        bar.setProgressTintList(ColorStateList.valueOf(pal.accent));
        bar.setThumbTintList(ColorStateList.valueOf(pal.accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(pal.stroke));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                int v = progress + min;
                value.setText(show(tenths, unit, v));
                if (appearance) {
                    Appearance.putInt(SettingsActivity.this, key, v);
                    a = Appearance.read(SettingsActivity.this);
                    preview.setColors(a);
                } else {
                    getSharedPreferences(prefsName, MODE_PRIVATE).edit().putInt(key, v).apply();
                }
            }

            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}

            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });
        box.addView(bar);
        return box;
    }

    /** On/off row for a plain Drift setting (gestures, voice), stored in the "drift" preferences. */
    private LinearLayout driftToggle(String title, String subtitle, String key, boolean on) {
        TextView state = text(getString(on ? R.string.tune_on : R.string.tune_off), 14, on ? pal.accent : pal.textDim, true);
        return row(title, subtitle, state, v -> {
            driftPrefs().edit().putInt(key, on ? 0 : 1).apply();
            rebuild();
        });
    }

    private LinearLayout toggle(String title, String key, boolean on) {
        TextView state = text(getString(on ? R.string.tune_on : R.string.tune_off), 14, on ? pal.accent : pal.textDim, true);
        return row(title, null, state, v -> {
            Appearance.putInt(this, key, on ? 0 : 1);
            rebuild();
        });
    }

    // ---- widgets ---------------------------------------------------------------

    private int dp(float v) {
        return Math.round(v * d);
    }

    private static LinearLayout.LayoutParams lp(int topDp, int bottomDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        float d = android.content.res.Resources.getSystem().getDisplayMetrics().density;
        p.topMargin = Math.round(topDp * d);
        p.bottomMargin = Math.round(bottomDp * d);
        return p;
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView section(String s) {
        return text(s, 13, pal.accent, true);
    }

    private TextView caption(String s) {
        return text(s, 13, pal.textDim, false);
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private LinearLayout row(String title, String subtitle, View trailing, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(13), dp(16), dp(13));
        r.setBackground(new RippleDrawable(ColorStateList.valueOf((pal.text & 0x00FFFFFF) | 0x30000000),
            rounded(pal.card, 14), null));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 16, pal.text, false));
        if (subtitle != null) col.addView(text(subtitle, 13, pal.textDim, false));
        r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (trailing != null) r.addView(trailing);
        r.setOnClickListener(click);
        return r;
    }

    private LinearLayout colorRow(String title, int color, int defaultColor, String key) {
        View swatch = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(dp(1.5f), pal.stroke);
        swatch.setBackground(g);
        swatch.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
        String hex = String.format(java.util.Locale.ROOT, "#%06X", color & 0xFFFFFF);
        return row(title, hex, swatch, v ->
            ColorPickerDialog.show(this, title, color, defaultColor, c -> {
                Appearance.putInt(this, key, c);
                rebuild();
            }));
    }

    private LinearLayout segmented(String left, boolean leftOn, Runnable onLeft, String right, boolean rightOn, Runnable onRight) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setPadding(dp(4), dp(4), dp(4), dp(4));
        box.setBackground(rounded(pal.card, 14));
        box.addView(segment(left, leftOn, onLeft), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(segment(right, rightOn, onRight), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return box;
    }

    private TextView segment(String label, boolean on, Runnable click) {
        TextView t = text(label, 15, on ? pal.ink : pal.text, on);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(10), dp(8), dp(10));
        t.setBackground(on ? rounded(pal.accent, 11) : null);
        t.setOnClickListener(v -> {
            if (!on) click.run();
        });
        return t;
    }
}
