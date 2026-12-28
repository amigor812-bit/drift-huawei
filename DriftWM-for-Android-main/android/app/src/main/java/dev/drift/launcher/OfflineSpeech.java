package dev.drift.launcher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.SpeechService;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Speech recognition that runs on the phone (Vosk), for phones without a system recognizer
 * (for example Huawei without Google services). The language model is downloaded once, on request,
 * from the Vosk project's site; nothing else is ever sent anywhere, and audio never leaves the phone.
 *
 * Models: small Russian and small English. {@link #listen} is used both for one command
 * (stops after the first phrase or on timeout) and, with a grammar, for the wake phrase (never stops
 * by itself). Every callback arrives on the main thread.
 */
final class OfflineSpeech {
    private static final String BASE_URL = "https://alphacephei.com/vosk/models/";
    private static final String NAME_RU = "vosk-model-small-ru-0.22";
    private static final String NAME_EN = "vosk-model-small-en-us-0.15";
    private static final float RATE = 16000f;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Workers.single("drift-vosk", android.os.Process.THREAD_PRIORITY_DEFAULT);

    private static Model model; // guarded by OfflineSpeech.class
    private static String modelLang = "";
    private static volatile boolean downloading;

    private OfflineSpeech() {}

    interface Listener {
        /** The model is loaded and the microphone is open. */
        void onReady();

        void onPartial(String text);

        /** A finished phrase (never empty). */
        void onResult(String text);

        /**
         * The raw result of a finished phrase (JSON with the words, their times and confidences when the
         * session was opened with {@code words}). Called just before {@link #onResult}.
         */
        default void onResultJson(String json) {}

        /** Nothing was said before the timeout. */
        void onEmpty();

        /** A string resource describing what went wrong. */
        void onFailure(int messageRes);
    }

    interface Progress {
        /** 0..100, while downloading and unpacking. */
        void onProgress(int percent);

        void onDone(boolean ok);
    }

    // ---- models ----------------------------------------------------------------

    /** "ru" for a Russian interface, otherwise "en". */
    static String lang(Context c) {
        String l = c.getResources().getConfiguration().getLocales().get(0).getLanguage();
        return "ru".equals(l) ? "ru" : "en";
    }

    static int sizeMb(String lang) {
        return "ru".equals(lang) ? 45 : 40;
    }

    private static String nameOf(String lang) {
        return "ru".equals(lang) ? NAME_RU : NAME_EN;
    }

    private static File root(Context c) {
        return new File(c.getFilesDir(), "vosk");
    }

    private static File dirOf(Context c, String lang) {
        return new File(root(c), nameOf(lang));
    }

    static boolean hasModel(Context c, String lang) {
        return new File(dirOf(c, lang), "drift.ok").exists();
    }

    static boolean isDownloading() {
        return downloading;
    }

    /** Removes the downloaded model of this language (frees the space). */
    static void delete(Context c, String lang) {
        synchronized (OfflineSpeech.class) {
            if (model != null && lang.equals(modelLang)) {
                try {
                    model.close();
                } catch (RuntimeException ignored) {
                    // already closed
                }
                model = null;
                modelLang = "";
            }
        }
        deleteTree(dirOf(c, lang));
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteTree(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /** Downloads and unpacks the model in the background. Callbacks on the main thread. */
    static void download(Context ctx, String lang, Progress p) {
        if (downloading) return;
        downloading = true;
        final Context c = ctx.getApplicationContext();
        WORKER.execute(() -> {
            boolean ok = false;
            File root = root(c);
            File part = new File(root, nameOf(lang) + ".zip.part");
            try {
                //noinspection ResultOfMethodCallIgnored
                root.mkdirs();
                HttpURLConnection con = (HttpURLConnection) new URL(BASE_URL + nameOf(lang) + ".zip").openConnection();
                con.setConnectTimeout(15000);
                con.setReadTimeout(30000);
                if (con.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + con.getResponseCode());
                long total = con.getContentLengthLong();
                try (InputStream in = new BufferedInputStream(con.getInputStream());
                     FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[64 * 1024];
                    long done = 0;
                    int last = -1;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) (done * 80 / total) : 0; // 0..80 while downloading
                        if (pct != last) {
                            last = pct;
                            final int shown = pct;
                            MAIN.post(() -> p.onProgress(shown));
                        }
                    }
                }
                MAIN.post(() -> p.onProgress(85));
                File target = dirOf(c, lang);
                deleteTree(target);
                unzip(part, root);
                if (!target.isDirectory()) throw new IOException("model folder missing");
                if (!new File(target, "drift.ok").createNewFile()) throw new IOException("marker");
                ok = true;
            } catch (IOException | RuntimeException e) {
                deleteTree(dirOf(c, lang));
            } finally {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                downloading = false;
            }
            final boolean result = ok;
            MAIN.post(() -> {
                if (result) p.onProgress(100);
                p.onDone(result);
            });
        });
    }

    private static void unzip(File zip, File dest) throws IOException {
        String destPath = dest.getCanonicalPath() + File.separator;
        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new java.io.FileInputStream(zip)))) {
            ZipEntry e;
            byte[] buf = new byte[64 * 1024];
            while ((e = zin.getNextEntry()) != null) {
                File out = new File(dest, e.getName());
                if (!out.getCanonicalPath().startsWith(destPath)) throw new IOException("bad entry"); // zip-slip guard
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                }
                try (FileOutputStream fo = new FileOutputStream(out)) {
                    int n;
                    while ((n = zin.read(buf)) > 0) fo.write(buf, 0, n);
                }
            }
        }
    }

    private static synchronized Model load(Context c, String lang) throws IOException {
        if (model == null || !lang.equals(modelLang)) {
            if (model != null) {
                try {
                    model.close();
                } catch (RuntimeException ignored) {
                    // replaced anyway
                }
            }
            model = new Model(dirOf(c, lang).getAbsolutePath());
            modelLang = lang;
        }
        return model;
    }

    // ---- listening -------------------------------------------------------------

    /** One listening round. {@link #stop} ends it early. */
    static final class Session {
        private volatile boolean stopped;
        private SpeechService service; // guarded by this

        synchronized void attach(SpeechService s) {
            if (stopped) {
                release(s);
            } else {
                service = s;
            }
        }

        void stop() {
            SpeechService s;
            synchronized (this) {
                stopped = true;
                s = service;
                service = null;
            }
            if (s != null) release(s);
        }

        boolean isStopped() {
            return stopped;
        }

        private static void release(SpeechService s) {
            try {
                s.stop();
            } catch (RuntimeException ignored) {
                // already stopped
            }
            // The final-result event of stop() is queued on the main thread; free the recognizer after it ran.
            MAIN.postDelayed(() -> {
                try {
                    s.shutdown();
                } catch (RuntimeException ignored) {
                    // nothing to free
                }
            }, 500);
        }
    }

    /**
     * Starts listening. {@code grammar} is a JSON array of phrases ("[unk]" allowed) for the wake phrase, or
     * null for free speech. {@code timeoutMs} > 0: one phrase, then it stops; 0: keeps listening until stopped.
     */
    static Session listen(Context ctx, String lang, String grammar, int timeoutMs, Listener l) {
        return listen(ctx, lang, grammar, timeoutMs, false, l);
    }

    /** As above; {@code words} asks the engine for word times and confidences (used to judge a wake phrase). */
    static Session listen(Context ctx, String lang, String grammar, int timeoutMs, boolean words, Listener l) {
        final Context c = ctx.getApplicationContext();
        final Session session = new Session();
        final boolean once = timeoutMs > 0;
        WORKER.execute(() -> {
            try {
                if (session.isStopped()) return;
                Model m = load(c, lang);
                Recognizer rec = grammar == null ? new Recognizer(m, RATE) : new Recognizer(m, RATE, grammar);
                if (words) rec.setWords(true);
                SpeechService svc = new SpeechService(rec, RATE);
                session.attach(svc);
                if (session.isStopped()) return;
                MAIN.post(l::onReady);
                org.vosk.android.RecognitionListener vl = new org.vosk.android.RecognitionListener() {
                    private boolean finished;

                    @Override public void onPartialResult(String hypothesis) {
                        String t = field(hypothesis, "partial");
                        if (!t.isEmpty() && !finished) l.onPartial(t);
                    }

                    @Override public void onResult(String hypothesis) {
                        String t = field(hypothesis, "text");
                        if (t.isEmpty() || finished) return;
                        if (once) {
                            finished = true;
                            session.stop();
                        }
                        l.onResultJson(hypothesis);
                        l.onResult(t);
                    }

                    @Override public void onFinalResult(String hypothesis) {
                        String t = field(hypothesis, "text");
                        if (t.isEmpty() || finished) return;
                        finished = true;
                        l.onResult(t);
                    }

                    @Override public void onError(Exception e) {
                        if (finished) return;
                        finished = true;
                        session.stop();
                        l.onFailure(R.string.va_offline_error);
                    }

                    @Override public void onTimeout() {
                        if (finished) return;
                        finished = true;
                        session.stop();
                        l.onEmpty();
                    }
                };
                boolean started = once ? svc.startListening(vl, timeoutMs) : svc.startListening(vl);
                if (!started) {
                    session.stop();
                    MAIN.post(() -> l.onFailure(R.string.va_offline_error));
                }
            } catch (IOException | RuntimeException | LinkageError | OutOfMemoryError e) { // a phone short of memory must not crash
                session.stop();
                MAIN.post(() -> l.onFailure(R.string.va_offline_error));
            }
        });
        return session;
    }

    private static String field(String json, String key) {
        try {
            return new JSONObject(json).optString(key, "").trim().toLowerCase(Locale.ROOT);
        } catch (org.json.JSONException | RuntimeException e) {
            return "";
        }
    }
}
