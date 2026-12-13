package com.novaos.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Files: the app's own internal/external folders plus files the user explicitly chose with
 * Android's document picker. No broad storage permission is requested or needed.
 */
final class NovaFilesPane extends NovaToolPane {
    private static final String PREFS = "nova-files";
    private static final String KEY_PICKS = "picked";
    private static final int MAX_PICKS = 20;

    private final FrameLayout content;
    private final TextView path;
    private final TextView pick;
    private final List<Uri> picked = new ArrayList<>();

    private File base;
    private File current;
    private boolean showingPicks;

    NovaFilesPane(Context context) {
        super(context);
        loadPicks();

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(10));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = row();
        ImageView back = iconButton(R.drawable.ic_nav_back, "Back");
        header.addView(back, new LinearLayout.LayoutParams(dp(42), dp(42)));
        TextView title = text("Files", 16f, NovaTheme.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(8), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pick = action("Pick", true);
        pick.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
        pick.setMinHeight(0);
        pick.setPadding(dp(12), 0, dp(12), 0);
        header.addView(pick, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        root.addView(header);

        path = text("NOVA storage", 11.5f, NovaTheme.DIM);
        path.setPadding(dp(4), dp(7), dp(4), dp(4));
        path.setSingleLine(true);
        path.setEllipsize(TextUtils.TruncateAt.START);
        root.addView(path);

        content = new FrameLayout(context);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        back.setOnClickListener(v -> goBack());
        pick.setOnClickListener(v -> pickFile());
        showRoot();
    }

    private void showRoot() {
        base = null;
        current = null;
        showingPicks = false;
        loadPicks();
        path.setText("NOVA storage");
        content.removeAllViews();

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(4), 0, dp(16));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        page.addView(section("This app"));
        File internal = context.getFilesDir();
        addRootRow(page, R.drawable.ic_app_files, "App storage",
                dirSummary(internal), v -> openDirectory(internal, "App storage"));

        File external = context.getExternalFilesDir(null);
        addRootRow(page, R.drawable.ic_app_files, "App external storage",
                external == null ? "Unavailable on this device" : dirSummary(external),
                v -> {
                    if (external != null) openDirectory(external, "App external");
                    else toast("App external storage is unavailable");
                });

        page.addView(section("Shared storage"));
        addRootRow(page, R.drawable.ic_open, "Picked files",
                picked.isEmpty() ? "Nothing picked yet"
                        : picked.size() + (picked.size() == 1 ? " chosen file" : " chosen files"),
                v -> showPicks());
        addRootRow(page, R.drawable.ic_search, "Pick a file",
                "Uses Android's document picker; no broad storage access",
                v -> pickFile());

        TextView note = text("NOVA can read its own app folders without a permission. "
                + "Shared downloads, pictures and other apps' folders only appear here after you "
                + "pick them with Android's own file picker.", 11.5f, NovaTheme.DIM);
        note.setPadding(dp(4), dp(14), dp(4), 0);
        page.addView(note);
        stagger(page);
    }

    private void addRootRow(LinearLayout page, int iconRes, String label, String detail,
                            View.OnClickListener click) {
        LinearLayout row = row();
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(cell(18));
        row.setClickable(true);
        row.setFocusable(true);
        ImageView icon = icon(iconRes, 32, label);
        row.addView(icon);
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(12), 0, 0, 0);
        TextView title = text(label, 14f, NovaTheme.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        labels.addView(title);
        TextView description = text(detail, 11.5f, NovaTheme.DIM);
        description.setSingleLine(true);
        description.setEllipsize(TextUtils.TruncateAt.END);
        description.setPadding(0, dp(2), 0, 0);
        labels.addView(description);
        row.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView chevron = text("›", 22f, NovaTheme.DIM);
        row.addView(chevron);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        page.addView(row, lp);
        Motion.applyPressSoft(row);
        row.setOnClickListener(click);
    }

    private void openDirectory(File dir, String label) {
        if (dir == null) {
            toast("That folder is unavailable");
            return;
        }
        if (!dir.isDirectory()) {
            toast("That folder cannot be read");
            return;
        }
        base = dir;
        current = dir;
        showingPicks = false;
        path.setText(label);
        renderDirectory();
    }

    private void renderDirectory() {
        if (current == null) {
            showRoot();
            return;
        }
        content.removeAllViews();
        path.setText(labelFor(current));
        File[] found = current.listFiles();
        List<File> files = new ArrayList<>();
        if (found != null) Collections.addAll(files, found);
        Collections.sort(files, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(4), 0, dp(16));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (files.isEmpty()) {
            LinearLayout empty = card(20);
            empty.setGravity(Gravity.CENTER);
            TextView title = text("This folder is empty", 15f, NovaTheme.TEXT);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setGravity(Gravity.CENTER);
            empty.addView(title);
            TextView detail = text("Files you save in NOVA tools will appear here.",
                    12f, NovaTheme.DIM);
            detail.setGravity(Gravity.CENTER);
            detail.setPadding(0, dp(4), 0, 0);
            empty.addView(detail);
            page.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            for (int i = 0; i < files.size(); i++) {
                File file = files.get(i);
                addFileRow(page, file, i);
            }
        }
        Motion.revealRow(page, 0L);
    }

    private void addFileRow(LinearLayout page, File file, int index) {
        boolean directory = file.isDirectory();
        LinearLayout row = row();
        row.setPadding(dp(12), dp(9), dp(12), dp(9));
        row.setBackground(cell(16));
        row.setClickable(true);
        row.setFocusable(true);
        ImageView icon = icon(directory ? R.drawable.ic_app_files : R.drawable.ic_open,
                30, file.getName());
        row.addView(icon);
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(12), 0, 0, 0);
        TextView name = text(file.getName(), 13.5f, NovaTheme.TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        labels.addView(name);
        TextView detail = text(directory ? "Folder" : formatSize(file.length()),
                11f, NovaTheme.DIM);
        detail.setPadding(0, dp(2), 0, 0);
        labels.addView(detail);
        row.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(text(directory ? "›" : "Open", 12f, directory ? NovaTheme.DIM : NovaTheme.ACCENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        page.addView(row, lp);
        Motion.applyPressSoft(row);
        row.setOnClickListener(v -> {
            if (directory) {
                current = file;
                renderDirectory();
            } else {
                openFile(file);
            }
        });
        Motion.revealRow(row, Math.min(180L, index * 25L));
    }

    private void showPicks() {
        base = null;
        current = null;
        showingPicks = true;
        loadPicks();
        path.setText("Picked files");
        content.removeAllViews();

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, dp(4), 0, dp(16));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (picked.isEmpty()) {
            LinearLayout empty = card(20);
            empty.setGravity(Gravity.CENTER);
            TextView title = text("No picked files", 15f, NovaTheme.TEXT);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setGravity(Gravity.CENTER);
            empty.addView(title);
            TextView detail = text("Choose a file with Android's picker to add it here.",
                    12f, NovaTheme.DIM);
            detail.setGravity(Gravity.CENTER);
            detail.setPadding(0, dp(4), 0, 0);
            empty.addView(detail);
            page.addView(empty);
        } else {
            for (int i = 0; i < picked.size(); i++) {
                Uri uri = picked.get(i);
                LinearLayout row = row();
                row.setPadding(dp(12), dp(9), dp(12), dp(9));
                row.setBackground(cell(16));
                row.setClickable(true);
                row.setFocusable(true);
                ImageView icon = icon(R.drawable.ic_open, 30, "Picked file");
                row.addView(icon);
                LinearLayout labels = new LinearLayout(context);
                labels.setOrientation(LinearLayout.VERTICAL);
                labels.setPadding(dp(12), 0, 0, 0);
                TextView name = text(displayName(uri), 13.5f, NovaTheme.TEXT);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                labels.addView(name);
                TextView detail = text(sizeOf(uri), 11f, NovaTheme.DIM);
                detail.setPadding(0, dp(2), 0, 0);
                labels.addView(detail);
                row.addView(labels, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(text("Open", 12f, NovaTheme.ACCENT));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = dp(6);
                page.addView(row, lp);
                Motion.applyPressSoft(row);
                row.setOnClickListener(v -> openUri(uri));
                row.setOnLongClickListener(v -> {
                    removePick(uri);
                    return true;
                });
                Motion.revealRow(row, Math.min(180L, i * 25L));
            }
            TextView note = text("Long-press a picked file to remove it from this list. "
                    + "NOVA does not copy or upload the file.", 11f, NovaTheme.DIM);
            note.setPadding(dp(4), dp(10), dp(4), 0);
            page.addView(note);
        }
        stagger(page);
    }

    private void openFile(File file) {
        Uri uri = NovaFileProvider.uriFor(context, file);
        if (uri == null) {
            toast("NOVA can only open files in its own folders");
            return;
        }
        openUri(uri);
    }

    private void openUri(Uri uri) {
        Intent view = new Intent(Intent.ACTION_VIEW);
        view.setDataAndType(uri, mimeOf(uri));
        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(Intent.createChooser(view, "Open with"));
        } catch (ActivityNotFoundException ex) {
            toast("No app can open that file");
        } catch (SecurityException ex) {
            toast("That file can no longer be read");
        }
    }

    private void pickFile() {
        if (!(context instanceof Activity)) {
            toast("The file picker needs the NOVA window");
            return;
        }
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            ((Activity) context).startActivityForResult(pick, NovaWorkspace.REQUEST_PICK_FILE);
        } catch (ActivityNotFoundException ex) {
            toast("No file picker is available");
        }
    }

    void onPicked(Uri uri) {
        if (uri == null) return;
        rememberPick(context, uri);
        loadPicks();
        showPicks();
        toast("File added to Picked files");
    }

    static void rememberPick(Context context, Uri uri) {
        if (context == null || uri == null) return;
        try {
            context.getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) { }
        List<Uri> current = readPicks(context);
        current.remove(uri);
        current.add(0, uri);
        while (current.size() > MAX_PICKS) current.remove(current.size() - 1);
        savePicks(context, current);
    }

    private void removePick(Uri uri) {
        List<Uri> current = readPicks(context);
        current.remove(uri);
        savePicks(context, current);
        loadPicks();
        showPicks();
        toast("Removed from Picked files");
    }

    private void loadPicks() {
        picked.clear();
        picked.addAll(readPicks(context));
    }

    private static List<Uri> readPicks(Context context) {
        List<Uri> result = new ArrayList<>();
        String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_PICKS, "");
        if (raw == null || raw.isEmpty()) return result;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i, "");
                if (!value.isEmpty()) {
                    Uri uri = Uri.parse(value);
                    if (uri != null) result.add(uri);
                }
            }
        } catch (Exception ignored) { }
        return result;
    }

    private static void savePicks(Context context, List<Uri> uris) {
        JSONArray array = new JSONArray();
        for (Uri uri : uris) array.put(uri.toString());
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_PICKS, array.toString()).apply();
    }

    private String displayName(Uri uri) {
        String name = null;
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) name = cursor.getString(column);
            }
        } catch (RuntimeException ignored) { }
        if (name != null && !name.isEmpty()) return name;
        String last = uri.getLastPathSegment();
        return last == null || last.isEmpty() ? "Picked file" : last;
    }

    private String sizeOf(Uri uri) {
        long size = -1;
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (column >= 0 && !cursor.isNull(column)) size = cursor.getLong(column);
            }
        } catch (RuntimeException ignored) { }
        return size >= 0 ? formatSize(size) : "Shared file";
    }

    private String mimeOf(Uri uri) {
        String mime = context.getContentResolver().getType(uri);
        return mime == null ? "application/octet-stream" : mime;
    }

    private void goBack() {
        if (showingPicks) {
            showRoot();
            return;
        }
        if (current == null || base == null || current.equals(base)) {
            showRoot();
            return;
        }
        File parent = current.getParentFile();
        if (parent == null || !parent.getPath().startsWith(base.getPath())) {
            showRoot();
            return;
        }
        current = parent;
        renderDirectory();
    }

    private String labelFor(File dir) {
        if (base == null || dir.equals(base)) {
            return dir.equals(context.getFilesDir()) ? "App storage" : "App external storage";
        }
        String basePath = base.getPath();
        String pathValue = dir.getPath();
        if (pathValue.startsWith(basePath)) {
            String rel = pathValue.substring(basePath.length());
            if (rel.startsWith(File.separator)) rel = rel.substring(1);
            String root = base.equals(context.getFilesDir()) ? "App storage" : "App external";
            return rel.isEmpty() ? root : root + " / " + rel;
        }
        return dir.getName();
    }

    private String dirSummary(File dir) {
        if (dir == null || !dir.isDirectory()) return "Unavailable";
        File[] files = dir.listFiles();
        int count = files == null ? 0 : files.length;
        return count == 0 ? "Empty folder" : count + (count == 1 ? " item" : " items");
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double value = bytes;
        String[] units = {"KB", "MB", "GB"};
        for (String unit : units) {
            value /= 1024d;
            if (value < 1024d) return String.format(Locale.US, "%.1f %s", value, unit);
        }
        return String.format(Locale.US, "%.1f TB", value / 1024d);
    }
}
