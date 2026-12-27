package com.novaos.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.widget.EditText;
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
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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

    static final int REQUEST_TREE = 7202;
    private static final String KEY_TREE = "tree_uri";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private final FrameLayout content;
    private final TextView path;
    private final TextView pick;
    private final List<Uri> picked = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());

    private Uri treeUri;
    private String treeRootLabel;
    private boolean showingTree;
    private final List<String> treeIds = new ArrayList<>();
    private final List<String> treeNames = new ArrayList<>();
    private int treeGen;
    private boolean pickingDest;
    private TreeEntry pendingEntry;
    private boolean pendingMove;

    private static final class TreeEntry {
        String docId;
        String name;
        String mime;
        String parentId;
        long size;
        boolean dir;
        Uri uri;
    }

    private File base;
    private File current;
    private boolean showingPicks;

    NovaFilesPane(Context context) {
        super(context);
        loadPicks();
        loadTree();

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(10));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = row();
        ImageView back = iconButton(R.drawable.ic_nav_back, "Back");
        header.addView(back, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView title = text("Files", 14f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        title.setPadding(dp(8), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pick = deskButton("Pick", true);
        header.addView(pick, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        root.addView(header);
        root.addView(divider());

        path = text("NOVA storage", 11.5f, NovaTheme.DIM);
        path.setPadding(dp(4), dp(7), dp(4), dp(4));
        path.setSingleLine(true);
        path.setEllipsize(TextUtils.TruncateAt.START);
        root.addView(path);

        content = new FrameLayout(context);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        back.setOnClickListener(v -> goBack());
        pick.setOnClickListener(v -> {
            if (pickingDest) finishDestPick();
            else if (showingTree) createFolder();
            else pickFile();
        });
        showRoot();
    }

    private void showRoot() {
        base = null;
        current = null;
        showingPicks = false;
        showingTree = false;
        pickingDest = false;
        pendingEntry = null;
        pick.setText("Pick");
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
        springIn(scroll, 0L);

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

        page.addView(section("Device storage"));
        if (treeUri == null) {
            addRootRow(page, R.drawable.ic_app_files, "Grant device storage",
                    "Browse the whole sdcard with Android\u2019s picker", v -> grantTree());
        } else {
            addRootRow(page, R.drawable.ic_app_files, "Device storage",
                    treeRootName(), v -> openTreeRoot());
        }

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
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setBackground(cell(12));
        row.setClickable(true);
        row.setFocusable(true);
        ImageView icon = icon(iconRes, 32, label);
        row.addView(icon);
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(12), 0, 0, 0);
        TextView title = text(label, 14f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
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
            title.setTypeface(NovaType.strong());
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
        row.setPadding(dp(10), dp(7), dp(10), dp(7));
        row.setBackground(cell(12));
        row.setClickable(true);
        row.setFocusable(true);
        ImageView icon = icon(directory ? R.drawable.ic_app_files : R.drawable.ic_open,
                30, file.getName());
        row.addView(icon);
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(12), 0, 0, 0);
        TextView name = text(file.getName(), 13.5f, NovaTheme.TEXT);
        name.setTypeface(NovaType.strong());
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
        showingTree = false;
        pickingDest = false;
        pick.setText("Pick");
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
            title.setTypeface(NovaType.strong());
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
                name.setTypeface(NovaType.strong());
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
        if (showingTree) {
            if (pickingDest) {
                pickingDest = false;
                pendingEntry = null;
                renderTree();
                return;
            }
            if (treeIds.size() > 1) {
                treeIds.remove(treeIds.size() - 1);
                treeNames.remove(treeNames.size() - 1);
                renderTree();
            } else {
                showRoot();
            }
            return;
        }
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
    // ---- whole-device storage via a one-time SAF tree grant ----

    private void loadTree() {
        try {
            String saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_TREE, null);
            treeUri = saved == null || saved.isEmpty() ? null : Uri.parse(saved);
        } catch (RuntimeException ignored) {
            treeUri = null;
        }
        treeRootLabel = null;
    }

    static void rememberTree(Context context, Uri uri) {
        if (context == null || uri == null) return;
        try {
            context.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (RuntimeException ignored) { }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_TREE, uri.toString()).apply();
    }

    void onTreePicked(Uri uri) {
        rememberTree(context, uri);
        treeUri = uri;
        treeRootLabel = null;
        openTreeRoot();
    }

    private void grantTree() {
        if (!(context instanceof Activity)) {
            toast("Open Files from the NOVA window to grant storage");
            return;
        }
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            ((Activity) context).startActivityForResult(pick, REQUEST_TREE);
        } catch (ActivityNotFoundException ex) {
            toast("No folder picker is available");
        }
    }

    private String treeRootName() {
        if (treeRootLabel != null) return treeRootLabel;
        String name = "Device storage";
        if (treeUri != null) {
            try {
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri, DocumentsContract.getTreeDocumentId(treeUri));
                try (Cursor c = context.getContentResolver().query(doc,
                        new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                        null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int col = c.getColumnIndex(
                                DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                        if (col >= 0 && c.getString(col) != null) name = c.getString(col);
                    }
                }
            } catch (RuntimeException ignored) { }
        }
        treeRootLabel = name;
        return name;
    }

    private Uri treeDocUri(String docId) {
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
    }

    private String currentTreeId() {
        return treeIds.get(treeIds.size() - 1);
    }

    private void openTreeRoot() {
        if (treeUri == null) {
            grantTree();
            return;
        }
        showingTree = true;
        showingPicks = false;
        pickingDest = false;
        pendingEntry = null;
        treeIds.clear();
        treeNames.clear();
        treeIds.add(DocumentsContract.getTreeDocumentId(treeUri));
        treeNames.add(treeRootName());
        renderTree();
    }

    private void renderTree() {
        if (treeUri == null || treeIds.isEmpty()) {
            showRoot();
            return;
        }
        showingTree = true;
        showingPicks = false;
        pick.setText(pickingDest ? (pendingMove ? "Move here" : "Copy here") : "New folder");
        StringBuilder label = new StringBuilder();
        if (pickingDest) label.append(pendingMove ? "Move to: " : "Copy to: ");
        for (int i = 0; i < treeNames.size(); i++) {
            if (i > 0) label.append(" / ");
            label.append(treeNames.get(i));
        }
        path.setText(label.toString());
        content.removeAllViews();
        TextView loading = text("Loading\u2026", 12f, NovaTheme.DIM);
        loading.setGravity(Gravity.CENTER);
        content.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final int gen = ++treeGen;
        final String docId = currentTreeId();
        IO.execute(() -> {
            List<TreeEntry> entries = null;
            try {
                entries = queryChildren(docId);
            } catch (RuntimeException ignored) { }
            final List<TreeEntry> result = entries;
            main.post(() -> {
                if (gen == treeGen && showingTree) buildTreeRows(result);
            });
        });
    }

    private List<TreeEntry> queryChildren(String docId) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
        List<TreeEntry> out = new ArrayList<>();
        try (Cursor c = context.getContentResolver().query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE}, null, null, null)) {
            if (c == null) return out;
            int iId = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
            int iName = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
            int iMime = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);
            int iSize = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE);
            while (c.moveToNext()) {
                TreeEntry e = new TreeEntry();
                e.docId = iId >= 0 ? c.getString(iId) : null;
                if (e.docId == null) continue;
                e.name = iName >= 0 ? c.getString(iName) : null;
                if (e.name == null || e.name.isEmpty()) e.name = e.docId;
                e.mime = iMime >= 0 ? c.getString(iMime) : null;
                e.size = iSize >= 0 && !c.isNull(iSize) ? c.getLong(iSize) : -1;
                e.dir = DocumentsContract.Document.MIME_TYPE_DIR.equals(e.mime);
                e.parentId = docId;
                e.uri = treeDocUri(e.docId);
                out.add(e);
            }
        }
        Collections.sort(out, (a, b) -> {
            if (a.dir != b.dir) return a.dir ? -1 : 1;
            return a.name.compareToIgnoreCase(b.name);
        });
        return out;
    }

    private void buildTreeRows(List<TreeEntry> entries) {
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

        if (entries == null) {
            page.addView(hintCard("Could not read this folder. "
                    + "The grant may have been revoked in Android Settings."));
            return;
        }
        if (entries.isEmpty()) {
            page.addView(hintCard("This folder is empty"));
            return;
        }
        for (int i = 0; i < entries.size(); i++) {
            TreeEntry entry = entries.get(i);
            LinearLayout row = row();
            row.setPadding(dp(10), dp(7), dp(10), dp(7));
            row.setBackground(cell(12));
            row.setClickable(true);
            row.setFocusable(true);
            row.addView(icon(entry.dir ? R.drawable.ic_app_files : R.drawable.ic_open,
                    30, entry.name));
            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(12), 0, 0, 0);
            TextView name = text(entry.name, 13.5f, NovaTheme.TEXT);
            name.setTypeface(NovaType.strong());
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            labels.addView(name);
            TextView detail = text(entry.dir ? "Folder"
                    : entry.size >= 0 ? formatSize(entry.size) : "File",
                    11f, NovaTheme.DIM);
            detail.setPadding(0, dp(2), 0, 0);
            labels.addView(detail);
            row.addView(labels, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(text(entry.dir ? "\u203a" : "Open", 12f,
                    entry.dir ? NovaTheme.DIM : NovaTheme.ACCENT));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            page.addView(row, lp);
            Motion.applyPressSoft(row);
            row.setOnClickListener(v -> {
                if (entry.dir) {
                    treeIds.add(entry.docId);
                    treeNames.add(entry.name);
                    renderTree();
                } else if (!pickingDest) {
                    openUri(entry.uri);
                }
            });
            row.setOnLongClickListener(v -> {
                if (!pickingDest) showTreeActions(entry);
                return true;
            });
            Motion.revealRow(row, Math.min(160L, i * 20L));
        }
    }

    private LinearLayout hintCard(String message) {
        LinearLayout card = card(14);
        card.setGravity(Gravity.CENTER);
        TextView view = text(message, 12.5f, NovaTheme.DIM);
        view.setGravity(Gravity.CENTER);
        card.addView(view);
        return card;
    }

    private void showTreeActions(TreeEntry entry) {
        List<String> labels = new ArrayList<>();
        labels.add(entry.dir ? "Open folder" : "Open");
        labels.add("Rename");
        labels.add("Copy to\u2026");
        labels.add("Move to\u2026");
        labels.add("Delete");
        new AlertDialog.Builder(context)
                .setTitle(entry.name)
                .setItems(labels.toArray(new CharSequence[0]), (dialog, which) -> {
                    String action = labels.get(which);
                    if (action.startsWith("Open")) {
                        if (entry.dir) {
                            treeIds.add(entry.docId);
                            treeNames.add(entry.name);
                            renderTree();
                        } else {
                            openUri(entry.uri);
                        }
                    } else if (action.equals("Rename")) {
                        renameEntry(entry);
                    } else if (action.equals("Copy to\u2026")) {
                        startDestPick(entry, false);
                    } else if (action.equals("Move to\u2026")) {
                        startDestPick(entry, true);
                    } else if (action.equals("Delete")) {
                        confirmDelete(entry);
                    }
                })
                .show();
    }

    private void startDestPick(TreeEntry entry, boolean move) {
        pendingEntry = entry;
        pendingMove = move;
        pickingDest = true;
        renderTree();
    }

    private void finishDestPick() {
        TreeEntry src = pendingEntry;
        boolean move = pendingMove;
        pickingDest = false;
        pendingEntry = null;
        if (src == null || treeUri == null) {
            renderTree();
            return;
        }
        final String destId = currentTreeId();
        if (destId.equals(src.parentId)) {
            toast("Already in this folder");
            renderTree();
            return;
        }
        IO.execute(() -> {
            boolean ok = copyEntryRecursive(src, destId, move);
            main.post(() -> {
                toast(ok ? (move ? "Moved " : "Copied ") + src.name
                        : "Could not " + (move ? "move " : "copy ") + src.name);
                renderTree();
            });
        });
    }

    private boolean copyEntryRecursive(TreeEntry src, String destParentId, boolean move) {
        try {
            Uri created = DocumentsContract.createDocument(
                    context.getContentResolver(), treeDocUri(destParentId),
                    src.mime == null ? "application/octet-stream" : src.mime, src.name);
            if (created == null) return false;
            if (src.dir) {
                String createdId = DocumentsContract.getDocumentId(created);
                for (TreeEntry child : queryChildren(src.docId)) {
                    if (!copyEntryRecursive(child, createdId, move)) return false;
                }
            } else {
                try (InputStream in = context.getContentResolver().openInputStream(src.uri);
                     OutputStream out = context.getContentResolver().openOutputStream(created)) {
                    if (in == null || out == null) return false;
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = in.read(buffer)) >= 0) out.write(buffer, 0, read);
                }
            }
            if (move) deleteRecursiveQuiet(src);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void deleteRecursiveQuiet(TreeEntry entry) {
        try {
            if (entry.dir) {
                for (TreeEntry child : queryChildren(entry.docId)) {
                    deleteRecursiveQuiet(child);
                }
            }
            DocumentsContract.deleteDocument(context.getContentResolver(), entry.uri);
        } catch (Exception ignored) { }
    }

    private void confirmDelete(TreeEntry entry) {
        new AlertDialog.Builder(context)
                .setTitle("Delete " + entry.name + "?")
                .setMessage(entry.dir
                        ? "This deletes the folder and everything inside it. This cannot be undone."
                        : "This cannot be undone.")
                .setPositiveButton("Delete", (dialog, which) -> {
                    IO.execute(() -> {
                        deleteRecursiveQuiet(entry);
                        main.post(() -> {
                            toast("Deleted " + entry.name);
                            renderTree();
                        });
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void renameEntry(TreeEntry entry) {
        EditText input = new EditText(context);
        input.setSingleLine(true);
        input.setText(entry.name);
        input.setSelection(input.getText().length());
        LinearLayout wrap = new LinearLayout(context);
        wrap.setPadding(dp(16), dp(8), dp(16), dp(4));
        wrap.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(context)
                .setTitle("Rename")
                .setView(wrap)
                .setPositiveButton("Rename", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty() || name.equals(entry.name)) return;
                    IO.execute(() -> {
                        boolean ok = false;
                        try {
                            DocumentsContract.renameDocument(
                                    context.getContentResolver(), entry.uri, name);
                            ok = true;
                        } catch (Exception ignored) {
                            try {
                                ContentValues values = new ContentValues();
                                values.put(DocumentsContract.Document.COLUMN_DISPLAY_NAME, name);
                                ok = context.getContentResolver().update(
                                        entry.uri, values, null, null) > 0;
                            } catch (RuntimeException ignored2) { }
                        }
                        final boolean renamed = ok;
                        main.post(() -> {
                            toast(renamed ? "Renamed to " + name
                                    : "Could not rename " + entry.name);
                            renderTree();
                        });
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void createFolder() {
        if (!showingTree || treeUri == null) return;
        EditText input = new EditText(context);
        input.setSingleLine(true);
        input.setHint("Folder name");
        LinearLayout wrap = new LinearLayout(context);
        wrap.setPadding(dp(16), dp(8), dp(16), dp(4));
        wrap.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(context)
                .setTitle("New folder")
                .setView(wrap)
                .setPositiveButton("Create", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) return;
                    final String parentId = currentTreeId();
                    IO.execute(() -> {
                        Uri created = null;
                        try {
                            created = DocumentsContract.createDocument(
                                    context.getContentResolver(), treeDocUri(parentId),
                                    DocumentsContract.Document.MIME_TYPE_DIR, name);
                        } catch (Exception ignored) { }
                        final boolean ok = created != null;
                        main.post(() -> {
                            toast(ok ? "Created " + name : "Could not create folder");
                            renderTree();
                        });
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

}
