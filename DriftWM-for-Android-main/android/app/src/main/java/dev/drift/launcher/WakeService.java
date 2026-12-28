package dev.drift.launcher;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/**
 * The optional wake phrase ("\u041f\u0440\u0438\u0432\u0435\u0442, \u0414\u0440\u0438\u0444\u0442" / "Hey Drift"). While switched on in Drift settings this foreground
 * service listens on the phone with a tiny phrase-only recognizer (offline, nothing is recorded or sent), and
 * opens the assistant when it hears the phrase. It is paused while the assistant itself uses the microphone.
 *
 * It costs battery and shows a permanent notification (Android requires it for a service that uses the
 * microphone), so it is off by default. It needs the offline speech model and the microphone permission.
 */
public final class WakeService extends Service {
    private static final String CHANNEL = "drift_wake";
    private static final int NOTIFICATION_ID = 7;
    private static final long COOLDOWN_MS = 10000;

    /** How picky the phrase detector is. Strict (default): only the phrase on its own, as a short, clear utterance. */
    static final int SENS_STRICT = 0;
    /** The phrase may have other speech around it, but only a finished utterance counts. */
    static final int SENS_NORMAL = 1;
    /** Also reacts while the phrase is still being said (fast, but fires more often by mistake). */
    static final int SENS_RELAXED = 2;
    private static final double MAX_PHRASE_SECONDS = 2.2;
    private static final double MIN_WORD_CONFIDENCE = 0.5;

    static final int STATUS_OFF = 0;
    static final int STATUS_NEED_MODEL = 1;
    static final int STATUS_NEED_MIC = 2;
    static final int STATUS_LISTENING = 3;
    static final int STATUS_WAITING = 4;

    private static final String PREFS = "drift";
    private static final String K_ON = "wake_on";
    private static final String K_PHRASE = "wake_phrase";
    private static final String K_SENS = "wake_sens";

    private static volatile WakeService instance;

    private OfflineSpeech.Session session;
    private boolean paused;
    /** Another app (a call, a voice message, dictation) is recording: stay silent and out of the way. */
    private boolean pausedByOthers;
    private AudioManager audio;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AudioManager.AudioRecordingCallback recordingCallback = new AudioManager.AudioRecordingCallback() {
        @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
            int n = configs == null ? 0 : configs.size();
            if (session != null && n > 1) { // ours plus somebody else's
                pausedByOthers = true;
                endSession();
            } else if (session == null && pausedByOthers && n == 0 && !paused) {
                pausedByOthers = false;
                begin();
            }
        }
    };
    private long lastTrigger;

    static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(K_ON, 0) != 0;
    }

    // ---- the phrase ------------------------------------------------------------
    // The phrase must be made of ordinary words that exist in the speech model: a word the model does not know
    // can never be heard. So the presets are common words, a phrase needs at least two words, and "Test the
    // wake phrase" in Settings shows what the phone actually hears.

    static String[] presets(Context c) {
        return "ru".equals(OfflineSpeech.lang(c))
            ? new String[] {"\u043f\u0440\u0438\u0432\u0435\u0442 \u043f\u043e\u043c\u043e\u0449\u043d\u0438\u043a", "\u043e\u043a\u0435\u0439 \u043f\u043e\u043c\u043e\u0449\u043d\u0438\u043a", "\u044d\u0439 \u043f\u043e\u043c\u043e\u0449\u043d\u0438\u043a", "\u0441\u043b\u0443\u0448\u0430\u0439 \u043f\u043e\u043c\u043e\u0449\u043d\u0438\u043a", "\u043f\u0440\u0438\u0432\u0435\u0442 \u0430\u0441\u0441\u0438\u0441\u0442\u0435\u043d\u0442", "\u043e\u043a\u0435\u0439 \u0430\u0441\u0441\u0438\u0441\u0442\u0435\u043d\u0442"}
            : new String[] {"hey assistant", "ok assistant", "okay assistant", "hey drift", "ok drift", "hey computer"};
    }

    static String phrase(Context c) {
        String p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_PHRASE, null);
        p = p == null ? "" : normalize(p);
        return p.isEmpty() ? presets(c)[0] : p;
    }

    /** Lower case, letters and digits only, single spaces: the form the recognizer returns. */
    static String normalize(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char ch : s.toLowerCase(Locale.ROOT).toCharArray()) {
            if (ch == '\u0451') ch = '\u0435';
            sb.append(Character.isLetterOrDigit(ch) ? ch : ' ');
        }
        return sb.toString().trim().replaceAll("\\s+", " ");
    }

    /** Only the phrase (and "[unk]" for everything else) is allowed, which is what keeps this cheap. */
    static String grammar(String phrase) {
        return new JSONArray().put(phrase).put("[unk]").toString();
    }

    /** The whole phrase was heard, as whole words. */
    static boolean matches(String heard, String phrase) {
        String t = " " + normalize(heard) + " ";
        return !phrase.isEmpty() && t.contains(" " + phrase + " ");
    }

    static int sensitivity(Context c) {
        int v = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(K_SENS, SENS_STRICT);
        return v < SENS_STRICT || v > SENS_RELAXED ? SENS_STRICT : v;
    }

    /**
     * Whether a finished result opens the assistant. The recognizer only knows the phrase and "[unk]", so ordinary
     * speech can be forced into the phrase; to keep that from happening in conversation, strict mode accepts only
     * the phrase standing alone (nothing else around it), spoken quickly, with every word clearly recognised.
     * Used by the service and by the Settings test, so the test shows the real decision.
     */
    static boolean accepts(String json, String phrase, int sensitivity) {
        try {
            JSONObject o = new JSONObject(json);
            String raw = o.optString("text", "").toLowerCase(Locale.ROOT);
            if (!matches(raw, phrase)) return false;
            if (sensitivity != SENS_STRICT) return true;
            if (!normalize(raw).equals(phrase)) return false; // "[unk]" or other words next to it: ordinary speech
            JSONArray w = o.optJSONArray("result");
            if (w != null && w.length() > 0) {
                double start = w.getJSONObject(0).optDouble("start", 0);
                double end = w.getJSONObject(w.length() - 1).optDouble("end", 0);
                if (end - start > MAX_PHRASE_SECONDS) return false; // stretched out: not a deliberate call
                for (int i = 0; i < w.length(); i++) {
                    if (w.getJSONObject(i).optDouble("conf", 1.0) < MIN_WORD_CONFIDENCE) return false;
                }
            }
            return true;
        } catch (JSONException | RuntimeException e) {
            return false;
        }
    }

    /** Partial results count only in relaxed mode. */
    static boolean acceptsPartial(String text, String phrase, int sensitivity) {
        return sensitivity == SENS_RELAXED && matches(text, phrase);
    }

    /** What the Settings row shows. */
    static int status(Context c) {
        if (!isEnabled(c)) return STATUS_OFF;
        if (!OfflineSpeech.hasModel(c, OfflineSpeech.lang(c))) return STATUS_NEED_MODEL;
        if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return STATUS_NEED_MIC;
        return instance != null ? STATUS_LISTENING : STATUS_WAITING;
    }

    /** The phrase was changed: listen for the new one. */
    static void reload() {
        WakeService s = instance;
        if (s != null) {
            s.endSession();
            s.begin();
        }
    }

    static boolean isRunning() {
        return instance != null;
    }

    /** Everything the service needs is in place: switched on, microphone allowed, model downloaded. */
    static boolean canRun(Context c) {
        return isEnabled(c)
            && c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            && OfflineSpeech.hasModel(c, OfflineSpeech.lang(c));
    }

    /** Starts the service; only works while the app is visible (Android's rule for microphone services). */
    static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, WakeService.class));
        } catch (RuntimeException ignored) {
            // not allowed right now: it starts the next time Drift is opened
        }
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, WakeService.class));
    }

    /** The assistant window opens/closes: free the microphone for it, then listen for the phrase again. */
    static void setPaused(boolean paused) {
        WakeService s = instance;
        if (s != null) s.pause(paused);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        instance = this;
        try {
            startForeground();
        } catch (RuntimeException e) {
            stopSelf(); // Android refused (started from the background)
            return START_NOT_STICKY;
        }
        if (!canRun(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (audio == null) {
            audio = getSystemService(AudioManager.class);
            if (audio != null) audio.registerAudioRecordingCallback(recordingCallback, main);
        }
        begin();
        return START_STICKY;
    }

    private void startForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.wake_channel),
            NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, SettingsActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.wake_notif_title))
            .setContentText(getString(R.string.wake_notif_text))
            .setOngoing(true)
            .setContentIntent(open)
            .build();
        startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
    }

    private void pause(boolean p) {
        paused = p;
        if (p) {
            endSession();
        } else {
            begin();
        }
    }

    private void endSession() {
        if (session != null) {
            session.stop();
            session = null;
        }
    }

    private void begin() {
        if (session != null || paused || pausedByOthers) return;
        final String lang = OfflineSpeech.lang(this);
        final String phrase = phrase(this);
        final int sens = sensitivity(this);
        session = OfflineSpeech.listen(this, lang, grammar(phrase), 0, true, new OfflineSpeech.Listener() {
            @Override public void onReady() {}

            @Override public void onPartial(String text) {
                if (acceptsPartial(text, phrase, sens)) trigger();
            }

            @Override public void onResultJson(String json) {
                if (accepts(json, phrase, sens)) trigger();
            }

            @Override public void onResult(String text) {}

            @Override public void onEmpty() {}

            @Override public void onFailure(int messageRes) {
                endSession(); // the engine failed: stop quietly instead of looping
                stopSelf();
            }
        });
    }

    private void trigger() {
        long now = SystemClock.elapsedRealtime();
        if (paused || pausedByOthers || now - lastTrigger < COOLDOWN_MS) return;
        lastTrigger = now;
        beep();
        Intent i = new Intent(this, AssistantActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra(AssistantActivity.EXTRA_FROM_WAKE, true); // a false alarm closes itself quickly
        // The assistant window pauses this service (one microphone user at a time).
        if (!ThumbService.startFromService(i)) {
            try {
                startActivity(i);
            } catch (RuntimeException ignored) {
                // Android blocks it from the background: the notification still opens Drift's settings
            }
        }
    }

    /** A short tone so you know it heard you, without looking at the screen. */
    private void beep() {
        try {
            final ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70);
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 180);
            new Handler(Looper.getMainLooper()).postDelayed(tone::release, 500);
        } catch (RuntimeException ignored) {
            // no tone: the window opening is the answer
        }
    }

    @Override public void onDestroy() {
        if (audio != null) {
            audio.unregisterAudioRecordingCallback(recordingCallback);
            audio = null;
        }
        endSession();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
