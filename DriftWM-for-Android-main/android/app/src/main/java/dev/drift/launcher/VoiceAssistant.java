package dev.drift.launcher;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Voice assistant: say (or type) a command, Drift does it and answers. Russian and English.
 *
 * Recognition: the system SpeechRecognizer when the phone has one; otherwise (or when it fails, or when
 * "prefer offline" is on) the offline Vosk engine with a one-time model download; the system voice-input
 * dialog is the last resort. In hands-free mode the assistant keeps listening after each answer until
 * you say "stop", say nothing twice, or a command leaves the assistant (open an app, go home...).
 * Commands are matched locally: no account, no network of its own.
 *
 * Everything is created lazily: opening the home screen costs nothing until the assistant is used.
 */
final class VoiceAssistant {
    interface Host {
        /** Apps whose name matches the query, best first (opaque keys for {@link #launchApp}). */
        String[] searchApps(String query);

        void launchApp(String key);

        String labelOf(String key);

        /** Open the list of all apps. */
        void openAppList();

        /** Close the assistant window (the command leaves it). */
        void closeAssistant();

        void goHome();

        void goBack();

        void openDriftSettings();

        void openActionsMenu();

        /** The theme was changed: reload colours now. */
        void themeChanged();

        /** One of AssistantSheet.IDLE / LISTENING / THINKING / SPEAKING. */
        void onState(int state);

        /** What was heard (partial results arrive here too). */
        void onHeard(String text);

        /** The answer to show (and that is spoken when speech is available). */
        void onReply(String text);

        /** A passing message (download progress): shown, but not kept in the history. */
        void onStatus(String text);
    }

    static final int REQ_AUDIO = 4201;
    static final int REQ_SPEECH = 4202;

    private final Activity act;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, String> aliases = new HashMap<>();
    private final Random random = new Random();

    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady;
    private boolean ttsFailed;
    private String pendingSpeech;
    private boolean listening;
    private boolean torchOn;
    private boolean handsFree;
    private int emptyStreak;
    private int emptyLimit = 2;
    private boolean systemBroken;
    private String lastAnswer = "";
    private OfflineSpeech.Session offline;
    private android.app.AlertDialog dialog;
    private final Runnable nextTurn = () -> {
        if (handsFree && !listening) listenNow();
    };

    VoiceAssistant(Activity activity, Host host) {
        this.act = activity;
        this.host = host;
        fillAliases();
    }

    private Locale locale() {
        return act.getResources().getConfiguration().getLocales().get(0);
    }

    private String str(int res, Object... args) {
        return args.length == 0 ? act.getString(res) : act.getString(res, args);
    }

    // ---- listening -------------------------------------------------------------

    /** How many silent or unclear turns in a row end the conversation. */
    void setEmptyLimit(int limit) {
        emptyLimit = Math.max(1, limit);
    }

    /** Hands-free: keep listening after each answer (set by the sheet; off when a command leaves the assistant). */
    void setHandsFree(boolean on) {
        handsFree = on;
        emptyStreak = 0;
        if (!on) main.removeCallbacks(nextTurn);
    }

    /** Orb tapped: start (or cancel) one round of listening. */
    void toggle() {
        if (listening) {
            cancel();
            handsFree = false;
            host.onState(AssistantSheet.IDLE);
            return;
        }
        stopSpeaking();
        listenNow();
    }

    /** Starts listening now (asks for the microphone first when needed). Does nothing while already listening. */
    void listenNow() {
        if (listening) return;
        if (act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            act.requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        start();
    }

    void onPermissionResult(int requestCode, int[] grantResults) {
        if (requestCode != REQ_AUDIO) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            start();
        } else {
            fail(R.string.va_no_mic_perm);
        }
    }

    /** Result of the system voice-input dialog (last-resort path). */
    void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_SPEECH) return;
        listening = false;
        if (resultCode == Activity.RESULT_OK && data != null) {
            handleAll(data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS));
        } else {
            host.onState(AssistantSheet.IDLE);
        }
    }

    /** Typed or tapped command: same path as a spoken one. */
    void runText(String text) {
        cancel();
        stopSpeaking();
        ArrayList<String> one = new ArrayList<>();
        one.add(text);
        handleAll(one);
    }

    private boolean systemRecognizerAvailable() {
        if (systemBroken) return false;
        try {
            for (ResolveInfo ri : act.getPackageManager().queryIntentServices(
                new Intent(RecognitionService.SERVICE_INTERFACE), 0)) {
                // Drift declares a placeholder recognizer for the assistant role: it does not count.
                if (ri.serviceInfo != null && !act.getPackageName().equals(ri.serviceInfo.packageName)) return true;
            }
        } catch (RuntimeException ignored) {
            // treat as unavailable
        }
        return false;
    }

    private void start() {
        String lang = OfflineSpeech.lang(act);
        boolean preferOffline = act.getSharedPreferences("drift", Context.MODE_PRIVATE).getInt("voice_offline", 0) != 0
            && OfflineSpeech.hasModel(act, lang);
        if (systemRecognizerAvailable() && !preferOffline) {
            startRecognizer();
        } else {
            startOffline(lang);
        }
    }

    private Intent recognizerIntent() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale().toLanguageTag());
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, str(R.string.va_state_listening));
        return i;
    }

    private void startRecognizer() {
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(act);
                recognizer.setRecognitionListener(new Listener());
            }
            listening = true;
            host.onHeard("");
            host.onState(AssistantSheet.LISTENING);
            recognizer.startListening(recognizerIntent());
        } catch (RuntimeException e) {
            listening = false;
            systemBroken = true;
            start();
        }
    }

    // ---- offline engine --------------------------------------------------------

    private void startOffline(String lang) {
        if (!OfflineSpeech.hasModel(act, lang)) {
            askDownload(lang);
            return;
        }
        listening = true;
        host.onHeard("");
        host.onState(AssistantSheet.THINKING); // loading the model
        offline = OfflineSpeech.listen(act, lang, null, 12000, new OfflineSpeech.Listener() {
            @Override public void onReady() {
                host.onState(AssistantSheet.LISTENING);
            }

            @Override public void onPartial(String text) {
                host.onHeard(text);
            }

            @Override public void onResult(String text) {
                listening = false;
                ArrayList<String> one = new ArrayList<>();
                one.add(text);
                handleAll(one);
            }

            @Override public void onEmpty() {
                listening = false;
                noMatch();
            }

            @Override public void onFailure(int messageRes) {
                listening = false;
                fail(messageRes);
            }
        });
    }

    private void askDownload(String lang) {
        if (OfflineSpeech.isDownloading()) {
            host.onStatus(str(R.string.va_dl_progress, 0));
            return;
        }
        // Without a model the system dialog is still tried, so nothing is lost for phones that have one.
        host.onState(AssistantSheet.IDLE);
        if (dialog != null && dialog.isShowing()) return;
        dialog = new android.app.AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.va_dl_title)
            .setMessage(str(R.string.va_dl_message, OfflineSpeech.sizeMb(lang)))
            .setPositiveButton(R.string.va_dl_yes, (d, w) -> startDownload(lang))
            .setNegativeButton(R.string.va_dl_no, (d, w) -> startSystemDialog())
            .show();
    }

    private void startDownload(String lang) {
        host.onStatus(str(R.string.va_dl_progress, 0));
        OfflineSpeech.download(act, lang, new OfflineSpeech.Progress() {
            @Override public void onProgress(int percent) {
                host.onStatus(str(R.string.va_dl_progress, percent));
            }

            @Override public void onDone(boolean ok) {
                if (ok) {
                    host.onStatus(str(R.string.va_dl_done));
                    listenNow();
                } else {
                    fail(R.string.va_dl_failed);
                }
            }
        });
    }

    private void startSystemDialog() {
        try {
            listening = true;
            host.onState(AssistantSheet.LISTENING);
            act.startActivityForResult(recognizerIntent(), REQ_SPEECH);
        } catch (ActivityNotFoundException | SecurityException e) {
            listening = false;
            fail(R.string.va_no_speech);
        }
    }

    void cancel() {
        listening = false;
        main.removeCallbacks(nextTurn);
        if (offline != null) {
            offline.stop();
            offline = null;
        }
        if (recognizer != null) {
            try {
                recognizer.cancel();
            } catch (RuntimeException ignored) {
                // already stopped
            }
        }
    }

    void destroy() {
        handsFree = false;
        cancel();
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        if (recognizer != null) {
            try {
                recognizer.destroy();
            } catch (RuntimeException ignored) {
                // nothing to do
            }
            recognizer = null;
        }
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (RuntimeException ignored) {
                // nothing to do
            }
            tts = null;
        }
        main.removeCallbacksAndMessages(null);
        if (torchOn) setTorch(false);
    }

    private final class Listener implements RecognitionListener {
        @Override public void onReadyForSpeech(Bundle params) {}

        @Override public void onBeginningOfSpeech() {}

        @Override public void onRmsChanged(float rmsdB) {}

        @Override public void onBufferReceived(byte[] buffer) {}

        @Override public void onEndOfSpeech() {
            if (listening) host.onState(AssistantSheet.THINKING);
        }

        @Override public void onPartialResults(Bundle partialResults) {
            ArrayList<String> p = partialResults == null ? null
                : partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (p != null && !p.isEmpty()) host.onHeard(p.get(0));
        }

        @Override public void onEvent(int eventType, Bundle params) {}

        @Override public void onError(int error) {
            listening = false;
            switch (error) {
                case SpeechRecognizer.ERROR_NO_MATCH:
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                    noMatch();
                    break;
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    fail(R.string.va_no_mic_perm);
                    break;
                default:
                    // Service present but unusable (network, or no Google services): use the offline engine.
                    if (recognizer != null) {
                        try {
                            recognizer.destroy();
                        } catch (RuntimeException ignored) {
                            // nothing to do
                        }
                        recognizer = null;
                    }
                    systemBroken = true;
                    start();
                    break;
            }
        }

        @Override public void onResults(Bundle results) {
            listening = false;
            handleAll(results == null ? null
                : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION));
        }
    }

    // ---- commands --------------------------------------------------------------

    private void handleAll(ArrayList<String> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            noMatch();
            return;
        }
        host.onHeard(candidates.get(0));
        host.onState(AssistantSheet.THINKING);
        // Try every hypothesis from the recognizer, best first.
        for (String c : candidates) {
            if (handle(c)) {
                emptyStreak = 0;
                return;
            }
        }
        emptyStreak++;
        answer(R.string.va_not_understood, true, candidates.get(0));
    }

    /** Nothing (or nothing usable) was heard. */
    private void noMatch() {
        emptyStreak++;
        answer(R.string.va_didnt_catch, false);
    }

    /** An error that listening again cannot fix: show it and leave hands-free mode. */
    private void fail(int res, Object... args) {
        handsFree = false;
        answer(res, false, args);
    }

    /** The command takes the user out of the assistant: stop listening and close the window. */
    private void leave() {
        handsFree = false;
        main.removeCallbacks(nextTurn);
        host.closeAssistant();
    }

    private void scheduleNextTurn(long delayMs) {
        if (!handsFree) return;
        if (emptyStreak >= emptyLimit) { // said nothing (twice, or once after the wake phrase): the conversation is over
            handsFree = false;
            host.closeAssistant();
            return;
        }
        main.removeCallbacks(nextTurn);
        main.postDelayed(nextTurn, delayMs);
    }

    /** True when the phrase was understood and carried out. */
    private boolean handle(String raw) {
        String t = strip(normalize(raw));
        if (t.isEmpty()) return false;

        if (themeCommand(t)) return true;
        if (profileCommand(t)) return true;
        if (skills(t)) return true;
        String target = openTarget(t);
        if (target != null) {
            if (system(target)) return true;
            return openApp(target);
        }
        if (system(t)) return true;
        // A bare app name ("youtube") is taken as "open youtube".
        return t.split(" ").length <= 3 && openApp(t);
    }

    /** Timers, alarms, music keys, battery, date, search, routes, notes, coin and dice (see {@link VoiceSkills}). */
    private boolean skills(String t) {
        return VoiceSkills.handle(act, t, new VoiceSkills.Out() {
            @Override public void say(int res, Object... args) {
                answer(res, true, args);
            }

            @Override public void leave() {
                VoiceAssistant.this.leave();
            }
        });
    }

    /** Saved looks: "profile night", "save profile work", "list profiles", "delete profile night". */
    private boolean profileCommand(String t) {
        String name = afterAny(t, "\u0441\u043e\u0445\u0440\u0430\u043d\u0438 \u043f\u0440\u043e\u0444\u0438\u043b\u044c ", "\u0441\u043e\u0445\u0440\u0430\u043d\u0438\u0442\u044c \u043f\u0440\u043e\u0444\u0438\u043b\u044c ", "save profile ", "save look ");
        if (name != null) {
            if (LookProfiles.save(act, name)) {
                answer(R.string.va_profile_saved, true, name);
                return true;
            }
            return false;
        }
        name = afterAny(t, "\u0443\u0434\u0430\u043b\u0438 \u043f\u0440\u043e\u0444\u0438\u043b\u044c ", "\u0443\u0434\u0430\u043b\u0438\u0442\u044c \u043f\u0440\u043e\u0444\u0438\u043b\u044c ", "delete profile ", "remove profile ");
        if (name != null) {
            String found = LookProfiles.find(act, name);
            if (found == null) {
                answer(R.string.va_profile_unknown, true, name);
            } else {
                LookProfiles.delete(act, found);
                answer(R.string.va_profile_deleted, true, found);
            }
            return true;
        }
        if (has(t, "\u0441\u043f\u0438\u0441\u043e\u043a \u043f\u0440\u043e\u0444\u0438\u043b\u0435\u0439", "\u043c\u043e\u0438 \u043f\u0440\u043e\u0444\u0438\u043b\u0438", "list profiles", "my profiles", "show profiles")) {
            java.util.List<String> names = LookProfiles.names(act);
            if (names.isEmpty()) {
                answer(R.string.va_profiles_none, true);
            } else {
                answer(R.string.va_profiles_list, true, android.text.TextUtils.join(", ", names));
            }
            return true;
        }
        name = afterAny(t, "\u0432\u043a\u043b\u044e\u0447\u0438 \u043f\u0440\u043e\u0444\u0438\u043b\u044c ", "\u043f\u0440\u0438\u043c\u0435\u043d\u0438 \u043f\u0440\u043e\u0444\u0438\u043b\u044c ", "\u043f\u043e\u0441\u0442\u0430\u0432\u044c \u043f\u0440\u043e\u0444\u0438\u043b\u044c ", "\u043f\u0440\u043e\u0444\u0438\u043b\u044c ", "apply profile ", "load profile ",
            "profile ");
        if (name != null) {
            String found = LookProfiles.find(act, name);
            if (found == null) {
                answer(R.string.va_profile_unknown, true, name);
            } else {
                LookProfiles.apply(act, found);
                host.themeChanged();
                answer(R.string.va_profile_applied, true, found);
            }
            return true;
        }
        return false;
    }

    private static String afterAny(String t, String... starts) {
        for (String s : starts) {
            if (t.startsWith(s)) {
                String rest = t.substring(s.length()).trim();
                return rest.isEmpty() ? null : rest;
            }
        }
        return null;
    }

    private boolean themeCommand(String t) {
        if (has(t, "\u0441\u043b\u0435\u0434\u0443\u044e\u0449\u0430\u044f \u0442\u0435\u043c\u0430", "\u0441\u043c\u0435\u043d\u0438 \u0442\u0435\u043c\u0443", "\u0441\u043c\u0435\u043d\u0438\u0442\u044c \u0442\u0435\u043c\u0443", "\u043f\u043e\u043c\u0435\u043d\u044f\u0439 \u0442\u0435\u043c\u0443", "\u0434\u0440\u0443\u0433\u0430\u044f \u0442\u0435\u043c\u0430",
            "next theme", "change theme", "switch theme")) {
            return setTheme(OmarchyTheme.step(OmarchyTheme.current(act), 1));
        }
        if (has(t, "\u043f\u0440\u0435\u0434\u044b\u0434\u0443\u0449\u0430\u044f \u0442\u0435\u043c\u0430", "previous theme", "prev theme")) {
            return setTheme(OmarchyTheme.step(OmarchyTheme.current(act), -1));
        }
        if (has(t, "\u0441\u043b\u0443\u0447\u0430\u0439\u043d\u0430\u044f \u0442\u0435\u043c\u0430", "random theme")) {
            OmarchyTheme cur = OmarchyTheme.current(act);
            OmarchyTheme pick = cur;
            for (int i = 0; i < 8 && pick == cur; i++) {
                pick = OmarchyTheme.ALL[random.nextInt(OmarchyTheme.ALL.length)];
            }
            return setTheme(pick);
        }
        if (has(t, "\u0441\u0432\u0435\u0442\u043b\u0430\u044f \u0442\u0435\u043c\u0430", "light theme")) return setTheme(OmarchyTheme.byId("catppuccin-latte"));
        if (has(t, "\u0442\u0435\u043c\u043d\u0430\u044f \u0442\u0435\u043c\u0430", "dark theme")) return setTheme(OmarchyTheme.byId("tokyo-night"));
        if (has(t, "\u0441\u043f\u0438\u0441\u043e\u043a \u0442\u0435\u043c", "\u043a\u0430\u043a\u0438\u0435 \u0442\u0435\u043c\u044b", "\u043a\u0430\u043a\u0438\u0435 \u0435\u0441\u0442\u044c \u0442\u0435\u043c\u044b", "list themes", "list of themes", "show themes")
            || is(t, "\u0442\u0435\u043c\u044b", "themes")) {
            StringBuilder sb = new StringBuilder();
            for (OmarchyTheme th : OmarchyTheme.ALL) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(th.name);
            }
            answer(R.string.va_theme_list, true, sb.toString());
            return true;
        }
        String[] verbs = {"\u0432\u043a\u043b\u044e\u0447\u0438 \u0442\u0435\u043c\u0443 ", "\u043f\u043e\u0441\u0442\u0430\u0432\u044c \u0442\u0435\u043c\u0443 ", "\u0443\u0441\u0442\u0430\u043d\u043e\u0432\u0438 \u0442\u0435\u043c\u0443 ", "\u043f\u0440\u0438\u043c\u0435\u043d\u0438 \u0442\u0435\u043c\u0443 ", "\u0442\u0435\u043c\u0430 ",
            "set theme ", "apply theme ", "use theme ", "switch to theme ", "theme "};
        for (String v : verbs) {
            if (t.startsWith(v)) {
                String name = t.substring(v.length()).trim();
                OmarchyTheme th = OmarchyTheme.find(name);
                if (th == null) {
                    answer(R.string.va_theme_unknown, true, name);
                    return true;
                }
                return setTheme(th);
            }
        }
        return false;
    }

    private boolean setTheme(OmarchyTheme th) {
        if (th == null) return false;
        th.apply(act);
        host.themeChanged();
        answer(R.string.va_theme_set, true, th.name);
        return true;
    }

    /** System-level commands. Matching is deliberately strict so app names are not hijacked. */
    private boolean system(String t) {
        if (is(t, "\u0441\u0442\u043e\u043f", "\u0445\u0432\u0430\u0442\u0438\u0442", "\u043e\u0442\u043c\u0435\u043d\u0430", "\u043e\u0442\u0431\u043e\u0439", "\u0437\u0430\u043a\u0440\u043e\u0439", "\u0437\u0430\u043a\u0440\u044b\u0442\u044c", "\u0441\u043f\u0430\u0441\u0438\u0431\u043e", "\u0432\u0441\u0435", "\u0434\u043e\u0441\u0442\u0430\u0442\u043e\u0447\u043d\u043e",
            "\u0437\u0430\u043a\u0440\u043e\u0439 \u043f\u043e\u043c\u043e\u0449\u043d\u0438\u043a\u0430", "\u0437\u0430\u043a\u0440\u044b\u0442\u044c \u043f\u043e\u043c\u043e\u0449\u043d\u0438\u043a\u0430", "stop", "cancel", "close", "thanks", "thank you",
            "dismiss", "never mind", "nevermind", "that is all", "close assistant")) {
            leave();
            return true;
        }
        if (is(t, "\u043f\u043e\u0432\u0442\u043e\u0440\u0438", "\u043f\u043e\u0432\u0442\u043e\u0440\u0438\u0442\u044c", "\u0435\u0449\u0435 \u0440\u0430\u0437", "\u0441\u043a\u0430\u0436\u0438 \u0435\u0449\u0435 \u0440\u0430\u0437", "repeat", "say again", "say that again")) {
            if (lastAnswer.isEmpty()) return false;
            host.onReply(lastAnswer);
            speak(lastAnswer);
            return true;
        }
        if (has(t, "\u043f\u0440\u0435\u0434\u044b\u0434\u0443\u0449\u0435\u0435 \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0435", "\u043f\u0440\u043e\u0448\u043b\u043e\u0435 \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0435", "\u043f\u043e\u0441\u043b\u0435\u0434\u043d\u0435\u0435 \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0435", "\u043f\u0440\u0435\u0434\u044b\u0434\u0443\u0449\u0430\u044f \u043f\u0440\u043e\u0433\u0440\u0430\u043c\u043c\u0430",
            "\u0432\u0435\u0440\u043d\u0438 \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0435", "\u043f\u0435\u0440\u0435\u043a\u043b\u044e\u0447\u0438 \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0435", "previous app", "last app", "switch app", "switch back")) {
            return switchApp(true);
        }
        if (has(t, "\u0441\u043b\u0435\u0434\u0443\u044e\u0449\u0435\u0435 \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0435", "next app", "forward app")) {
            return switchApp(false);
        }
        if (has(t, "\u0441\u043f\u0438\u0441\u043e\u043a \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0439", "\u0432\u0441\u0435 \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u044f", "\u043c\u0435\u043d\u044e \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0439", "app list", "app drawer", "all apps")) {
            leave();
            host.openAppList();
            return true;
        }
        if (has(t, "\u0441\u043a\u0440\u043e\u0439 \u043d\u0430\u0437\u0432\u0430\u043d\u0438\u044f", "\u0443\u0431\u0435\u0440\u0438 \u043d\u0430\u0437\u0432\u0430\u043d\u0438\u044f", "\u0431\u0435\u0437 \u043d\u0430\u0437\u0432\u0430\u043d\u0438\u0439", "hide labels", "hide names")) {
            return tune(Tuning.K_LABELS, 0);
        }
        if (has(t, "\u043f\u043e\u043a\u0430\u0436\u0438 \u043d\u0430\u0437\u0432\u0430\u043d\u0438\u044f", "\u0432\u0435\u0440\u043d\u0438 \u043d\u0430\u0437\u0432\u0430\u043d\u0438\u044f", "show labels", "show names")) {
            return tune(Tuning.K_LABELS, 1);
        }
        if (has(t, "\u0441\u043a\u0440\u043e\u0439 \u0442\u043e\u0447\u043a\u0438", "\u0443\u0431\u0435\u0440\u0438 \u0442\u043e\u0447\u043a\u0438", "\u0431\u0435\u0437 \u0442\u043e\u0447\u0435\u043a", "hide dots")) {
            return tune(Tuning.K_DOTS, 0);
        }
        if (has(t, "\u043f\u043e\u043a\u0430\u0436\u0438 \u0442\u043e\u0447\u043a\u0438", "\u0432\u0435\u0440\u043d\u0438 \u0442\u043e\u0447\u043a\u0438", "show dots")) {
            return tune(Tuning.K_DOTS, 1);
        }
        if (has(t, "\u0441\u0431\u0440\u043e\u0441\u044c \u0432\u0438\u0434", "\u0441\u0431\u0440\u043e\u0441\u044c \u043d\u0430\u0441\u0442\u0440\u043e\u0439\u043a\u0438 \u0432\u0438\u0434\u0430", "\u0441\u0431\u0440\u043e\u0441\u044c \u0442\u043e\u043d\u043a\u0443\u044e \u043d\u0430\u0441\u0442\u0440\u043e\u0439\u043a\u0443", "reset look", "reset tuning")) {
            Appearance.resetTuning(act);
            host.themeChanged();
            answer(R.string.va_ok, true);
            return true;
        }
        if (has(t, "\u043d\u0435\u043e\u0444\u0435\u0442\u0447", "neofetch", "\u0438\u043d\u0444\u043e\u0440\u043c\u0430\u0446\u0438\u044f \u043e \u0441\u0438\u0441\u0442\u0435\u043c\u0435", "\u0438\u043d\u0444\u043e\u0440\u043c\u0430\u0446\u0438\u044e \u043e \u0441\u0438\u0441\u0442\u0435\u043c\u0435", "\u043f\u043e\u043a\u0430\u0436\u0438 \u0441\u0438\u0441\u0442\u0435\u043c\u0443", "system info",
            "about this phone")) {
            leave();
            try {
                act.startActivity(new Intent(act, NeofetchActivity.class));
            } catch (ActivityNotFoundException ignored) {
                // cannot happen: the screen is part of this app
            }
            return true;
        }
        if (has(t, "\u0444\u043e\u043d\u0430\u0440", "flashlight", "torch")) {
            boolean off = has(t, "\u0432\u044b\u043a\u043b\u044e\u0447", "\u043f\u043e\u0433\u0430\u0441", "off");
            setTorch(!off);
            answer(off ? R.string.va_flash_off : R.string.va_flash_on, true);
            return true;
        }
        if (has(t, "\u0431\u044b\u0441\u0442\u0440\u044b\u0435 \u043d\u0430\u0441\u0442\u0440\u043e\u0439\u043a\u0438", "quick settings")) {
            return action(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, R.string.va_quick_settings);
        }
        if (has(t, "\u0443\u0432\u0435\u0434\u043e\u043c\u043b\u0435\u043d", "\u0448\u0442\u043e\u0440\u043a", "notification")) {
            return action(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, R.string.va_notifications);
        }
        if (has(t, "\u043d\u0435\u0434\u0430\u0432\u043d", "\u043f\u043e\u0441\u043b\u0435\u0434\u043d\u0438\u0435 \u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u044f", "\u043c\u043d\u043e\u0433\u043e\u0437\u0430\u0434\u0430\u0447\u043d", "recent apps", "recents", "overview")) {
            return action(AccessibilityService.GLOBAL_ACTION_RECENTS, R.string.va_recents);
        }
        if (has(t, "\u0437\u0430\u0431\u043b\u043e\u043a\u0438\u0440", "\u0431\u043b\u043e\u043a\u0438\u0440\u043e\u0432\u043a\u0430 \u044d\u043a\u0440\u0430\u043d\u0430", "lock screen") || word(t, "lock")) {
            return action(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN, R.string.va_locking);
        }
        if (has(t, "\u0441\u043a\u0440\u0438\u043d\u0448\u043e\u0442", "\u0441\u043d\u0438\u043c\u043e\u043a \u044d\u043a\u0440\u0430\u043d\u0430", "screenshot")) {
            return action(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT, R.string.va_screenshot);
        }
        if (is(t, "\u043d\u0430\u0437\u0430\u0434", "back", "\u0432\u0435\u0440\u043d\u0438\u0441\u044c")) {
            handsFree = false;
            host.goBack();
            return true;
        }
        if (is(t, "\u0434\u043e\u043c\u043e\u0439", "home", "\u043d\u0430 \u0433\u043b\u0430\u0432\u043d\u0443\u044e", "\u0440\u0430\u0431\u043e\u0447\u0438\u0439 \u0441\u0442\u043e\u043b", "go home")) {
            handsFree = false;
            host.goHome();
            return true;
        }
        if (is(t, "\u0433\u0440\u043e\u043c\u0447\u0435", "louder", "volume up", "\u043f\u0440\u0438\u0431\u0430\u0432\u044c \u0437\u0432\u0443\u043a", "\u0443\u0432\u0435\u043b\u0438\u0447\u044c \u0433\u0440\u043e\u043c\u043a\u043e\u0441\u0442\u044c")) {
            return volume(AudioManager.ADJUST_RAISE);
        }
        if (is(t, "\u0442\u0438\u0448\u0435", "quieter", "volume down", "\u0443\u0431\u0430\u0432\u044c \u0437\u0432\u0443\u043a", "\u0443\u043c\u0435\u043d\u044c\u0448\u0438 \u0433\u0440\u043e\u043c\u043a\u043e\u0441\u0442\u044c")) {
            return volume(AudioManager.ADJUST_LOWER);
        }
        if (has(t, "\u043a\u043e\u0442\u043e\u0440\u044b\u0439 \u0447\u0430\u0441", "\u0441\u043a\u043e\u043b\u044c\u043a\u043e \u0432\u0440\u0435\u043c\u0435\u043d\u0438", "what time", "current time") || is(t, "\u0432\u0440\u0435\u043c\u044f", "time")) {
            String now = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale()).format(new Date());
            answer(R.string.va_time, true, now);
            return true;
        }
        if (has(t, "\u0432\u0430\u0439 \u0444\u0430\u0439", "\u0432\u0430\u0439\u0444\u0430\u0439", "wifi", "wi fi")) {
            return panel(new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY), R.string.va_wifi);
        }
        if (has(t, "\u0431\u043b\u044e\u0442\u0443\u0441", "\u0431\u043b\u044e\u0442\u0443\u0437", "bluetooth")) {
            return panel(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS), R.string.va_bluetooth);
        }
        if (has(t, "\u043d\u0430\u0441\u0442\u0440\u043e\u0439\u043a\u0438 drift", "\u043d\u0430\u0441\u0442\u0440\u043e\u0439\u043a\u0438 \u0434\u0440\u0438\u0444\u0442", "drift settings")) {
            handsFree = false;
            host.openDriftSettings();
            return true;
        }
        if (is(t, "\u043d\u0430\u0441\u0442\u0440\u043e\u0439\u043a\u0438", "settings")) {
            return panel(new Intent(Settings.ACTION_SETTINGS), R.string.va_settings);
        }
        if (has(t, "\u0447\u0442\u043e \u0442\u044b \u0443\u043c\u0435\u0435\u0448\u044c", "\u043f\u043e\u043c\u043e\u0449\u044c", "what can you do", "help")) {
            answer(R.string.va_help, true);
            return true;
        }
        if (is(t, "\u043f\u0440\u0438\u0432\u0435\u0442", "hello", "hi")) {
            answer(R.string.va_hello, true);
            return true;
        }
        if (has(t, "\u043c\u0435\u043d\u044e \u0434\u0435\u0439\u0441\u0442\u0432\u0438\u0439", "actions menu")) {
            handsFree = false;
            host.openActionsMenu();
            return true;
        }
        return false;
    }

    /** Your own spoken names for apps (Settings > Extras > Voice names for apps). */
    private boolean aliasApp(String name) {
        String pkg = AppAliases.lookup(act, name);
        if (pkg == null) return false;
        Intent launch = act.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) return false;
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        answer(R.string.va_opening, true, AppAliases.labelOf(act, pkg));
        handsFree = false;
        try {
            act.startActivity(launch);
        } catch (RuntimeException e) {
            return false;
        }
        host.closeAssistant();
        return true;
    }

    private boolean openApp(String name) {
        if (aliasApp(name)) return true;
        // Russian endings ("\u043a\u0430\u043c\u0435\u0440\u0443" -> "\u043a\u0430\u043c\u0435\u0440") are dropped as a fallback so "\u043a\u0430\u043c\u0435\u0440\u0430" still matches.
        String s1 = name.length() >= 5 ? name.substring(0, name.length() - 1) : null;
        String s2 = name.length() >= 6 ? name.substring(0, name.length() - 2) : null;
        String[] tries = {name, aliases.get(name), s1, s2};
        for (String q : tries) {
            if (q == null || q.isEmpty()) continue;
            if (launchFirst(q)) return true;
        }
        // Several words: try the longest word ("the youtube app" -> "youtube").
        String best = null;
        for (String w : name.split(" ")) {
            if (best == null || w.length() > best.length()) best = w;
        }
        if (best != null && !best.equals(name) && best.length() >= 3) {
            String a = aliases.get(best);
            return launchFirst(a != null ? a : best);
        }
        return false;
    }

    private boolean launchFirst(String query) {
        String[] found = host.searchApps(query);
        if (found == null || found.length == 0) return false;
        answer(R.string.va_opening, true, host.labelOf(found[0]));
        handsFree = false;
        host.launchApp(found[0]);
        return true;
    }

    /** Switch to the previous (or next) app the way the swipe along the bottom edge does. */
    private boolean switchApp(boolean previous) {
        if (!ThumbService.isRunning()) {
            fail(R.string.va_need_service);
            try {
                act.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (ActivityNotFoundException ignored) {
                // nothing more to offer
            }
            return true;
        }
        leave();
        // Run after the assistant window is gone, so the target app is brought to the front cleanly.
        new Handler(Looper.getMainLooper()).postDelayed(() -> ThumbService.switchRecent(previous), 300);
        return true;
    }

    private boolean tune(String key, int value) {
        Appearance.putInt(act, key, value);
        host.themeChanged();
        answer(R.string.va_ok, true);
        return true;
    }

    private boolean action(int globalAction, int spoken) {
        if (!ThumbService.isRunning()) {
            fail(R.string.va_need_service);
            try {
                act.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (ActivityNotFoundException ignored) {
                // nothing more to offer
            }
            return true;
        }
        host.onReply(str(spoken));
        leave();
        // After the assistant window is gone, so the action reaches the app underneath it.
        new Handler(Looper.getMainLooper()).postDelayed(() -> ThumbService.globalAction(globalAction), 300);
        return true;
    }

    private boolean panel(Intent i, int spoken) {
        try {
            act.startActivity(i);
            host.onReply(str(spoken));
            leave();
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    private boolean volume(int direction) {
        AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return false;
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
        answer(R.string.va_ok, false);
        return true;
    }

    private void setTorch(boolean on) {
        try {
            CameraManager cm = (CameraManager) act.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return;
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && facing != null
                    && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cm.setTorchMode(id, on);
                    torchOn = on;
                    return;
                }
            }
            host.onReply(str(R.string.va_no_flashlight));
        } catch (CameraAccessException | IllegalArgumentException | SecurityException e) {
            host.onReply(str(R.string.va_flash_fail));
        }
    }

    // ---- replies and speech ----------------------------------------------------

    /** Shows the answer in the sheet and, when asked, speaks it. */
    private void answer(int res, boolean speak, Object... args) {
        String text = str(res, args);
        lastAnswer = text;
        host.onReply(text);
        if (speak) {
            speak(text);
        } else {
            host.onState(AssistantSheet.IDLE);
            scheduleNextTurn(500);
        }
    }

    private void speak(String text) {
        if (ttsFailed) {
            host.onState(AssistantSheet.IDLE);
            scheduleNextTurn(500);
            return;
        }
        if (tts == null) {
            pendingSpeech = text;
            try {
                tts = new TextToSpeech(act.getApplicationContext(), status -> main.post(() -> {
                    if (tts == null) return;
                    if (status != TextToSpeech.SUCCESS) {
                        ttsFailed = true;
                        pendingSpeech = null;
                        host.onState(AssistantSheet.IDLE);
                        scheduleNextTurn(500);
                        return;
                    }
                    ttsReady = true;
                    try {
                        tts.setLanguage(locale());
                        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                            @Override public void onStart(String utteranceId) {
                                main.post(() -> host.onState(AssistantSheet.SPEAKING));
                            }

                            @Override public void onDone(String utteranceId) {
                                main.post(() -> {
                                    host.onState(AssistantSheet.IDLE);
                                    scheduleNextTurn(200); // hands-free: listen again once the answer is spoken
                                });
                            }

                            @Override @SuppressWarnings("deprecation") public void onError(String utteranceId) {
                                main.post(() -> {
                                    host.onState(AssistantSheet.IDLE);
                                    scheduleNextTurn(500);
                                });
                            }
                        });
                    } catch (RuntimeException ignored) {
                        // keep the engine defaults
                    }
                    String p = pendingSpeech;
                    pendingSpeech = null;
                    if (p != null) say(p);
                }));
            } catch (RuntimeException e) {
                tts = null;
                ttsFailed = true;
                host.onState(AssistantSheet.IDLE);
                scheduleNextTurn(500);
            }
            return;
        }
        if (!ttsReady) {
            pendingSpeech = text; // engine still starting: speak when it is ready
            return;
        }
        say(text);
    }

    private void say(String text) {
        try {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "drift-voice");
        } catch (RuntimeException e) {
            host.onState(AssistantSheet.IDLE);
            scheduleNextTurn(500);
        }
    }

    private void stopSpeaking() {
        pendingSpeech = null;
        if (tts != null && ttsReady) {
            try {
                tts.stop();
            } catch (RuntimeException ignored) {
                // nothing to stop
            }
        }
    }

    // ---- text helpers ----------------------------------------------------------

    private static String normalize(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : s.toLowerCase(Locale.ROOT).toCharArray()) {
            if (c == '\u0451') c = '\u0435'; // \u0451 -> \u0435
            sb.append(Character.isLetterOrDigit(c) ? c : ' ');
        }
        return sb.toString().trim().replaceAll("\\s+", " ");
    }

    /** Drops a leading address like "hey drift" / "\u043e\u043a\u0435\u0439 \u0434\u0440\u0438\u0444\u0442" / "\u043f\u043e\u0436\u0430\u043b\u0443\u0439\u0441\u0442\u0430". */
    private static String strip(String t) {
        String[] lead = {"hey drift ", "ok drift ", "okay drift ", "\u044d\u0439 \u0434\u0440\u0438\u0444\u0442 ", "\u043e\u043a\u0435\u0439 \u0434\u0440\u0438\u0444\u0442 ", "\u043e\u043a \u0434\u0440\u0438\u0444\u0442 ",
            "\u043f\u0440\u0438\u0432\u0435\u0442 \u0434\u0440\u0438\u0444\u0442 ", "\u0434\u0440\u0438\u0444\u0442 ", "drift ", "\u043f\u043e\u0436\u0430\u043b\u0443\u0439\u0441\u0442\u0430 ", "please "};
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String l : lead) {
                if (t.startsWith(l)) {
                    t = t.substring(l.length());
                    changed = true;
                }
            }
        }
        for (String tail : new String[] {" \u043f\u043e\u0436\u0430\u043b\u0443\u0439\u0441\u0442\u0430", " please"}) {
            if (t.endsWith(tail)) t = t.substring(0, t.length() - tail.length());
        }
        if (t.equals("\u0434\u0440\u0438\u0444\u0442") || t.equals("drift")) return "";
        return t.trim();
    }

    /** The part after "open"/"\u043e\u0442\u043a\u0440\u043e\u0439"/... or null when the phrase is not an open request. */
    private static String openTarget(String t) {
        String[] verbs = {"\u043e\u0442\u043a\u0440\u043e\u0439 ", "\u043e\u0442\u043a\u0440\u044b\u0442\u044c ", "\u0437\u0430\u043f\u0443\u0441\u0442\u0438 ", "\u0437\u0430\u043f\u0443\u0441\u0442\u0438\u0442\u044c ", "\u0432\u043a\u043b\u044e\u0447\u0438 ", "open ", "launch ", "start ", "run "};
        for (String v : verbs) {
            if (t.startsWith(v)) {
                String rest = t.substring(v.length()).trim();
                for (String junk : new String[] {"\u043f\u0440\u0438\u043b\u043e\u0436\u0435\u043d\u0438\u0435 ", "\u043f\u0440\u043e\u0433\u0440\u0430\u043c\u043c\u0443 ", "app ", "the ", "my "}) {
                    if (rest.startsWith(junk)) rest = rest.substring(junk.length()).trim();
                }
                return rest.isEmpty() ? null : rest;
            }
        }
        return null;
    }

    private static boolean has(String t, String... needles) {
        for (String n : needles) {
            if (t.contains(n)) return true;
        }
        return false;
    }

    private static boolean is(String t, String... exact) {
        for (String e : exact) {
            if (t.equals(e)) return true;
        }
        return false;
    }

    private static boolean word(String t, String w) {
        return (" " + t + " ").contains(" " + w + " ");
    }

    /** Spoken (Cyrillic) names -> the label most apps use. Search is by the app's own label. */
    private void fillAliases() {
        String[][] a = {
            {"\u044e\u0442\u0443\u0431", "youtube"}, {"\u0442\u0435\u043b\u0435\u0433\u0440\u0430\u043c", "telegram"}, {"\u0442\u0435\u043b\u0435\u0433\u0430", "telegram"}, {"\u0432\u0430\u0442\u0441\u0430\u043f", "whatsapp"},
            {"\u0432\u0430\u0446\u0430\u043f", "whatsapp"}, {"\u0432\u043e\u0442\u0441\u0430\u043f", "whatsapp"}, {"\u0445\u0440\u043e\u043c", "chrome"}, {"\u0433\u0443\u0433\u043b", "google"},
            {"\u0432\u043a", "vk"}, {"\u0432\u043a\u043e\u043d\u0442\u0430\u043a\u0442\u0435", "vk"}, {"\u0438\u043d\u0441\u0442\u0430\u0433\u0440\u0430\u043c", "instagram"}, {"\u0438\u043d\u0441\u0442\u0430", "instagram"},
            {"\u0442\u0438\u043a\u0442\u043e\u043a", "tiktok"}, {"\u0442\u0438\u043a \u0442\u043e\u043a", "tiktok"}, {"\u0441\u043f\u043e\u0442\u0438\u0444\u0430\u0439", "spotify"}, {"\u043d\u0435\u0442\u0444\u043b\u0438\u043a\u0441", "netflix"},
            {"\u0444\u0435\u0439\u0441\u0431\u0443\u043a", "facebook"}, {"\u0442\u0432\u0438\u0442\u0442\u0435\u0440", "twitter"}, {"\u0434\u0438\u0441\u043a\u043e\u0440\u0434", "discord"}, {"\u0437\u0443\u043c", "zoom"},
            {"\u044f\u043d\u0434\u0435\u043a\u0441", "yandex"}, {"\u0430\u043b\u0438\u044d\u043a\u0441\u043f\u0440\u0435\u0441\u0441", "aliexpress"}, {"\u043e\u0437\u043e\u043d", "ozon"}, {"\u0430\u0432\u0438\u0442\u043e", "avito"},
            {"\u043a\u0430\u043c\u0435\u0440\u0430", "camera"}, {"\u043a\u0430\u043c\u0435\u0440\u0443", "camera"}, {"\u0433\u0430\u043b\u0435\u0440\u0435\u044f", "gallery"}, {"\u0433\u0430\u043b\u0435\u0440\u0435\u044e", "gallery"},
            {"\u043a\u0430\u043b\u044c\u043a\u0443\u043b\u044f\u0442\u043e\u0440", "calculator"}, {"\u0447\u0430\u0441\u044b", "clock"}, {"\u043a\u043e\u043d\u0442\u0430\u043a\u0442\u044b", "contacts"},
            {"\u0442\u0435\u043b\u0435\u0444\u043e\u043d", "phone"}, {"\u0441\u043e\u043e\u0431\u0449\u0435\u043d\u0438\u044f", "messages"}, {"\u0431\u0440\u0430\u0443\u0437\u0435\u0440", "browser"}, {"\u043a\u0430\u0440\u0442\u044b", "maps"},
            {"\u043f\u043e\u0447\u0442\u0430", "mail"}, {"\u043c\u0443\u0437\u044b\u043a\u0430", "music"}, {"\u0437\u0430\u043c\u0435\u0442\u043a\u0438", "notes"}, {"\u043a\u0430\u043b\u0435\u043d\u0434\u0430\u0440\u044c", "calendar"},
            {"\u0444\u0430\u0439\u043b\u044b", "files"}, {"\u043f\u043e\u0433\u043e\u0434\u0430", "weather"}, {"\u0442\u0435\u0440\u043c\u0438\u043d\u0430\u043b", "termux"}, {"\u0442\u0435\u0440\u043c\u0443\u043a\u0441", "termux"}
        };
        for (String[] p : a) aliases.put(p[0], p[1]);
    }
}
