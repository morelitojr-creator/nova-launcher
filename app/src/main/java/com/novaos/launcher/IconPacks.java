package com.novaos.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.provider.OpenableColumns;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Icon packs in the common launcher format (appfilter.xml): installed pack apps, an uploaded
 * pack APK, or an uploaded .zip with appfilter.xml and PNGs. Apps the pack doesn't cover are
 * masked into the pack's backing when it provides one, otherwise they keep their own icon.
 */
final class IconPacks {
    static final String PREFS = "nova_iconpack";
    private static final String[] ACTIONS = {
            "org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme",
            "org.adw.launcher.icons.ACTION_PICK_ICON"};
    private static final int SIZE = 96;

    private static final class Pack {
        final Map<String, String> byComponent = new HashMap<>();
        final Map<String, String> byPackage = new HashMap<>();
        final List<String> backs = new ArrayList<>();
        String mask, upon;
        float scale = 1f;
        Resources res;
        String resPkg;
        ZipFile zip;
        final Map<String, ZipEntry> zipImages = new HashMap<>();
    }

    private static Pack loaded;
    private static String loadedKey = "";

    private IconPacks() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int version(Context c) { return prefs(c).getInt("v", 0); }

    /** "" = system icons, a package name, or "file" for an uploaded pack. */
    static String current(Context c) { return prefs(c).getString("pack", ""); }

    static String label(Context c) {
        String cur = current(c);
        if (cur.isEmpty()) return "System";
        if ("file".equals(cur)) return prefs(c).getString("label", "File");
        try {
            PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(cur, 0)));
        } catch (PackageManager.NameNotFoundException e) { return "Missing"; }
    }

    /** {package, label} of every installed icon pack. */
    static List<String[]> installed(Context c) {
        PackageManager pm = c.getPackageManager();
        Map<String, String> found = new TreeMap<>();
        for (String action : ACTIONS) {
            try {
                for (ResolveInfo ri : pm.queryIntentActivities(new Intent(action), 0)) {
                    String pkg = ri.activityInfo.packageName;
                    if (!found.containsKey(pkg)) found.put(pkg, String.valueOf(ri.loadLabel(pm)));
                }
            } catch (RuntimeException ignored) { }
        }
        List<String[]> out = new ArrayList<>();
        for (Map.Entry<String, String> e : found.entrySet()) out.add(new String[]{e.getKey(), e.getValue()});
        return out;
    }

    private static void changed(Context c, SharedPreferences.Editor e) {
        synchronized (IconPacks.class) { loaded = null; loadedKey = ""; }
        e.putInt("v", version(c) + 1).apply();
    }

    static void choose(Context c, String pkg) {
        changed(c, prefs(c).edit().putString("pack", pkg == null ? "" : pkg));
    }

    /** Copies an uploaded pack into private storage. Call off the main thread. */
    static boolean importFile(Context c, Uri uri) {
        try {
            File dir = new File(c.getFilesDir(), "iconpack");
            dir.mkdirs();
            File out = new File(dir, "pack.bin");
            try (InputStream in = c.getContentResolver().openInputStream(uri);
                 FileOutputStream fo = new FileOutputStream(out)) {
                if (in == null) return false;
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            }
            String name = "File";
            try (Cursor cur = c.getContentResolver().query(uri, null, null, null, null)) {
                if (cur != null && cur.moveToFirst()) {
                    int i = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (i >= 0) name = cur.getString(i).replaceAll("\\.(zip|apk)$", "");
                }
            }
            synchronized (IconPacks.class) { loaded = null; loadedKey = ""; }
            Pack test = load(c, "file");
            if (test == null || (test.byComponent.isEmpty() && test.byPackage.isEmpty() && test.backs.isEmpty())) {
                out.delete();
                synchronized (IconPacks.class) { loaded = null; loadedKey = ""; }
                return false;
            }
            changed(c, prefs(c).edit().putString("pack", "file").putString("label", name));
            return true;
        } catch (Throwable t) { return false; }
    }

    // ------------------------------------------------------------------ loading

    private static synchronized Pack load(Context c, String key) {
        if (key.equals(loadedKey) && loaded != null) return loaded;
        Pack p = null;
        try {
            p = "file".equals(key) ? loadFile(c) : loadInstalled(c, key);
        } catch (Throwable ignored) { }
        loaded = p;
        loadedKey = key;
        return p;
    }

    private static Pack loadInstalled(Context c, String pkg) throws Exception {
        Pack p = new Pack();
        p.res = c.getPackageManager().getResourcesForApplication(pkg);
        p.resPkg = pkg;
        parseRes(p);
        return p;
    }

    private static Pack loadFile(Context c) throws Exception {
        File f = new File(new File(c.getFilesDir(), "iconpack"), "pack.bin");
        if (!f.exists()) return null;
        Pack p = new Pack();
        ZipFile zf = new ZipFile(f);
        boolean apk = zf.getEntry("AndroidManifest.xml") != null;
        if (apk) {
            zf.close();
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
            if (pi == null || pi.applicationInfo == null) return null;
            ApplicationInfo ai = pi.applicationInfo;
            ai.sourceDir = f.getAbsolutePath();
            ai.publicSourceDir = f.getAbsolutePath();
            p.res = pm.getResourcesForApplication(ai);
            p.resPkg = ai.packageName;
            parseRes(p);
            return p;
        }
        p.zip = zf;
        ZipEntry filter = null;
        for (java.util.Enumeration<? extends ZipEntry> en = zf.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement();
            if (e.isDirectory()) continue;
            String n = e.getName().toLowerCase(Locale.ROOT);
            if (n.endsWith("appfilter.xml")) filter = e;
            else if (n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".jpg")) {
                String base = n.substring(n.lastIndexOf('/') + 1);
                base = base.substring(0, base.lastIndexOf('.'));
                if (!p.zipImages.containsKey(base)) p.zipImages.put(base, e);
            }
        }
        if (filter == null) return null;
        try (InputStream in = zf.getInputStream(filter)) {
            XmlPullParser xp = XmlPullParserFactory.newInstance().newPullParser();
            xp.setInput(in, null);
            parse(p, xp);
        }
        return p;
    }

    private static void parseRes(Pack p) throws Exception {
        int id = p.res.getIdentifier("appfilter", "xml", p.resPkg);
        if (id != 0) {
            parse(p, p.res.getXml(id));
            return;
        }
        try (InputStream in = p.res.getAssets().open("appfilter.xml")) {
            XmlPullParser xp = XmlPullParserFactory.newInstance().newPullParser();
            xp.setInput(in, null);
            parse(p, xp);
        }
    }

    private static void parse(Pack p, XmlPullParser xp) throws Exception {
        for (int ev = xp.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = xp.next()) {
            if (ev != XmlPullParser.START_TAG) continue;
            String tag = xp.getName();
            if ("item".equals(tag)) {
                String comp = xp.getAttributeValue(null, "component");
                String dr = xp.getAttributeValue(null, "drawable");
                if (comp == null || dr == null || dr.isEmpty()) continue;
                int a = comp.indexOf('{'), b = comp.indexOf('}');
                if (a < 0 || b < a) continue;
                String body = comp.substring(a + 1, b);
                int slash = body.indexOf('/');
                if (slash <= 0) continue;
                String pkg = body.substring(0, slash), cls = body.substring(slash + 1);
                if (cls.startsWith(".")) cls = pkg + cls;
                p.byComponent.put(pkg + "/" + cls, dr);
                if (!p.byPackage.containsKey(pkg)) p.byPackage.put(pkg, dr);
            } else if ("iconback".equals(tag)) {
                for (int i = 0; i < xp.getAttributeCount(); i++) {
                    if (xp.getAttributeName(i).startsWith("img")) p.backs.add(xp.getAttributeValue(i));
                }
            } else if ("iconmask".equals(tag)) {
                p.mask = xp.getAttributeValue(null, "img1");
            } else if ("iconupon".equals(tag)) {
                p.upon = xp.getAttributeValue(null, "img1");
            } else if ("scale".equals(tag)) {
                try { p.scale = Float.parseFloat(xp.getAttributeValue(null, "factor")); }
                catch (RuntimeException ignored) { }
            }
        }
    }

    // ------------------------------------------------------------------ drawing

    private static Bitmap image(Pack p, String name) {
        if (name == null || name.isEmpty()) return null;
        try {
            if (p.zip != null) {
                ZipEntry e = p.zipImages.get(name.toLowerCase(Locale.ROOT));
                if (e == null) return null;
                try (InputStream in = p.zip.getInputStream(e)) {
                    Bitmap raw = BitmapFactory.decodeStream(in);
                    return raw == null ? null : Bitmap.createScaledBitmap(raw, SIZE, SIZE, true);
                }
            }
            int id = p.res.getIdentifier(name, "drawable", p.resPkg);
            if (id == 0) id = p.res.getIdentifier(name, "mipmap", p.resPkg);
            if (id == 0) return null;
            Drawable d = p.res.getDrawable(id, null);
            if (d == null) return null;
            Bitmap bm = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bm);
            d.setBounds(0, 0, SIZE, SIZE);
            d.draw(cv);
            return bm;
        } catch (Throwable t) { return null; }
    }

    /** The themed icon for an app, or null to keep the app's own. {@code original} may be null. */
    static Bitmap apply(Context c, String pkg, String cls, Bitmap original) {
        String key = current(c);
        if (key.isEmpty()) return null;
        Pack p = load(c, key);
        if (p == null) return null;
        String name = p.byComponent.get(pkg + "/" + cls);
        if (name == null) name = p.byPackage.get(pkg);
        if (name != null) {
            Bitmap themed = image(p, name);
            if (themed != null) return themed;
        }
        if (original == null || p.backs.isEmpty()) return null;
        Bitmap back = image(p, p.backs.get(Math.abs(pkg.hashCode()) % p.backs.size()));
        if (back == null) return null;
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        cv.drawBitmap(back, 0, 0, paint);
        Bitmap layer = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas lc = new Canvas(layer);
        int s = Math.max(8, Math.round(SIZE * Math.min(1f, p.scale)));
        int o = (SIZE - s) / 2;
        lc.drawBitmap(Bitmap.createScaledBitmap(original, s, s, true), o, o, paint);
        Bitmap mask = image(p, p.mask);
        if (mask != null) {
            Paint mp = new Paint(Paint.ANTI_ALIAS_FLAG);
            mp.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            lc.drawBitmap(mask, 0, 0, mp);
        }
        cv.drawBitmap(layer, 0, 0, paint);
        Bitmap upon = image(p, p.upon);
        if (upon != null) cv.drawBitmap(upon, 0, 0, paint);
        return out;
    }
}
