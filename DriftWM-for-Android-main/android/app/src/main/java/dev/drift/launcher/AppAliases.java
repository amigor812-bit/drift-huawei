package dev.drift.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.widget.EditText;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Your own spoken names for apps: say "music" and Spotify opens, "work chat" opens the work messenger. Names are stored
 * with the app's package name, so they work from the home screen and from the assistant window alike.
 */
final class AppAliases {
    private static final String PREFS = "drift";
    private static final String K_ALIASES = "aliases";

    private AppAliases() {}

    private static JSONObject load(Context c) {
        try {
            String raw = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_ALIASES, "{}");
            return new JSONObject(raw == null ? "{}" : raw);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static void store(Context c, JSONObject o) {
        SharedPreferences.Editor e = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        e.putString(K_ALIASES, o.toString()).apply();
    }

    /** All saved names: spoken name to package. */
    static Map<String, String> all(Context c) {
        LinkedHashMap<String, String> out = new LinkedHashMap<>();
        JSONObject o = load(c);
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            out.put(k, o.optString(k, ""));
        }
        return out;
    }

    /** The package a spoken name stands for, or null. */
    static String lookup(Context c, String spoken) {
        String q = WakeService.normalize(spoken);
        if (q.isEmpty()) return null;
        String pkg = load(c).optString(q, "");
        return pkg.isEmpty() ? null : pkg;
    }

    static void add(Context c, String name, String pkg) {
        String n = WakeService.normalize(name);
        if (n.isEmpty() || pkg == null) return;
        try {
            JSONObject o = load(c);
            o.put(n, pkg);
            store(c, o);
        } catch (JSONException ignored) {
            // nothing sensible to do: the name is simply not saved
        }
    }

    static void remove(Context c, String name) {
        JSONObject o = load(c);
        o.remove(name);
        store(c, o);
    }

    static String labelOf(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    // ---- the editor (Settings) -----------------------------------------------

    /** Lists the saved names (tap one to delete it) with "Add" at the end. {@code changed} runs after any change. */
    static void showManager(Activity a, Runnable changed) {
        final Map<String, String> all = all(a);
        final List<String> names = new ArrayList<>(all.keySet());
        String[] items = new String[names.size() + 1];
        for (int i = 0; i < names.size(); i++) {
            items[i] = names.get(i) + "  \u2192  " + labelOf(a, all.get(names.get(i)));
        }
        items[names.size()] = a.getString(R.string.alias_add);
        builder(a).setTitle(R.string.alias_title).setItems(items, (d, which) -> {
            if (which < names.size()) {
                confirmDelete(a, names.get(which), changed);
            } else {
                pickApp(a, changed);
            }
        }).show();
    }

    private static void confirmDelete(Activity a, String name, Runnable changed) {
        builder(a).setTitle(R.string.alias_title)
            .setMessage(a.getString(R.string.alias_delete, name))
            .setPositiveButton(R.string.voice_delete_yes, (d, w) -> {
                remove(a, name);
                if (changed != null) changed.run();
            })
            .setNegativeButton(R.string.va_dl_no, null)
            .show();
    }

    private static void pickApp(Activity a, Runnable changed) {
        PackageManager pm = a.getPackageManager();
        List<ResolveInfo> found = pm.queryIntentActivities(
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        final ArrayList<String[]> apps = new ArrayList<>(); // {label, package}
        for (ResolveInfo ri : found) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(a.getPackageName())) continue;
            boolean dup = false;
            for (String[] x : apps) {
                if (x[1].equals(pkg)) dup = true;
            }
            if (!dup) apps.add(new String[] {ri.loadLabel(pm).toString(), pkg});
        }
        Collections.sort(apps, (x, y) -> x[0].compareToIgnoreCase(y[0]));
        String[] labels = new String[apps.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = apps.get(i)[0];
        builder(a).setTitle(R.string.alias_pick_app).setItems(labels, (d, which) -> askName(a, apps.get(which)[1], changed)).show();
    }

    private static void askName(Activity a, String pkg, Runnable changed) {
        final EditText input = new EditText(a);
        input.setSingleLine(true);
        input.setHint(R.string.alias_name_hint);
        builder(a).setTitle(labelOf(a, pkg))
            .setView(input)
            .setPositiveButton(R.string.wake_save, (d, w) -> {
                String n = WakeService.normalize(input.getText().toString());
                if (n.isEmpty()) return;
                add(a, n, pkg);
                Toast.makeText(a, a.getString(R.string.alias_saved, n, labelOf(a, pkg)), Toast.LENGTH_SHORT).show();
                if (changed != null) changed.run();
            })
            .setNegativeButton(R.string.va_dl_no, null)
            .show();
    }

    private static AlertDialog.Builder builder(Activity a) {
        return new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }
}
