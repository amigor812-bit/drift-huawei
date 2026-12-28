package dev.drift.launcher;

import android.app.Activity;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.BatteryManager;
import android.provider.AlarmClock;
import android.view.KeyEvent;
import android.media.AudioManager;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Extra things the assistant can do besides opening apps: timers and alarms, music keys, battery, date, web search,
 * routes, voice notes, coin and dice. Everything is local; searches and routes hand over to whatever app the phone
 * has for it. The phrase arrives already lower-cased, without punctuation ("\u0451" as "\u0435"), in Russian or English.
 */
final class VoiceSkills {
    interface Out {
        /** Show and speak an answer. */
        void say(int res, Object... args);

        /** The skill hands over to another app: close the assistant. */
        void leave();
    }

    private static final String PREFS = "drift";
    private static final String K_NOTES = "notes";
    private static final int MAX_NOTES = 30;
    private static final Random RANDOM = new Random();

    private VoiceSkills() {}

    /** True when the phrase was one of these skills (and has been carried out). */
    static boolean handle(Activity act, String t, Out out) {
        // ---- music keys (a phone with a music app playing) ----
        if (has(t, "\u043f\u043e\u0441\u0442\u0430\u0432\u044c \u043d\u0430 \u043f\u0430\u0443\u0437\u0443", "\u043f\u0430\u0443\u0437\u0430", "\u043e\u0441\u0442\u0430\u043d\u043e\u0432\u0438 \u043c\u0443\u0437\u044b\u043a\u0443", "\u0432\u044b\u043a\u043b\u044e\u0447\u0438 \u043c\u0443\u0437\u044b\u043a\u0443", "pause music", "stop music") || is(t, "pause")) {
            return media(act, KeyEvent.KEYCODE_MEDIA_PAUSE, out);
        }
        if (has(t, "\u0432\u043a\u043b\u044e\u0447\u0438 \u043c\u0443\u0437\u044b\u043a\u0443", "\u043f\u0440\u043e\u0434\u043e\u043b\u0436\u0438 \u043c\u0443\u0437\u044b\u043a\u0443", "play music", "resume music") || is(t, "play", "resume", "\u0438\u0433\u0440\u0430\u0439", "\u043f\u0440\u043e\u0434\u043e\u043b\u0436\u0438")) {
            return media(act, KeyEvent.KEYCODE_MEDIA_PLAY, out);
        }
        if (has(t, "\u0441\u043b\u0435\u0434\u0443\u044e\u0449\u0438\u0439 \u0442\u0440\u0435\u043a", "\u0441\u043b\u0435\u0434\u0443\u044e\u0449\u0430\u044f \u043f\u0435\u0441\u043d\u044f", "\u0441\u043b\u0435\u0434\u0443\u044e\u0449\u0430\u044f \u043a\u043e\u043c\u043f\u043e\u0437\u0438\u0446\u0438\u044f", "next track", "next song", "skip track", "skip song")) {
            return media(act, KeyEvent.KEYCODE_MEDIA_NEXT, out);
        }
        if (has(t, "\u043f\u0440\u0435\u0434\u044b\u0434\u0443\u0449\u0438\u0439 \u0442\u0440\u0435\u043a", "\u043f\u0440\u0435\u0434\u044b\u0434\u0443\u0449\u0430\u044f \u043f\u0435\u0441\u043d\u044f", "\u043f\u0440\u0435\u0434\u044b\u0434\u0443\u0449\u0430\u044f \u043a\u043e\u043c\u043f\u043e\u0437\u0438\u0446\u0438\u044f", "previous track", "previous song")) {
            return media(act, KeyEvent.KEYCODE_MEDIA_PREVIOUS, out);
        }

        // ---- timer and alarm ----
        if (has(t, "\u0442\u0430\u0439\u043c\u0435\u0440", "timer")) {
            return timer(act, t, out);
        }
        if (has(t, "\u0431\u0443\u0434\u0438\u043b\u044c\u043d\u0438\u043a", "\u0440\u0430\u0437\u0431\u0443\u0434\u0438", "alarm", "wake me")) {
            return alarm(act, t, out);
        }

        // ---- information ----
        if (has(t, "\u0441\u043a\u043e\u043b\u044c\u043a\u043e \u0437\u0430\u0440\u044f\u0434\u0430", "\u0437\u0430\u0440\u044f\u0434 \u0431\u0430\u0442\u0430\u0440\u0435\u0438", "\u0443\u0440\u043e\u0432\u0435\u043d\u044c \u0437\u0430\u0440\u044f\u0434\u0430", "\u0441\u043a\u043e\u043b\u044c\u043a\u043e \u043f\u0440\u043e\u0446\u0435\u043d\u0442\u043e\u0432", "\u0441\u043a\u043e\u043b\u044c\u043a\u043e \u0431\u0430\u0442\u0430\u0440\u0435\u0438", "battery level",
            "how much battery", "battery percent", "battery status") || is(t, "\u0437\u0430\u0440\u044f\u0434", "\u0431\u0430\u0442\u0430\u0440\u0435\u044f", "battery")) {
            BatteryManager bm = (BatteryManager) act.getSystemService(Context.BATTERY_SERVICE);
            if (bm == null) return false;
            out.say(R.string.va_battery, bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
            return true;
        }
        if (has(t, "\u043a\u0430\u043a\u043e\u0435 \u0441\u0435\u0433\u043e\u0434\u043d\u044f \u0447\u0438\u0441\u043b\u043e", "\u043a\u0430\u043a\u0430\u044f \u0441\u0435\u0433\u043e\u0434\u043d\u044f \u0434\u0430\u0442\u0430", "\u043a\u0430\u043a\u043e\u0439 \u0441\u0435\u0433\u043e\u0434\u043d\u044f \u0434\u0435\u043d\u044c", "\u043a\u0430\u043a\u043e\u0435 \u0447\u0438\u0441\u043b\u043e", "what is the date",
            "what s the date", "today s date", "what day is it", "what is today")) {
            Locale loc = act.getResources().getConfiguration().getLocales().get(0);
            out.say(R.string.va_date, DateFormat.getDateInstance(DateFormat.FULL, loc).format(new Date()));
            return true;
        }

        // ---- coin, dice, random number ----
        if (has(t, "\u043f\u043e\u0434\u0431\u0440\u043e\u0441\u044c \u043c\u043e\u043d\u0435\u0442", "\u043e\u0440\u0435\u043b \u0438\u043b\u0438 \u0440\u0435\u0448\u043a\u0430", "flip a coin", "toss a coin", "heads or tails")) {
            out.say(RANDOM.nextBoolean() ? R.string.va_coin_heads : R.string.va_coin_tails);
            return true;
        }
        if (has(t, "\u0431\u0440\u043e\u0441\u044c \u043a\u0443\u0431\u0438\u043a", "\u043a\u0438\u043d\u044c \u043a\u0443\u0431\u0438\u043a", "roll a dice", "roll the dice", "roll a die", "roll dice")) {
            out.say(R.string.va_dice, 1 + RANDOM.nextInt(6));
            return true;
        }
        if (has(t, "\u0441\u043b\u0443\u0447\u0430\u0439\u043d\u043e\u0435 \u0447\u0438\u0441\u043b\u043e", "random number")) {
            out.say(R.string.va_random, 1 + RANDOM.nextInt(100));
            return true;
        }

        // ---- notes ----
        String note = after(t, "\u0437\u0430\u043f\u043e\u043c\u043d\u0438 ", "\u0437\u0430\u043f\u0438\u0448\u0438 ", "\u0437\u0430\u043c\u0435\u0442\u043a\u0430 ", "\u0441\u0434\u0435\u043b\u0430\u0439 \u0437\u0430\u043c\u0435\u0442\u043a\u0443 ", "remember ", "take a note ");
        if (note != null) {
            saveNote(act, note);
            out.say(R.string.va_note_saved, note);
            return true;
        }
        if (has(t, "\u0443\u0434\u0430\u043b\u0438 \u0437\u0430\u043c\u0435\u0442\u043a\u0438", "\u043e\u0447\u0438\u0441\u0442\u0438 \u0437\u0430\u043c\u0435\u0442\u043a\u0438", "\u0441\u0442\u0435\u0440\u0435\u0442\u044c \u0437\u0430\u043c\u0435\u0442\u043a\u0438", "clear notes", "delete notes", "delete my notes")) {
            act.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(K_NOTES).apply();
            out.say(R.string.va_notes_cleared);
            return true;
        }
        if (has(t, "\u043f\u0440\u043e\u0447\u0438\u0442\u0430\u0439 \u0437\u0430\u043c\u0435\u0442\u043a\u0438", "\u043c\u043e\u0438 \u0437\u0430\u043c\u0435\u0442\u043a\u0438", "\u0447\u0442\u043e \u044f \u043f\u0440\u043e\u0441\u0438\u043b \u0437\u0430\u043f\u043e\u043c\u043d\u0438\u0442\u044c", "\u0447\u0442\u043e \u044f \u043f\u0440\u043e\u0441\u0438\u043b\u0430 \u0437\u0430\u043f\u043e\u043c\u043d\u0438\u0442\u044c", "read my notes",
            "read notes", "my notes", "what did i ask you to remember")) {
            List<String> notes = notes(act);
            if (notes.isEmpty()) {
                out.say(R.string.va_notes_empty);
            } else {
                out.say(R.string.va_notes_list, join(notes));
            }
            return true;
        }

        // ---- search and routes (hand over to the phone's apps) ----
        String query = after(t, "\u043d\u0430\u0439\u0434\u0438 \u0432 \u0438\u043d\u0442\u0435\u0440\u043d\u0435\u0442\u0435 ", "\u043d\u0430\u0439\u0434\u0438 ", "\u043f\u043e\u0438\u0449\u0438 ", "\u0437\u0430\u0433\u0443\u0433\u043b\u0438 ", "\u043f\u043e\u0433\u0443\u0433\u043b\u0438 ", "search for ", "search the web for ",
            "look up ");
        if (query != null) {
            out.say(R.string.va_searching, query);
            out.leave();
            webSearch(act, query);
            return true;
        }
        String place = after(t, "\u043f\u0440\u043e\u043b\u043e\u0436\u0438 \u043c\u0430\u0440\u0448\u0440\u0443\u0442 \u0434\u043e ", "\u043f\u043e\u0441\u0442\u0440\u043e\u0439 \u043c\u0430\u0440\u0448\u0440\u0443\u0442 \u0434\u043e ", "\u043c\u0430\u0440\u0448\u0440\u0443\u0442 \u0434\u043e ", "\u043a\u0430\u043a \u0434\u043e\u0435\u0445\u0430\u0442\u044c \u0434\u043e ", "\u043a\u0430\u043a \u0434\u043e\u0431\u0440\u0430\u0442\u044c\u0441\u044f \u0434\u043e ",
            "\u043d\u0430\u0432\u0438\u0433\u0430\u0446\u0438\u044f \u0434\u043e ", "navigate to ", "directions to ", "route to ", "take me to ");
        if (place != null) {
            out.say(R.string.va_route, place);
            out.leave();
            route(act, place);
            return true;
        }
        return false;
    }

    // ---- music ------------------------------------------------------------------

    private static boolean media(Activity act, int keyCode, Out out) {
        AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return false;
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        out.say(R.string.va_ok);
        return true;
    }

    // ---- timer / alarm ---------------------------------------------------------

    private static boolean timer(Activity act, String t, Out out) {
        int seconds = 0;
        if (has(t, "\u043f\u043e\u043b\u0447\u0430\u0441\u0430", "half an hour")) seconds += 30 * 60;
        List<Num> nums = numbers(t);
        for (Num n : nums) {
            String unit = n.next;
            if (unit.startsWith("\u0441\u0435\u043a") || unit.startsWith("sec")) {
                seconds += n.value;
            } else if (unit.startsWith("\u043c\u0438\u043d") || unit.startsWith("min")) {
                seconds += n.value * 60;
            } else if (unit.startsWith("\u0447\u0430\u0441") || unit.startsWith("hour") || unit.equals("hr") || unit.equals("hrs")) {
                seconds += n.value * 3600;
            }
        }
        if (seconds <= 0 && nums.size() == 1 && nums.get(0).next.isEmpty()) seconds = nums.get(0).value * 60; // "timer 5"
        if (seconds <= 0 || seconds > 24 * 3600) return false;
        Intent i = new Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true);
        if (!start(act, i)) {
            out.say(R.string.va_no_handler);
            return true;
        }
        out.say(R.string.va_timer_set, duration(act, seconds));
        return true;
    }

    private static boolean alarm(Activity act, String t, Out out) {
        List<Num> nums = numbers(t);
        if (nums.isEmpty()) return false;
        int hour = nums.get(0).value;
        int minute = 0;
        if (nums.size() > 1 && nums.get(1).value < 60 && !nums.get(1).next.startsWith("\u0447\u0430\u0441")) minute = nums.get(1).value;
        boolean pm = has(t, "\u0432\u0435\u0447\u0435\u0440\u0430", "\u0434\u043d\u044f", " pm", "p m");
        boolean am = has(t, "\u0443\u0442\u0440\u0430", "\u043d\u043e\u0447\u0438", " am", "a m");
        if (pm && hour < 12) hour += 12;
        if (am && hour == 12) hour = 0;
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return false;
        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true);
        if (!start(act, i)) {
            out.say(R.string.va_no_handler);
            return true;
        }
        out.say(R.string.va_alarm_set, String.format(Locale.ROOT, "%02d:%02d", hour, minute));
        return true;
    }

    private static String duration(Activity act, int seconds) {
        StringBuilder sb = new StringBuilder();
        int h = seconds / 3600;
        int m = seconds % 3600 / 60;
        int s = seconds % 60;
        if (h > 0) sb.append(act.getString(R.string.va_unit_h, h));
        if (m > 0) sb.append(sb.length() > 0 ? " " : "").append(act.getString(R.string.va_unit_m, m));
        if (s > 0) sb.append(sb.length() > 0 ? " " : "").append(act.getString(R.string.va_unit_s, s));
        return sb.toString();
    }

    // ---- search / route --------------------------------------------------------

    private static void webSearch(Activity act, String query) {
        Intent search = new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query);
        if (start(act, search)) return;
        // No search app (common without Google): open the web page instead.
        start(act, new Intent(Intent.ACTION_VIEW, Uri.parse("https://duckduckgo.com/?q=" + Uri.encode(query))));
    }

    private static void route(Activity act, String place) {
        if (start(act, new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place))))) return;
        start(act, new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/search?query=" + Uri.encode(place))));
    }

    private static boolean start(Activity act, Intent i) {
        try {
            act.startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    // ---- notes -----------------------------------------------------------------

    private static List<String> notes(Context c) {
        ArrayList<String> out = new ArrayList<>();
        String raw = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_NOTES, "");
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            if (!line.trim().isEmpty()) out.add(line.trim());
        }
        return out;
    }

    private static void saveNote(Context c, String note) {
        List<String> all = notes(c);
        all.add(note.replace('\n', ' '));
        while (all.size() > MAX_NOTES) all.remove(0);
        StringBuilder sb = new StringBuilder();
        for (String n : all) sb.append(n).append('\n');
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(K_NOTES, sb.toString()).apply();
    }

    private static String join(List<String> notes) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < notes.size(); i++) {
            if (i > 0) sb.append(". ");
            sb.append(notes.get(i));
        }
        return sb.toString();
    }

    // ---- text helpers ----------------------------------------------------------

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

    /** The rest of the phrase after one of the given beginnings, or null. */
    private static String after(String t, String... starts) {
        for (String s : starts) {
            if (t.startsWith(s)) {
                String rest = t.substring(s.length()).trim();
                return rest.isEmpty() ? null : rest;
            }
        }
        return null;
    }

    // ---- numbers: digits and number words (Russian and English) ----------------

    /** A number found in the phrase, and the word right after it (the unit: "minutes", "hours", ...). */
    static final class Num {
        final int value;
        final String next;

        Num(int value, String next) {
            this.value = value;
            this.next = next;
        }
    }

    private static final String[] WORDS = {
        // value, then the words that mean it
        "0 \u043d\u043e\u043b\u044c zero",
        "1 \u043e\u0434\u0438\u043d \u043e\u0434\u043d\u0430 \u043e\u0434\u043d\u0443 \u043e\u0434\u043d\u043e\u0433\u043e one", "2 \u0434\u0432\u0430 \u0434\u0432\u0435 \u0434\u0432\u0443\u0445 two", "3 \u0442\u0440\u0438 \u0442\u0440\u0435\u0445 three", "4 \u0447\u0435\u0442\u044b\u0440\u0435 \u0447\u0435\u0442\u044b\u0440\u0435\u0445 four", "5 \u043f\u044f\u0442\u044c \u043f\u044f\u0442\u0438 five",
        "6 \u0448\u0435\u0441\u0442\u044c \u0448\u0435\u0441\u0442\u0438 six", "7 \u0441\u0435\u043c\u044c \u0441\u0435\u043c\u0438 seven", "8 \u0432\u043e\u0441\u0435\u043c\u044c \u0432\u043e\u0441\u044c\u043c\u0438 eight", "9 \u0434\u0435\u0432\u044f\u0442\u044c \u0434\u0435\u0432\u044f\u0442\u0438 nine",
        "10 \u0434\u0435\u0441\u044f\u0442\u044c ten", "11 \u043e\u0434\u0438\u043d\u043d\u0430\u0434\u0446\u0430\u0442\u044c eleven", "12 \u0434\u0432\u0435\u043d\u0430\u0434\u0446\u0430\u0442\u044c twelve", "13 \u0442\u0440\u0438\u043d\u0430\u0434\u0446\u0430\u0442\u044c thirteen",
        "14 \u0447\u0435\u0442\u044b\u0440\u043d\u0430\u0434\u0446\u0430\u0442\u044c fourteen", "15 \u043f\u044f\u0442\u043d\u0430\u0434\u0446\u0430\u0442\u044c fifteen", "16 \u0448\u0435\u0441\u0442\u043d\u0430\u0434\u0446\u0430\u0442\u044c sixteen", "17 \u0441\u0435\u043c\u043d\u0430\u0434\u0446\u0430\u0442\u044c seventeen",
        "18 \u0432\u043e\u0441\u0435\u043c\u043d\u0430\u0434\u0446\u0430\u0442\u044c eighteen", "19 \u0434\u0435\u0432\u044f\u0442\u043d\u0430\u0434\u0446\u0430\u0442\u044c nineteen",
        "20 \u0434\u0432\u0430\u0434\u0446\u0430\u0442\u044c twenty", "30 \u0442\u0440\u0438\u0434\u0446\u0430\u0442\u044c thirty", "40 \u0441\u043e\u0440\u043e\u043a forty", "50 \u043f\u044f\u0442\u044c\u0434\u0435\u0441\u044f\u0442 fifty", "60 \u0448\u0435\u0441\u0442\u044c\u0434\u0435\u0441\u044f\u0442 sixty",
        "70 \u0441\u0435\u043c\u044c\u0434\u0435\u0441\u044f\u0442 seventy", "80 \u0432\u043e\u0441\u0435\u043c\u044c\u0434\u0435\u0441\u044f\u0442 eighty", "90 \u0434\u0435\u0432\u044f\u043d\u043e\u0441\u0442\u043e ninety",
        "100 \u0441\u0442\u043e hundred", "200 \u0434\u0432\u0435\u0441\u0442\u0438", "300 \u0442\u0440\u0438\u0441\u0442\u0430", "400 \u0447\u0435\u0442\u044b\u0440\u0435\u0441\u0442\u0430", "500 \u043f\u044f\u0442\u044c\u0441\u043e\u0442",
    };

    private static int wordValue(String w) {
        for (String line : WORDS) {
            String[] p = line.split(" ");
            for (int i = 1; i < p.length; i++) {
                if (p[i].equals(w)) return Integer.parseInt(p[0]);
            }
        }
        return -1;
    }

    /** Place of a value: ones 1, teens and tens 2, hundreds 3. A group continues only with a smaller place. */
    private static int place(int v) {
        if (v >= 100) return 3;
        if (v >= 10) return 2;
        return 1;
    }

    /**
     * All numbers in the phrase, in order. "\u0434\u0432\u0430\u0434\u0446\u0430\u0442\u044c \u043f\u044f\u0442\u044c" is one number (25); "\u0441\u0435\u043c\u044c \u0442\u0440\u0438\u0434\u0446\u0430\u0442\u044c" are two (7 and 30);
     * digits work too ("7 30", "25").
     */
    static List<Num> numbers(String t) {
        String[] w = t.split(" ");
        ArrayList<Num> out = new ArrayList<>();
        int i = 0;
        while (i < w.length) {
            int v = digitsOrWord(w[i]);
            if (v < 0) {
                i++;
                continue;
            }
            int sum = v;
            int last = place(v);
            boolean teens = v >= 11 && v <= 19;
            boolean digits = isDigits(w[i]);
            i++;
            // Merge only number words in descending places ("\u0441\u0442\u043e \u0434\u0432\u0430\u0434\u0446\u0430\u0442\u044c \u043f\u044f\u0442\u044c", "twenty five").
            while (!digits && !teens && i < w.length) {
                int nv = wordValue(w[i]);
                if (nv < 0 || place(nv) >= last) break;
                sum += nv;
                last = place(nv);
                teens = nv >= 11 && nv <= 19;
                i++;
            }
            out.add(new Num(sum, i < w.length ? w[i] : ""));
        }
        return out;
    }

    private static boolean isDigits(String s) {
        if (s.isEmpty() || s.length() > 4) return false;
        for (int k = 0; k < s.length(); k++) {
            if (!Character.isDigit(s.charAt(k))) return false;
        }
        return true;
    }

    private static int digitsOrWord(String s) {
        if (isDigits(s)) return Integer.parseInt(s);
        return wordValue(s);
    }
}
