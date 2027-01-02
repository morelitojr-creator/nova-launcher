package com.novaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Where NOVA scenes live: bundled samples in assets/scenes, imported ones in files/scenes.
 * Which widgets are on and which scene wallpaper is active are separate prefs; the normal
 * image wallpaper is never touched.
 */
final class SceneStore {
    static final class Entry {
        String id; String name; String type; boolean interactive; boolean builtin;
    }

    private static final String PREFS = "nova_scenes";

    private SceneStore() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "scenes");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static String read(Context c, String id) {
        try {
            InputStream in;
            if (id.startsWith("b:")) {
                in = c.getAssets().open("scenes/" + id.substring(2) + ".json");
            } else {
                in = new java.io.FileInputStream(new File(dir(c), id.substring(2) + ".json"));
            }
            return slurp(in);
        } catch (Exception e) {
            return null;
        }
    }

    private static String slurp(InputStream in) throws java.io.IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > NovaScene.MAX_BYTES) return null;
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { in.close(); } catch (Exception ignored) { }
        }
    }

    /** A fresh instance each call: layers keep per-view animation state. */
    static NovaScene load(Context c, String id) {
        String json = read(c, id);
        if (json == null) return null;
        try { return NovaScene.parse(id, json); } catch (Exception e) { return null; }
    }

    static List<Entry> list(Context c) {
        List<Entry> out = new ArrayList<>();
        try {
            String[] names = c.getAssets().list("scenes");
            if (names != null) {
                Arrays.sort(names);
                for (String n : names) {
                    if (n.endsWith(".json")) add(c, out, "b:" + n.substring(0, n.length() - 5), true);
                }
            }
        } catch (Exception ignored) { }
        File[] files = dir(c).listFiles();
        if (files != null) {
            Arrays.sort(files);
            for (File f : files) {
                String n = f.getName();
                if (n.endsWith(".json")) add(c, out, "u:" + n.substring(0, n.length() - 5), false);
            }
        }
        return out;
    }

    private static void add(Context c, List<Entry> out, String id, boolean builtin) {
        NovaScene s = load(c, id);
        if (s == null) return;
        Entry e = new Entry();
        e.id = id; e.name = s.name; e.type = s.type; e.interactive = s.interactive; e.builtin = builtin;
        out.add(e);
    }

    /** Validates and copies a picked file in. Returns the scene name, or null if it is not a valid scene. */
    static String importUri(Context c, Uri uri) {
        try {
            String json = slurp(c.getContentResolver().openInputStream(uri));
            if (json == null) return null;
            NovaScene s = NovaScene.parse("u:tmp", json);
            String base = s.name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
            if (base.isEmpty() || base.equals("-")) base = "scene";
            String slug = base;
            int i = 2;
            while (new File(dir(c), slug + ".json").exists()) slug = base + "-" + (i++);
            FileOutputStream out = new FileOutputStream(new File(dir(c), slug + ".json"));
            try { out.write(json.getBytes(StandardCharsets.UTF_8)); } finally { out.close(); }
            return s.name;
        } catch (Exception e) {
            return null;
        }
    }

    static void delete(Context c, String id) {
        if (!id.startsWith("u:")) return;
        new File(dir(c), id.substring(2) + ".json").delete();
        setWidget(c, id, false);
        if (id.equals(activeWallpaper(c))) setWallpaper(c, "");
    }

    // ---- widgets on home

    static List<String> widgets(Context c) {
        String raw = prefs(c).getString("widgets", "");
        List<String> ids = new ArrayList<>();
        if (raw.isEmpty()) return ids;
        for (String s : raw.split(",")) if (!s.isEmpty()) ids.add(s);
        return ids;
    }

    static boolean widgetOn(Context c, String id) { return widgets(c).contains(id); }

    static void setWidget(Context c, String id, boolean on) {
        List<String> ids = widgets(c);
        ids.remove(id);
        if (on && ids.size() < 6) ids.add(id);
        StringBuilder sb = new StringBuilder();
        for (String s : ids) { if (sb.length() > 0) sb.append(','); sb.append(s); }
        prefs(c).edit().putString("widgets", sb.toString()).apply();
    }

    // ---- scene wallpaper (drawn over the image wallpaper; "" = off)

    static String activeWallpaper(Context c) { return prefs(c).getString("wall", ""); }

    static void setWallpaper(Context c, String id) {
        prefs(c).edit().putString("wall", id == null ? "" : id).apply();
    }
}
