package com.novaos.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.MimeTypeMap;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Archive manager (ZArchiver-style): browse storage, open zip/jar/apk/tar/tar.gz/gz,
 * extract all or selected entries, compress, copy, move, rename, delete, share.
 * Springy transitions on solid surfaces.
 */
final class NovaArchivePane extends NovaToolPane {
    static final int REQUEST_PERM = 7401;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static final class Row {
        String name;
        String key;          // absolute path, or inner path inside an archive
        boolean dir;
        long size;
        long time;
        File file;           // null for archive entries
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final FrameLayout stage;
    private final TextView title;
    private final LinearLayout crumbs;
    private final HorizontalScrollView crumbScroll;
    private final LinearLayout actionBar;
    private final TextView status;
    private final ListView list;
    private final ImageView upBtn;
    private final ImageView newFolder;
    private final List<Row> rows = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private final BaseAdapter adapter;

    private File dir;
    private File archive;               // non-null while inside an archive
    private String inner = "";          // path within archive, "" or "a/b/"
    private List<String> archiveNames = new ArrayList<>();
    private List<long[]> archiveMeta = new ArrayList<>(); // size, time
    private boolean selecting;
    private List<File> clipboard = new ArrayList<>();
    private boolean clipMove;
    private boolean busy;

    NovaArchivePane(Context context) {
        super(context);
        setBackgroundColor(NovaTheme.BG);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = row();
        header.setPadding(dp(10), dp(32), dp(12), dp(4));
        upBtn = iconButton(R.drawable.ic_nav_back, "Up");
        header.addView(upBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        title = text("Archive", 22f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        title.setSingleLine(true);
        title.setPadding(dp(10), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        newFolder = iconButton(R.drawable.ic_add, "New folder");
        header.addView(newFolder, new LinearLayout.LayoutParams(dp(40), dp(40)));
        root.addView(header);

        crumbScroll = new HorizontalScrollView(context);
        crumbScroll.setHorizontalScrollBarEnabled(false);
        crumbs = row();
        crumbs.setPadding(dp(12), dp(2), dp(12), dp(8));
        crumbScroll.addView(crumbs);
        root.addView(crumbScroll);

        stage = new FrameLayout(context);
        root.addView(stage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        list = new ListView(context);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(dp(10), dp(2), dp(10), dp(12));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int i) { return rows.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup p) {
                Item it = v instanceof Item ? (Item) v : new Item(NovaArchivePane.this.context);
                it.bind(rows.get(i));
                return it;
            }
        };
        list.setAdapter(adapter);
        stage.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        status = text("", 13f, NovaTheme.ACCENT);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(12), dp(8), dp(12), dp(8));
        status.setVisibility(View.GONE);
        root.addView(status);

        actionBar = row();
        actionBar.setPadding(dp(10), dp(8), dp(10), dp(12));
        actionBar.setBackgroundColor(0xFF101216);
        actionBar.setVisibility(View.GONE);
        root.addView(actionBar);

        upBtn.setOnClickListener(v -> { if (!onBack()) ((Activity) context).finish(); });
        title.setOnClickListener(v -> showPlaces());
        newFolder.setOnClickListener(v -> askNewFolder());
        if (hasAccess()) open(Environment.getExternalStorageDirectory());
        else showAccess();
    }

    // ------------------------------------------------------------- access

    private boolean hasAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void showAccess() {
        stage.removeAllViews();
        TextView allow = action("Allow access", true);
        allow.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    context.startActivity(new Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + context.getPackageName())));
                } catch (RuntimeException e) {
                    context.startActivity(new Intent(
                            Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                }
            } else {
                ((Activity) context).requestPermissions(new String[]{
                        android.Manifest.permission.READ_EXTERNAL_STORAGE,
                        android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_PERM);
            }
        });
        stage.addView(allow, new FrameLayout.LayoutParams(dp(180),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refreshAccess();
    }

    void refreshAccess() {
        if (dir == null && hasAccess()) {
            stage.removeAllViews();
            stage.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            open(Environment.getExternalStorageDirectory());
            springIn(list, 0L);
        }
    }

    // ------------------------------------------------------------- places

    private FrameLayout placesLayer;

    private void addPlace(List<Object[]> out, String label, int icon, File f) {
        if (f != null && f.isDirectory()) out.add(new Object[]{label, icon, f});
    }

    /** Spring-open sheet of major locations: Storage, Downloads, Camera, Pictures... */
    private void showPlaces() {
        if (placesLayer != null) { hidePlaces(); return; }
        File root = Environment.getExternalStorageDirectory();
        List<Object[]> places = new ArrayList<>();
        addPlace(places, "Storage", R.drawable.ic_app_archive, root);
        addPlace(places, "Downloads", R.drawable.ic_download,
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS));
        addPlace(places, "Camera", R.drawable.ic_capture, new File(root, "DCIM/Camera"));
        addPlace(places, "DCIM", R.drawable.ic_app_albums,
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM));
        addPlace(places, "Pictures", R.drawable.ic_app_albums,
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES));
        addPlace(places, "Screenshots", R.drawable.ic_capture, new File(root, "Pictures/Screenshots"));
        addPlace(places, "Movies", R.drawable.ic_play,
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES));
        addPlace(places, "Music", R.drawable.ic_note,
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC));
        addPlace(places, "Documents", R.drawable.ic_file,
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS));
        addPlace(places, "Recordings", R.drawable.ic_record, new File(root, "Movies/NOVA"));
        addPlace(places, "Android", R.drawable.ic_tools, new File(root, "Android"));
        placesLayer = new FrameLayout(context);
        placesLayer.setBackgroundColor(0x99000000);
        placesLayer.setOnClickListener(v -> hidePlaces());
        LinearLayout sheet = new LinearLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(12), dp(12), dp(12), dp(12));
        sheet.setBackground(NovaTheme.pill(context, 26, 0xFF1B1C20, 0));
        sheet.setClickable(true);
        LinearLayout rowL = null;
        for (int i = 0; i < places.size(); i++) {
            if (i % 3 == 0) {
                rowL = row();
                sheet.addView(rowL, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            final Object[] pl = places.get(i);
            LinearLayout tile = new LinearLayout(context);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(dp(4), dp(12), dp(4), dp(10));
            tile.setBackground(NovaTheme.pill(context, 18, 0xFF24262C, 0));
            ImageView ic = new ImageView(context);
            ic.setImageResource((Integer) pl[1]);
            ic.setColorFilter(NovaTheme.ACCENT);
            tile.addView(ic, new LinearLayout.LayoutParams(dp(26), dp(26)));
            TextView lb = text((String) pl[0], 12f, NovaTheme.TEXT);
            lb.setTypeface(NovaType.strong());
            lb.setSingleLine(true);
            lb.setPadding(0, dp(6), 0, 0);
            tile.addView(lb);
            Motion.applyPress(tile);
            tile.setOnClickListener(v -> {
                hidePlaces();
                open((File) pl[2]);
                transition(1);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            rowL.addView(tile, lp);
        }
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP);
        sp.setMargins(dp(12), dp(4), dp(12), 0);
        placesLayer.addView(sheet, sp);
        stage.addView(placesLayer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        if (!Motion.isPowerSaver()) {
            sheet.setPivotX(dp(60));
            sheet.setPivotY(0f);
            sheet.setScaleX(0.82f);
            sheet.setScaleY(0.5f);
            sheet.animate().scaleX(1f).scaleY(1f).setDuration(520L)
                    .setInterpolator(new SpringInterpolator(0.55f, 520L)).start();
        }
    }

    private void hidePlaces() {
        final FrameLayout layer = placesLayer;
        if (layer == null) return;
        placesLayer = null;
        View sheet = layer.getChildAt(0);
        if (Motion.isPowerSaver() || sheet == null) { stage.removeView(layer); return; }
        sheet.animate().scaleX(0.9f).scaleY(0.6f).setDuration(180L)
                .withEndAction(() -> stage.removeView(layer)).start();
    }

    // --------------------------------------------------------- navigation

    private void open(File d) {
        archive = null;
        inner = "";
        dir = d;
        endSelect(false);
        File[] kids = d.listFiles();
        rows.clear();
        if (kids != null) {
            for (File f : kids) {
                Row r = new Row();
                r.name = f.getName();
                r.key = f.getAbsolutePath();
                r.dir = f.isDirectory();
                r.size = f.length();
                r.time = f.lastModified();
                r.file = f;
                rows.add(r);
            }
        }
        sortRows();
        updateChrome();
        transition(1);
    }

    private void openArchive(File f) {
        busy = true;
        showStatus("Opening…");
        IO.execute(() -> {
            final List<String> names = new ArrayList<>();
            final List<long[]> meta = new ArrayList<>();
            String err = null;
            try {
                readArchive(f, names, meta);
            } catch (Throwable t) {
                err = "Unsupported archive";
            }
            final String fErr = err;
            main.post(() -> {
                busy = false;
                if (fErr != null) { showStatus(fErr); return; }
                hideStatus();
                archive = f;
                archiveNames = names;
                archiveMeta = meta;
                inner = "";
                endSelect(false);
                listInner();
                transition(1);
            });
        });
    }

    private void listInner() {
        rows.clear();
        Set<String> seenDirs = new TreeSet<>();
        for (int i = 0; i < archiveNames.size(); i++) {
            String n = archiveNames.get(i);
            if (!n.startsWith(inner) || n.equals(inner)) continue;
            String rest = n.substring(inner.length());
            int slash = rest.indexOf('/');
            if (slash >= 0) {
                String d = rest.substring(0, slash);
                if (seenDirs.add(d)) {
                    Row r = new Row();
                    r.name = d;
                    r.key = inner + d + "/";
                    r.dir = true;
                    rows.add(r);
                }
            } else {
                Row r = new Row();
                r.name = rest;
                r.key = n;
                r.size = archiveMeta.get(i)[0];
                r.time = archiveMeta.get(i)[1];
                rows.add(r);
            }
        }
        sortRows();
        updateChrome();
    }

    @Override boolean onBack() {
        if (placesLayer != null) { hidePlaces(); return true; }
        if (busy) return true;
        if (selecting) { endSelect(true); return true; }
        if (archive != null) {
            if (!inner.isEmpty()) {
                String t = inner.substring(0, inner.length() - 1);
                int i = t.lastIndexOf('/');
                inner = i < 0 ? "" : t.substring(0, i + 1);
                listInner();
                transition(-1);
            } else {
                File f = archive.getParentFile();
                open(f != null ? f : Environment.getExternalStorageDirectory());
                transition(-1);
            }
            return true;
        }
        File root = Environment.getExternalStorageDirectory();
        if (dir != null && !dir.equals(root) && dir.getParentFile() != null) {
            open(dir.getParentFile());
            transition(-1);
            return true;
        }
        return false;
    }

    /** Spring slide of the list: forward comes from the right, back from the left. */
    private void transition(int direction) {
        if (Motion.isPowerSaver()) return;
        list.animate().cancel();
        list.setTranslationX(direction * dp(46));
        list.animate().translationX(0f).setDuration(520L)
                .setInterpolator(new SpringInterpolator(0.55f, 520L)).start();
    }

    private void sortRows() {
        Collections.sort(rows, new Comparator<Row>() {
            @Override public int compare(Row a, Row b) {
                if (a.dir != b.dir) return a.dir ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        adapter.notifyDataSetChanged();
    }

    private void updateChrome() {
        String t;
        if (archive != null) t = archive.getName();
        else t = dir == null ? "Archive" : dir.equals(Environment.getExternalStorageDirectory())
                ? "Storage" : dir.getName();
        title.setText(t);
        crumbs.removeAllViews();
        List<String> parts = new ArrayList<>();
        List<File> targets = new ArrayList<>();
        File root = Environment.getExternalStorageDirectory();
        File base = archive != null ? archive.getParentFile() : dir;
        List<File> chain = new ArrayList<>();
        for (File f = base; f != null; f = f.getParentFile()) {
            chain.add(0, f);
            if (f.equals(root)) break;
        }
        for (File f : chain) {
            parts.add(f.equals(root) ? "Storage" : f.getName());
            targets.add(f);
        }
        for (int i = 0; i < parts.size(); i++) {
            final File target = targets.get(i);
            final boolean isRoot = target.equals(root);
            addCrumb(isRoot ? "Storage  ▾" : parts.get(i), () -> {
                if (isRoot) showPlaces(); else { open(target); transition(-1); }
            }, false);
        }
        if (archive != null) {
            addCrumb(archive.getName(), () -> {
                inner = ""; listInner(); transition(-1);
            }, false);
            String acc = "";
            for (String seg : inner.split("/")) {
                if (seg.isEmpty()) continue;
                acc += seg + "/";
                final String to = acc;
                addCrumb(seg, () -> { inner = to; listInner(); transition(-1); }, false);
            }
        }
        newFolder.setVisibility(archive == null ? View.VISIBLE : View.GONE);
        crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
        buildActions();
    }

    private void addCrumb(String label, Runnable go, boolean strong) {
        TextView c = text(label, 12.5f, NovaTheme.TEXT);
        c.setTypeface(NovaType.strong());
        c.setPadding(dp(12), dp(6), dp(12), dp(6));
        c.setBackground(NovaTheme.pill(context, 14, 0xFF14161A, 0));
        Motion.applyPressSoft(c);
        c.setOnClickListener(v -> go.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        crumbs.addView(c, lp);
    }

    // -------------------------------------------------------------- rows

    private final class Item extends LinearLayout {
        final ImageView ic;
        final TextView name, meta;
        Row row;

        Item(Context c) {
            super(c);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(12), dp(9), dp(12), dp(9));
            ic = new ImageView(c);
            ic.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            addView(ic, new LayoutParams(dp(30), dp(30)));
            LinearLayout col = new LinearLayout(c);
            col.setOrientation(VERTICAL);
            col.setPadding(dp(12), 0, 0, 0);
            name = text("", 15f, NovaTheme.TEXT);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            meta = text("", 11.5f, NovaTheme.DIM);
            col.addView(name);
            col.addView(meta);
            addView(col, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            setClickable(true);
            Motion.applyPress(this);
        }

        void bind(Row r) {
            row = r;
            name.setText(r.name);
            boolean arc = !r.dir && isArchive(r.name);
            ic.setImageResource(r.dir ? R.drawable.ic_folder : arc ? R.drawable.ic_zipfile
                    : R.drawable.ic_file);
            ic.setColorFilter(r.dir || arc ? NovaTheme.ACCENT : NovaTheme.DIM);
            meta.setText(r.dir ? (r.time > 0 ? date(r.time) : "")
                    : size(r.size) + (r.time > 0 ? "  ·  " + date(r.time) : ""));
            boolean on = selected.contains(r.key);
            setBackground(on ? accentWash(16) : null);
            setOnClickListener(v -> tap(r));
            setOnLongClickListener(v -> {
                if (!selecting) { selecting = true; buildActions(); }
                toggle(r);
                return true;
            });
        }
    }

    private void tap(Row r) {
        if (busy) return;
        if (selecting) { toggle(r); return; }
        if (archive != null) {
            if (r.dir) { inner = r.key; listInner(); transition(1); }
            else extract(Collections.singletonList(r.key), defaultOut(), true);
            return;
        }
        if (r.dir) { open(r.file); return; }
        if (isArchive(r.name)) { openArchive(r.file); return; }
        openFile(r.file);
    }

    private void toggle(Row r) {
        if (!selected.remove(r.key)) selected.add(r.key);
        if (selected.isEmpty()) { endSelect(true); return; }
        adapter.notifyDataSetChanged();
        buildActions();
    }

    private void endSelect(boolean redraw) {
        selecting = false;
        selected.clear();
        if (redraw) { adapter.notifyDataSetChanged(); buildActions(); }
    }

    private void openFile(File f) {
        try {
            try {
                java.lang.reflect.Method m = android.os.StrictMode.class
                        .getMethod("disableDeathOnFileUriExposure");
                m.invoke(null);
            } catch (Throwable ignored) { }
            String ext = MimeTypeMap.getFileExtensionFromUrl(f.getName());
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                    ext == null ? "" : ext.toLowerCase(Locale.US));
            Intent i = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.fromFile(f), mime == null ? "*/*" : mime)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } catch (RuntimeException e) {
            showStatus("No app for this file");
        }
    }

    // ----------------------------------------------------------- actions

    private void buildActions() {
        actionBar.removeAllViews();
        boolean show = false;
        if (selecting) {
            show = true;
            if (archive != null) {
                addAct("Extract", () -> extract(new ArrayList<>(selected), defaultOut(), false));
                addAct("Extract to…", this::askExtractDir);
            } else {
                addAct("Compress", this::compressSelected);
                addAct("Copy", () -> setClip(false));
                addAct("Move", () -> setClip(true));
                addAct("Delete", this::deleteSelected);
                if (selected.size() == 1) addAct("Rename", this::renameSelected);
            }
            addAct("All", this::selectAll);
        } else if (archive != null) {
            show = true;
            addAct("Extract all", () -> extract(null, defaultOut(), false));
            addAct("Extract to…", this::askExtractDir);
        } else if (!clipboard.isEmpty()) {
            show = true;
            addAct("Paste (" + clipboard.size() + ")", this::paste);
            addAct("Clear", () -> { clipboard.clear(); buildActions(); });
        }
        actionBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && !Motion.isPowerSaver()) {
            actionBar.setTranslationY(dp(60));
            actionBar.animate().translationY(0f).setDuration(460L)
                    .setInterpolator(new SpringInterpolator(0.55f, 460L)).start();
        }
    }

    private void addAct(String label, Runnable r) {
        TextView t = deskButton(label, false);
        t.setTextSize(12.5f);
        t.setOnClickListener(v -> { if (!busy) r.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lp.rightMargin = dp(6);
        actionBar.addView(t, lp);
    }

    private void selectAll() {
        for (Row r : rows) selected.add(r.key);
        adapter.notifyDataSetChanged();
    }

    private List<File> selectedFiles() {
        List<File> l = new ArrayList<>();
        for (Row r : rows) if (selected.contains(r.key) && r.file != null) l.add(r.file);
        return l;
    }

    private void setClip(boolean move) {
        clipboard = selectedFiles();
        clipMove = move;
        endSelect(true);
    }

    private void paste() {
        final List<File> src = new ArrayList<>(clipboard);
        final boolean move = clipMove;
        final File to = dir;
        clipboard.clear();
        buildActions();
        work("Working…", () -> {
            for (File f : src) {
                File dest = unique(new File(to, f.getName()));
                if (move && f.renameTo(dest)) continue;
                copyTree(f, dest);
                if (move) deleteTree(f);
            }
        }, () -> open(to));
    }

    private void deleteSelected() {
        final List<File> files = selectedFiles();
        new AlertDialog.Builder(context).setTitle("Delete " + files.size() + "?")
                .setPositiveButton("Delete", (d, w) -> work("Deleting…", () -> {
                    for (File f : files) deleteTree(f);
                }, () -> open(dir)))
                .setNegativeButton("Cancel", null).show();
    }

    private void renameSelected() {
        final List<File> files = selectedFiles();
        if (files.isEmpty()) return;
        final File f = files.get(0);
        final EditText e = new EditText(context);
        e.setText(f.getName());
        new AlertDialog.Builder(context).setTitle("Rename").setView(e)
                .setPositiveButton("OK", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (!n.isEmpty() && !n.contains("/")) {
                        f.renameTo(new File(f.getParentFile(), n));
                        open(dir);
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void askNewFolder() {
        if (dir == null || archive != null) return;
        final EditText e = new EditText(context);
        e.setHint("Folder name");
        new AlertDialog.Builder(context).setTitle("New folder").setView(e)
                .setPositiveButton("Create", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (!n.isEmpty() && !n.contains("/")) {
                        new File(dir, n).mkdirs();
                        open(dir);
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void compressSelected() {
        final List<File> files = selectedFiles();
        if (files.isEmpty()) return;
        final File out = unique(new File(dir, files.size() == 1
                ? stripExt(files.get(0).getName()) + ".zip" : "Archive.zip"));
        final File to = dir;
        work("Compressing…", () -> zip(files, out), () -> open(to));
    }

    private File defaultOut() {
        File parent = archive != null ? archive.getParentFile() : dir;
        return unique(new File(parent, stripExt(archive != null ? archive.getName() : "extracted")));
    }

    private void askExtractDir() {
        final EditText e = new EditText(context);
        File base = archive.getParentFile();
        e.setText(new File(base, stripExt(archive.getName())).getAbsolutePath());
        new AlertDialog.Builder(context).setTitle("Extract to").setView(e)
                .setPositiveButton("Extract", (d, w) -> extract(
                        selecting ? new ArrayList<>(selected) : null,
                        new File(e.getText().toString().trim()), false))
                .setNegativeButton("Cancel", null).show();
    }

    private void extract(final List<String> only, final File out, final boolean openAfter) {
        final File arc = archive;
        final String base = inner;
        work("Extracting…", () -> doExtract(arc, only, out), () -> {
            if (openAfter && only != null && only.size() == 1) {
                openFile(new File(out, only.get(0)));
            }
            endSelect(true);
        });
    }

    // ------------------------------------------------------------ worker

    private void work(String label, final Task task, final Runnable done) {
        busy = true;
        showStatus(label);
        IO.execute(() -> {
            String err = null;
            try { task.run(); } catch (Throwable t) { err = "Failed"; }
            final String fErr = err;
            main.post(() -> {
                busy = false;
                if (fErr != null) showStatus(fErr); else hideStatus();
                if (done != null) done.run();
            });
        });
    }

    private interface Task { void run() throws Exception; }

    private void showStatus(String s) {
        status.setText(s);
        status.setVisibility(View.VISIBLE);
    }

    private void hideStatus() {
        status.setVisibility(View.GONE);
    }

    // ------------------------------------------------------- file helpers

    private static File unique(File f) {
        if (!f.exists()) return f;
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        String stem = dot > 0 ? n.substring(0, dot) : n, ext = dot > 0 ? n.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            File c = new File(f.getParentFile(), stem + " (" + i + ")" + ext);
            if (!c.exists()) return c;
        }
        return f;
    }

    private static void copyTree(File src, File dest) throws IOException {
        if (src.isDirectory()) {
            dest.mkdirs();
            File[] kids = src.listFiles();
            if (kids != null) for (File k : kids) copyTree(k, new File(dest, k.getName()));
        } else {
            try (InputStream in = new FileInputStream(src);
                 OutputStream out = new FileOutputStream(dest)) {
                pipe(in, out);
            }
        }
    }

    private static void deleteTree(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        f.delete();
    }

    private static void pipe(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static void zip(List<File> files, File out) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            for (File f : files) zipAdd(z, f, f.getName());
        }
    }

    private static void zipAdd(ZipOutputStream z, File f, String path) throws IOException {
        if (f.isDirectory()) {
            z.putNextEntry(new ZipEntry(path + "/"));
            z.closeEntry();
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) zipAdd(z, k, path + "/" + k.getName());
        } else {
            ZipEntry e = new ZipEntry(path);
            e.setTime(f.lastModified());
            z.putNextEntry(e);
            try (InputStream in = new FileInputStream(f)) { pipe(in, z); }
            z.closeEntry();
        }
    }

    // ------------------------------------------------------ archive formats

    private static boolean isArchive(String n) {
        String l = n.toLowerCase(Locale.US);
        return l.endsWith(".zip") || l.endsWith(".jar") || l.endsWith(".apk") || l.endsWith(".tar")
                || l.endsWith(".tar.gz") || l.endsWith(".tgz") || l.endsWith(".gz");
    }

    private static boolean isZip(String n) {
        String l = n.toLowerCase(Locale.US);
        return l.endsWith(".zip") || l.endsWith(".jar") || l.endsWith(".apk");
    }

    private static boolean isTar(String n) {
        String l = n.toLowerCase(Locale.US);
        return l.endsWith(".tar") || l.endsWith(".tar.gz") || l.endsWith(".tgz");
    }

    private static String stripExt(String n) {
        String l = n.toLowerCase(Locale.US);
        for (String e : new String[]{".tar.gz", ".tgz", ".zip", ".jar", ".apk", ".tar", ".gz"}) {
            if (l.endsWith(e)) return n.substring(0, n.length() - e.length());
        }
        int d = n.lastIndexOf('.');
        return d > 0 ? n.substring(0, d) : n;
    }

    private static void readArchive(File f, List<String> names, List<long[]> meta) throws IOException {
        String n = f.getName();
        if (isZip(n)) {
            try (ZipFile z = new ZipFile(f)) {
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    names.add(e.getName());
                    meta.add(new long[]{Math.max(0, e.getSize()), e.getTime()});
                }
            }
        } else if (isTar(n)) {
            try (InputStream in = tarStream(f)) { walkTar(in, names, meta, null, null); }
        } else {
            names.add(stripExt(n));
            meta.add(new long[]{f.length(), f.lastModified()});
        }
    }

    private static InputStream tarStream(File f) throws IOException {
        InputStream in = new BufferedInputStream(new FileInputStream(f), 64 * 1024);
        String l = f.getName().toLowerCase(Locale.US);
        return l.endsWith(".tar") ? in : new GZIPInputStream(in);
    }

    private static void doExtract(File arc, List<String> only, File out) throws Exception {
        out.mkdirs();
        String canonical = out.getCanonicalPath() + File.separator;
        String n = arc.getName();
        if (isZip(n)) {
            try (ZipFile z = new ZipFile(arc)) {
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (!wanted(e.getName(), only)) continue;
                    File dest = new File(out, e.getName());
                    if (!dest.getCanonicalPath().startsWith(canonical)) continue;
                    if (e.isDirectory()) { dest.mkdirs(); continue; }
                    dest.getParentFile().mkdirs();
                    try (InputStream in = z.getInputStream(e);
                         OutputStream os = new FileOutputStream(dest)) { pipe(in, os); }
                    if (e.getTime() > 0) dest.setLastModified(e.getTime());
                }
            }
        } else if (isTar(n)) {
            try (InputStream in = tarStream(arc)) { walkTar(in, null, null, only, out); }
        } else {
            File dest = new File(out, stripExt(n));
            try (InputStream in = new GZIPInputStream(new FileInputStream(arc));
                 OutputStream os = new FileOutputStream(dest)) { pipe(in, os); }
        }
    }

    private static boolean wanted(String name, List<String> only) {
        if (only == null) return true;
        for (String o : only) {
            if (name.equals(o) || (o.endsWith("/") && name.startsWith(o))) return true;
        }
        return false;
    }

    /** Minimal tar reader: lists entries, or extracts when out != null. */
    private static void walkTar(InputStream in, List<String> names, List<long[]> meta,
                                List<String> only, File out) throws IOException {
        byte[] h = new byte[512];
        String longName = null;
        String canonical = out != null ? out.getCanonicalPath() + File.separator : null;
        while (readFully(in, h) == 512) {
            boolean zero = true;
            for (byte b : h) if (b != 0) { zero = false; break; }
            if (zero) break;
            String name = cstr(h, 0, 100);
            String prefix = cstr(h, 345, 155);
            if (!prefix.isEmpty()) name = prefix + "/" + name;
            long size = octal(h, 124, 12);
            long time = octal(h, 136, 12) * 1000L;
            char type = (char) h[156];
            if (type == 'L') {
                byte[] data = new byte[(int) size];
                readFully(in, data);
                skip(in, pad(size));
                longName = cstr(data, 0, data.length);
                continue;
            }
            if (longName != null) { name = longName; longName = null; }
            boolean isDir = type == '5' || name.endsWith("/");
            if (isDir && !name.endsWith("/")) name += "/";
            if (names != null) {
                names.add(name);
                meta.add(new long[]{size, time});
                skip(in, size + pad(size));
            } else if (isDir || type == '0' || type == 0) {
                File dest = new File(out, name);
                boolean ok = wanted(name, only) && dest.getCanonicalPath().startsWith(canonical);
                if (ok && isDir) dest.mkdirs();
                if (ok && !isDir) {
                    dest.getParentFile().mkdirs();
                    try (OutputStream os = new FileOutputStream(dest)) { copyN(in, os, size); }
                    if (time > 0) dest.setLastModified(time);
                    skip(in, pad(size));
                } else {
                    skip(in, size + pad(size));
                }
            } else {
                skip(in, size + pad(size));
            }
        }
    }

    private static long pad(long size) { return (512 - size % 512) % 512; }

    private static int readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }

    private static void skip(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s <= 0) { if (in.read() < 0) return; s = 1; }
            n -= s;
        }
    }

    private static void copyN(InputStream in, OutputStream out, long n) throws IOException {
        byte[] buf = new byte[64 * 1024];
        while (n > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, n));
            if (r < 0) break;
            out.write(buf, 0, r);
            n -= r;
        }
    }

    private static String cstr(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && end < b.length && b[end] != 0) end++;
        return new String(b, off, end - off, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static long octal(byte[] b, int off, int len) {
        long v = 0;
        for (int i = off; i < off + len; i++) {
            int c = b[i];
            if (c >= '0' && c <= '7') v = v * 8 + (c - '0');
            else if (v > 0 || c == 0 || c == ' ') { if (c == 0 || c == ' ') { if (v > 0) break; } }
        }
        return v;
    }

    // ---------------------------------------------------------- formatting

    private static String size(long b) {
        if (b < 1024) return b + " B";
        double v = b / 1024.0;
        if (v < 1024) return String.format(Locale.US, "%.0f KB", v);
        v /= 1024;
        if (v < 1024) return String.format(Locale.US, "%.1f MB", v);
        return String.format(Locale.US, "%.2f GB", v / 1024);
    }

    private static String date(long t) {
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(t));
    }
}
