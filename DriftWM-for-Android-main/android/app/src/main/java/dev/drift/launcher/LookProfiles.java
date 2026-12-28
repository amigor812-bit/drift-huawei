package dev.drift.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Named looks: save the current theme, colours and fine-tuning under a name ("night", "work") and bring it back in one
 * tap or by voice ("profile night"). A picture used as background is not copied; the profile only remembers that a
 * picture was in use.
 */
final class LookProfiles {
    private static final String PREFS = "drift";
    private static final String K_PROFILES = "profiles";
    private static final int MAX = 20;

    private LookProfiles() {}

    private static JSONObject load(Context c) {
        try {
            String raw = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_PROFILES, "{}");
            return new JSONObject(raw == null ? "{}" : raw);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static void store(Context c, JSONObject o) {
        SharedPreferences.Editor e = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        e.putString(K_PROFILES, o.toString()).apply();
    }

    static List<String> names(Context c) {
        ArrayList<String> out = new ArrayList<>();
        Iterator<String> it = load(c).keys();
        while (it.hasNext()) out.add(it.next());
        return out;
    }

    /** Saves the current look under a name (an existing name is replaced). Returns false when the name is empty. */
    static boolean save(Context c, String name) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) return false;
        JSONObject all = load(c);
        try {
            JSONObject look = new JSONObject();
            for (Map.Entry<String, Object> e : Appearance.snapshot(c).entrySet()) look.put(e.getKey(), e.getValue());
            all.put(n, look);
        } catch (JSONException e) {
            return false;
        }
        while (all.length() > MAX) {
            Iterator<String> it = all.keys();
            if (!it.hasNext()) break;
            all.remove(it.next());
        }
        store(c, all);
        return true;
    }

    /** Applies a saved look. Returns false when there is no such profile. */
    static boolean apply(Context c, String name) {
        JSONObject look = load(c).optJSONObject(name);
        if (look == null) return false;
        LinkedHashMap<String, Object> values = new LinkedHashMap<>();
        Iterator<String> it = look.keys();
        while (it.hasNext()) {
            String k = it.next();
            Object v = look.opt(k);
            if (v instanceof Integer || v instanceof String) values.put(k, v);
        }
        Appearance.restore(c, values);
        return true;
    }

    static void delete(Context c, String name) {
        JSONObject all = load(c);
        all.remove(name);
        store(c, all);
    }

    /** The saved name that matches what was said (whole name first, then a name containing it), or null. */
    static String find(Context c, String spoken) {
        String q = WakeService.normalize(spoken);
        if (q.isEmpty()) return null;
        String partial = null;
        for (String n : names(c)) {
            String nn = WakeService.normalize(n);
            if (nn.equals(q)) return n;
            if (partial == null && (nn.contains(q) || q.contains(nn))) partial = n;
        }
        return partial;
    }
}
