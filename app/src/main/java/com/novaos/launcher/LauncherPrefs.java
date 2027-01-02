package com.novaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Compact, private persistence for the launcher layout and its small set of options. */
final class LauncherPrefs {
    private static final String PREFS = "nova_home";
    private static final String HOME = "layout_v1";
    private static final String DOCK = "dock_v1";
    private static final int MAX_ITEMS = 120;
    private static final int MAX_DOCK = 5;

    static final class Settings {
        int columns = 4;
        int rows = 5;
        int iconSize = 46;
        boolean showLabels = false;
        boolean showDock = true;
        boolean locked;
        boolean drawerSearch = true;
    }

    private LauncherPrefs() { }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** One-time move to the Smart Launcher look: no names, bigger icons. User can change both after. */
    private static void migrateLook(Context context) {
        SharedPreferences p = prefs(context);
        if (p.getBoolean("smart_look_v1", false)) return;
        p.edit().putBoolean("smart_look_v1", true).putBoolean("show_labels", false)
                .putInt("icon_size", 56).apply();
    }

    static Settings settings(Context context) {
        migrateLook(context);
        SharedPreferences p = prefs(context);
        Settings s = new Settings();
        int grid = p.getInt("grid", 0);
        if (grid == 1) { s.columns = 5; s.rows = 5; }
        else if (grid == 2) { s.columns = 5; s.rows = 6; }
        s.iconSize = Math.max(34, Math.min(64, p.getInt("icon_size", 56)));
        if (context.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            // Tablet-style landscape: wide, short grid with smaller icons.
            s.columns = 7; s.rows = 3;
            s.iconSize = Math.min(s.iconSize, 38);
        }
        s.showLabels = p.getBoolean("show_labels", false);
        s.showDock = p.getBoolean("show_dock", true);
        s.locked = p.getBoolean("locked", false);
        s.drawerSearch = p.getBoolean("drawer_search", true);
        return s;
    }

    /** Drawer swipe distance as a percentage of the screen height (smaller = shorter swipe). */
    static int swipeOpen(Context c) { return Math.max(12, Math.min(70, prefs(c).getInt("swipe_open", 30))); }
    static int swipeClose(Context c) { return Math.max(12, Math.min(70, prefs(c).getInt("swipe_close", 30))); }
    /** 0 = A vertical list with letter rail, 1 = B horizontal pages without letters. */
    static int drawerLayout(Context c) { return prefs(c).getInt("drawer_layout", 0) == 1 ? 1 : 0; }
    static void setInt(Context c, String key, int value) { prefs(c).edit().putInt(key, value).apply(); }

    static void setGrid(Context context, int grid) {
        int selected = Math.max(0, Math.min(2, grid));
        prefs(context).edit().putInt("grid", selected).apply();
        List<LauncherItem> items = homeItems(context);
        Collections.sort(items, Comparator.comparingInt((LauncherItem item) -> item.page)
                .thenComparingInt(item -> item.cell));
        int capacity = settings(context).columns * settings(context).rows;
        for (int i = 0; i < items.size(); i++) {
            items.get(i).page = Math.min(11, i / capacity);
            items.get(i).cell = i % capacity;
        }
        saveHome(context, items);
    }

    static void setIconSize(Context context, int size) {
        prefs(context).edit().putInt("icon_size", Math.max(34, Math.min(60, size))).apply();
    }

    static void setBoolean(Context context, String key, boolean value) {
        prefs(context).edit().putBoolean(key, value).apply();
    }

    static List<LauncherItem> homeItems(Context context) {
        return readItems(prefs(context).getString(HOME, ""), false);
    }

    static List<LauncherItem> dockItems(Context context) {
        return readItems(prefs(context).getString(DOCK, ""), true);
    }

    private static List<LauncherItem> readItems(String raw, boolean dock) {
        ArrayList<LauncherItem> result = new ArrayList<>();
        if (TextUtils.isEmpty(raw)) return result;
        try {
            JSONArray array = new JSONArray(raw);
            int limit = dock ? MAX_DOCK : MAX_ITEMS;
            for (int i = 0; i < array.length() && result.size() < limit; i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) continue;
                LauncherItem item = new LauncherItem();
                item.type = o.optString("t", LauncherItem.APP);
                item.packageName = o.optString("p", "");
                item.className = o.optString("c", "");
                item.label = o.optString("n", "");
                item.intentUri = o.optString("u", "");
                item.iconFile = o.optString("i", "");
                item.page = Math.max(0, Math.min(11, o.optInt("pg", 0)));
                item.cell = Math.max(0, o.optInt("c2", i));
                if (LauncherItem.SHORTCUT.equals(item.type)) {
                    if (!TextUtils.isEmpty(item.intentUri)) result.add(item);
                } else if (!TextUtils.isEmpty(item.packageName)
                        && !TextUtils.isEmpty(item.className)) {
                    result.add(item);
                }
            }
        } catch (JSONException ignored) { }
        return result;
    }

    static int layoutVersion(Context context) {
        return prefs(context).getInt("layout_version", 0);
    }

    static void saveHome(Context context, List<LauncherItem> items) {
        SharedPreferences p = prefs(context);
        p.edit().putString(HOME, writeItems(items, MAX_ITEMS))
                .putInt("layout_version", p.getInt("layout_version", 0) + 1).apply();
    }

    static void saveDock(Context context, List<LauncherItem> items) {
        SharedPreferences p = prefs(context);
        p.edit().putString(DOCK, writeItems(items, MAX_DOCK))
                .putInt("layout_version", p.getInt("layout_version", 0) + 1).apply();
    }

    private static String writeItems(List<LauncherItem> items, int limit) {
        JSONArray array = new JSONArray();
        if (items != null) {
            int count = Math.min(limit, items.size());
            for (int i = 0; i < count; i++) {
                LauncherItem item = items.get(i);
                JSONObject o = new JSONObject();
                try {
                    o.put("t", item.type);
                    o.put("p", item.packageName);
                    o.put("c", item.className);
                    o.put("n", item.label);
                    o.put("u", item.intentUri);
                    o.put("i", item.iconFile);
                    o.put("pg", item.page);
                    o.put("c2", item.cell);
                    array.put(o);
                } catch (JSONException ignored) { }
            }
        }
        return array.toString();
    }

    static void resetLayout(Context context) {
        SharedPreferences p = prefs(context);
        p.edit().remove(HOME).remove(DOCK)
                .putInt("layout_version", p.getInt("layout_version", 0) + 1).apply();
    }

    static void removePackage(Context context, String packageName) {
        if (TextUtils.isEmpty(packageName)) return;
        List<LauncherItem> home = homeItems(context);
        List<LauncherItem> dock = dockItems(context);
        boolean changed = home.removeIf(item -> LauncherItem.APP.equals(item.type)
                && packageName.equals(item.packageName));
        boolean dockChanged = dock.removeIf(item -> LauncherItem.APP.equals(item.type)
                && packageName.equals(item.packageName));
        if (changed) saveHome(context, home);
        if (dockChanged) saveDock(context, dock);
    }

    static boolean addHome(Context context, LauncherItem incoming, int page, int cell) {
        List<LauncherItem> items = homeItems(context);
        for (LauncherItem existing : items) {
            if (existing.key().equals(incoming.key())) return false;
        }
        if (items.size() >= MAX_ITEMS) return false;
        Settings current = settings(context);
        int capacity = current.columns * current.rows;
        int requestedPage = Math.max(0, Math.min(11, page));
        int requestedCell = Math.max(0, Math.min(capacity - 1, cell));
        for (int offset = 0; offset < 12; offset++) {
            int candidatePage = (requestedPage + offset) % 12;
            boolean[] used = new boolean[capacity];
            for (LauncherItem item : items) {
                if (item.page == candidatePage && item.cell >= 0 && item.cell < capacity) {
                    used[item.cell] = true;
                }
            }
            for (int step = 0; step < capacity; step++) {
                int candidateCell = candidatePage == requestedPage
                        ? (requestedCell + step) % capacity : step;
                if (used[candidateCell]) continue;
                LauncherItem placed = new LauncherItem(incoming);
                placed.page = candidatePage;
                placed.cell = candidateCell;
                items.add(placed);
                saveHome(context, items);
                return true;
            }
        }
        return false;
    }

    static void moveHome(Context context, String itemKey, int page, int cell) {
        List<LauncherItem> items = homeItems(context);
        LauncherItem moving = null;
        for (LauncherItem item : items) if (item.key().equals(itemKey)) { moving = item; break; }
        if (moving == null) return;
        int capacity = settings(context).columns * settings(context).rows;
        int targetPage = Math.max(0, Math.min(11, page));
        int targetCell = Math.max(0, Math.min(capacity - 1, cell));
        for (LauncherItem item : items) {
            if (item != moving && item.page == targetPage && item.cell == targetCell) {
                int oldPage = moving.page;
                int oldCell = moving.cell;
                item.page = oldPage;
                item.cell = oldCell;
                break;
            }
        }
        moving.page = targetPage;
        moving.cell = targetCell;
        saveHome(context, items);
    }

    static void removeHome(Context context, String itemKey) {
        List<LauncherItem> items = homeItems(context);
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).key().equals(itemKey)) items.remove(i);
        }
        saveHome(context, items);
    }

    static void addDock(Context context, LauncherItem incoming) {
        List<LauncherItem> items = dockItems(context);
        for (LauncherItem item : items) if (item.key().equals(incoming.key())) return;
        if (items.size() >= MAX_DOCK) return;
        LauncherItem copy = new LauncherItem(incoming);
        copy.page = 0;
        copy.cell = items.size();
        items.add(copy);
        saveDock(context, items);
    }

    static void moveDock(Context context, String key, int target) {
        List<LauncherItem> items = dockItems(context);
        int from = -1;
        for (int i = 0; i < items.size(); i++) if (items.get(i).key().equals(key)) { from = i; break; }
        if (from < 0) return;
        LauncherItem item = items.remove(from);
        int pos = Math.max(0, Math.min(items.size(), target));
        items.add(pos, item);
        for (int i = 0; i < items.size(); i++) items.get(i).cell = i;
        saveDock(context, items);
    }

    static void removeDock(Context context, String key) {
        List<LauncherItem> items = dockItems(context);
        for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).key().equals(key)) items.remove(i);
        for (int i = 0; i < items.size(); i++) items.get(i).cell = i;
        saveDock(context, items);
    }
}
