package com.novaos.launcher;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Albums: the phone's photos and videos from MediaStore. Photos tab (newest first),
 * Albums tab (folders), a spring-driven full screen viewer with pinch/double-tap zoom and
 * swipe paging, multi-select with share and delete. Solid surfaces, spring motion.
 */
final class NovaAlbumsPane extends NovaToolPane {
    static final int REQUEST_PERMISSION = 7301;
    static final int REQUEST_DELETE = 7302;

    private static final class Media {
        long id;
        Uri uri;
        boolean video;
        long taken;
        long duration;
        long bucketId;
        String bucket;
        String name;
    }

    private static final class Album {
        long id;
        String name;
        final List<Media> items = new ArrayList<>();
    }

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final ExecutorService THUMBS = Executors.newFixedThreadPool(3);
    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>(28 * 1024 * 1024) {
                @Override protected int sizeOf(String k, Bitmap v) { return v.getByteCount(); }
            };

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Media> all = new ArrayList<>();
    private final List<Album> albums = new ArrayList<>();
    private final Set<Long> selected = new HashSet<>();

    private final FrameLayout stage;
    private final TextView title;
    private final LinearLayout tabs;
    private final TextView tabPhotos, tabAlbums;
    private final View indicator;
    private final LinearLayout selectBar;
    private final TextView selectCount;
    private FrameLayout viewer;
    private Album openAlbum;
    private List<Media> shown = new ArrayList<>();
    private int tab;
    private boolean selecting;
    private boolean loaded;
    private Runnable pendingDelete;

    NovaAlbumsPane(Context context) {
        super(context);
        setBackgroundColor(NovaTheme.BG);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = row();
        header.setPadding(dp(16), dp(34), dp(12), dp(6));
        title = text("Albums", 26f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        selectBar = row();
        selectBar.setVisibility(View.GONE);
        selectCount = text("", 14f, NovaTheme.ACCENT);
        selectCount.setPadding(0, 0, dp(10), 0);
        selectBar.addView(selectCount);
        ImageView share = iconButton(R.drawable.ic_share, "Share");
        ImageView del = iconButton(R.drawable.ic_delete, "Delete");
        ImageView done = iconButton(R.drawable.ic_win_close, "Cancel");
        selectBar.addView(share, bar());
        selectBar.addView(del, bar());
        selectBar.addView(done, bar());
        header.addView(selectBar);
        root.addView(header);

        tabs = row();
        tabs.setPadding(dp(16), dp(4), dp(16), dp(8));
        FrameLayout seg = new FrameLayout(context);
        seg.setBackground(NovaTheme.pill(context, 18, 0xFF14161A, 0));
        indicator = new View(context);
        indicator.setBackground(accent(15));
        seg.addView(indicator, new FrameLayout.LayoutParams(dp(92), dp(30),
                Gravity.CENTER_VERTICAL | Gravity.START));
        LinearLayout segRow = row();
        tabPhotos = tabLabel("Photos");
        tabAlbums = tabLabel("Albums");
        segRow.addView(tabPhotos, new LinearLayout.LayoutParams(dp(92), dp(30)));
        segRow.addView(tabAlbums, new LinearLayout.LayoutParams(dp(92), dp(30)));
        seg.addView(segRow, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabs.addView(seg);
        root.addView(tabs);

        stage = new FrameLayout(context);
        root.addView(stage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        tabPhotos.setOnClickListener(v -> selectTab(0));
        tabAlbums.setOnClickListener(v -> selectTab(1));
        done.setOnClickListener(v -> endSelect());
        share.setOnClickListener(v -> shareSelected());
        del.setOnClickListener(v -> deleteSelected());
        selectTab(0);
        ensureLoaded();
    }

    private LinearLayout.LayoutParams bar() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
        lp.leftMargin = dp(6);
        return lp;
    }

    private TextView tabLabel(String s) {
        TextView t = text(s, 13f, NovaTheme.TEXT);
        t.setTypeface(NovaType.strong());
        t.setGravity(Gravity.CENTER);
        return t;
    }

    // ------------------------------------------------------------ loading

    private boolean hasPermission() {
        return context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void ensureLoaded() {
        if (!hasPermission()) {
            showPermission();
            if (context instanceof Activity) {
                ((Activity) context).requestPermissions(
                        new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQUEST_PERMISSION);
            }
            return;
        }
        IO.execute(() -> {
            final List<Media> list = query();
            main.post(() -> {
                all.clear();
                all.addAll(list);
                buildAlbums();
                loaded = true;
                render();
            });
        });
    }

    void onPermission(boolean granted) {
        if (granted) ensureLoaded();
        else showPermission();
    }

    private void showPermission() {
        stage.removeAllViews();
        TextView allow = action("Allow access", true);
        allow.setOnClickListener(v -> ensureLoaded());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(180),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        stage.addView(allow, lp);
        springPop(allow);
    }

    private List<Media> query() {
        List<Media> out = new ArrayList<>();
        ContentResolver cr = context.getContentResolver();
        Uri files = MediaStore.Files.getContentUri("external");
        String sel = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (1,3)";
        String[] withDur = {"_id", "media_type", "date_added", "datetaken", "bucket_id",
                "bucket_display_name", "_display_name", "duration"};
        String[] noDur = {"_id", "media_type", "date_added", "datetaken", "bucket_id",
                "bucket_display_name", "_display_name"};
        Cursor c = null;
        boolean dur = true;
        try {
            c = cr.query(files, withDur, sel, null, "date_added DESC");
        } catch (RuntimeException e) {
            dur = false;
        }
        if (c == null) {
            try { c = cr.query(files, noDur, sel, null, "date_added DESC"); }
            catch (RuntimeException e) { return out; }
            dur = false;
        }
        if (c == null) return out;
        try {
            while (c.moveToNext() && out.size() < 5000) {
                Media m = new Media();
                m.id = c.getLong(0);
                m.video = c.getInt(1) == 3;
                long added = c.getLong(2) * 1000L;
                long taken = c.getLong(3);
                m.taken = taken > 0 ? taken : added;
                m.bucketId = c.getLong(4);
                m.bucket = c.getString(5) == null ? "Other" : c.getString(5);
                m.name = c.getString(6);
                if (dur) m.duration = c.getLong(7);
                m.uri = ContentUris.withAppendedId(m.video
                        ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, m.id);
                out.add(m);
            }
        } finally {
            c.close();
        }
        return out;
    }

    private void buildAlbums() {
        albums.clear();
        Map<Long, Album> map = new LinkedHashMap<>();
        for (Media m : all) {
            Album a = map.get(m.bucketId);
            if (a == null) {
                a = new Album();
                a.id = m.bucketId;
                a.name = m.bucket;
                map.put(m.bucketId, a);
            }
            a.items.add(m);
        }
        albums.addAll(map.values());
    }

    // ----------------------------------------------------------- tabs/grids

    private void selectTab(int t) {
        openAlbum = null;
        boolean first = indicator.getTag() == null;
        tab = t;
        indicator.setTag("set");
        float to = t == 0 ? 0f : dp(92);
        indicator.animate().cancel();
        if (first || Motion.isPowerSaver()) indicator.setTranslationX(to);
        else indicator.animate().translationX(to).setDuration(480L)
                .setInterpolator(new SpringInterpolator(0.5f, 480L)).start();
        tabPhotos.setTextColor(t == 0 ? NovaTheme.BG : NovaTheme.TEXT);
        tabAlbums.setTextColor(t == 1 ? NovaTheme.BG : NovaTheme.TEXT);
        title.setText("Albums");
        endSelectQuiet();
        if (loaded) render();
    }

    private void render() {
        stage.removeAllViews();
        if (!hasPermission()) { showPermission(); return; }
        if (tab == 1 && openAlbum == null) {
            tabs.setVisibility(View.VISIBLE);
            stage.addView(albumGrid(), match());
        } else {
            shown = openAlbum != null ? openAlbum.items : all;
            tabs.setVisibility(openAlbum != null ? View.GONE : View.VISIBLE);
            title.setText(openAlbum != null ? openAlbum.name : "Albums");
            stage.addView(photoGrid(), match());
        }
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private GridView baseGrid(int cols, int gapDp) {
        GridView g = new GridView(context);
        g.setNumColumns(cols);
        g.setHorizontalSpacing(dp(gapDp));
        g.setVerticalSpacing(dp(gapDp));
        g.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        g.setVerticalScrollBarEnabled(false);
        g.setSelector(android.R.color.transparent);
        g.setClipToPadding(false);
        g.setOverScrollMode(View.OVER_SCROLL_NEVER);
        return g;
    }

    private GridView photoGrid() {
        GridView g = baseGrid(3, 2);
        g.setPadding(dp(2), 0, dp(2), dp(20));
        final List<Media> data = shown;
        g.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return data.size(); }
            @Override public Object getItem(int i) { return data.get(i); }
            @Override public long getItemId(int i) { return data.get(i).id; }
            @Override public View getView(int i, View v, ViewGroup p) {
                Tile t = v instanceof Tile ? (Tile) v : new Tile(context);
                t.bind(data.get(i), i);
                return t;
            }
        });
        return g;
    }

    private GridView albumGrid() {
        GridView g = baseGrid(2, 12);
        g.setPadding(dp(16), dp(4), dp(16), dp(20));
        g.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return albums.size(); }
            @Override public Object getItem(int i) { return albums.get(i); }
            @Override public long getItemId(int i) { return albums.get(i).id; }
            @Override public View getView(int i, View v, ViewGroup p) {
                AlbumCard c = v instanceof AlbumCard ? (AlbumCard) v : new AlbumCard(context);
                c.bind(albums.get(i));
                return c;
            }
        });
        return g;
    }

    // ------------------------------------------------------------- tiles

    private class Square extends FrameLayout {
        Square(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            super.onMeasure(w, w);
            int s = MeasureSpec.getSize(w);
            setMeasuredDimension(s, s);
        }
    }

    private final class Tile extends Square {
        final ImageView img;
        final TextView badge;
        final View check;
        Media media;
        String key = "";

        Tile(Context c) {
            super(c);
            setBackgroundColor(0xFF14161A);
            img = new ImageView(c);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(img, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            badge = text("", 11f, 0xFFFFFFFF);
            badge.setTypeface(NovaType.strong());
            badge.setPadding(dp(6), dp(2), dp(6), dp(2));
            badge.setBackground(NovaTheme.pill(c, 8, 0xCC000000, 0));
            LayoutParams bl = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
            bl.setMargins(0, 0, dp(5), dp(5));
            addView(badge, bl);
            check = new View(c);
            addView(check, new LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.END));
            ((LayoutParams) check.getLayoutParams()).setMargins(0, dp(6), dp(6), 0);
            check.setVisibility(View.GONE);
            setClickable(true);
            Motion.applyPress(this);
        }

        void bind(Media m, int index) {
            media = m;
            final String k = "t" + m.id;
            boolean same = k.equals(key);
            key = k;
            badge.setVisibility(m.video ? View.VISIBLE : View.GONE);
            if (m.video) badge.setText(duration(m.duration));
            Bitmap b = CACHE.get(k);
            if (b != null) {
                img.setImageBitmap(b);
            } else {
                if (!same) img.setImageDrawable(null);
                loadThumb(m, k, bm -> { if (k.equals(key)) { img.setImageBitmap(bm); pop(img); } });
            }
            refreshCheck();
            setOnClickListener(v -> {
                if (selecting) toggle(m, this);
                else openViewer(index);
            });
            setOnLongClickListener(v -> {
                if (!selecting) startSelect();
                toggle(m, this);
                return true;
            });
        }

        void refreshCheck() {
            boolean on = selected.contains(media.id);
            check.setVisibility(selecting ? View.VISIBLE : View.GONE);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(on ? NovaTheme.ACCENT : 0x66000000);
            d.setStroke(dp(2), 0xFFFFFFFF);
            check.setBackground(d);
            img.setScaleX(on ? 0.84f : 1f);
            img.setScaleY(on ? 0.84f : 1f);
        }
    }

    private final class AlbumCard extends LinearLayout {
        final ImageView img;
        final TextView name, count;
        Album album;
        String key = "";

        AlbumCard(Context c) {
            super(c);
            setOrientation(VERTICAL);
            Square sq = new Square(c);
            sq.setBackground(NovaTheme.pill(c, 18, 0xFF14161A, 0));
            img = new ImageView(c);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setClipToOutline(true);
            GradientDrawable clip = new GradientDrawable();
            clip.setCornerRadius(dp(18));
            clip.setColor(0xFF14161A);
            img.setBackground(clip);
            sq.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            addView(sq, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            name = text("", 14f, NovaTheme.TEXT);
            name.setTypeface(NovaType.strong());
            name.setSingleLine(true);
            name.setPadding(dp(4), dp(7), dp(4), 0);
            addView(name);
            count = text("", 12f, NovaTheme.DIM);
            count.setPadding(dp(4), 0, dp(4), dp(2));
            addView(count);
            setClickable(true);
            Motion.applyPress(this);
        }

        void bind(Album a) {
            album = a;
            name.setText(a.name);
            count.setText(String.valueOf(a.items.size()));
            final String k = "a" + a.id;
            key = k;
            Media cover = a.items.get(0);
            Bitmap b = CACHE.get("t" + cover.id);
            if (b != null) img.setImageBitmap(b);
            else {
                img.setImageDrawable(null);
                loadThumb(cover, "t" + cover.id, bm -> {
                    if (k.equals(key)) { img.setImageBitmap(bm); pop(img); }
                });
            }
            setOnClickListener(v -> {
                openAlbum = a;
                render();
                stage.setPivotY(dp(40));
                stage.setScaleX(0.96f);
                stage.setScaleY(0.96f);
                stage.animate().scaleX(1f).scaleY(1f).setDuration(420L)
                        .setInterpolator(new SpringInterpolator(0.5f, 420L)).start();
            });
        }
    }

    private interface Got { void got(Bitmap b); }

    private void pop(View v) {
        if (Motion.isPowerSaver()) return;
        v.setScaleX(0.88f);
        v.setScaleY(0.88f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(420L)
                .setInterpolator(new SpringInterpolator(0.45f, 420L)).start();
    }

    private void loadThumb(final Media m, final String key, final Got got) {
        THUMBS.execute(() -> {
            Bitmap b = null;
            try {
                ContentResolver cr = context.getContentResolver();
                if (Build.VERSION.SDK_INT >= 29) {
                    b = cr.loadThumbnail(m.uri, new Size(320, 320), null);
                } else if (m.video) {
                    b = MediaStore.Video.Thumbnails.getThumbnail(cr, m.id,
                            MediaStore.Video.Thumbnails.MINI_KIND, null);
                } else {
                    b = MediaStore.Images.Thumbnails.getThumbnail(cr, m.id,
                            MediaStore.Images.Thumbnails.MINI_KIND, null);
                }
            } catch (Throwable ignored) { }
            if (b == null) return;
            final Bitmap fb = b;
            CACHE.put(key, fb);
            main.post(() -> got.got(fb));
        });
    }

    private String duration(long ms) {
        long s = ms / 1000;
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    // ------------------------------------------------------------ select

    private void startSelect() {
        selecting = true;
        selected.clear();
        selectBar.setVisibility(View.VISIBLE);
        updateSelectUi();
        refreshTiles();
    }

    private void endSelect() {
        endSelectQuiet();
        refreshTiles();
    }

    private void endSelectQuiet() {
        selecting = false;
        selected.clear();
        selectBar.setVisibility(View.GONE);
    }

    private void toggle(Media m, Tile t) {
        if (!selected.remove(m.id)) selected.add(m.id);
        updateSelectUi();
        t.refreshCheck();
        t.animate().cancel();
        t.setScaleX(0.9f);
        t.setScaleY(0.9f);
        t.animate().scaleX(1f).scaleY(1f).setDuration(380L)
                .setInterpolator(new SpringInterpolator(0.35f, 380L)).start();
        if (selected.isEmpty()) endSelect();
    }

    private void updateSelectUi() {
        selectCount.setText(String.valueOf(selected.size()));
    }

    private void refreshTiles() {
        for (int i = 0; i < stage.getChildCount(); i++) {
            View g = stage.getChildAt(i);
            if (g instanceof GridView) {
                GridView gv = (GridView) g;
                for (int j = 0; j < gv.getChildCount(); j++) {
                    if (gv.getChildAt(j) instanceof Tile) ((Tile) gv.getChildAt(j)).refreshCheck();
                }
            }
        }
    }

    private List<Media> selectedMedia() {
        List<Media> l = new ArrayList<>();
        for (Media m : shown) if (selected.contains(m.id)) l.add(m);
        return l;
    }

    private void shareSelected() {
        share(selectedMedia());
    }

    private void share(List<Media> items) {
        if (items.isEmpty()) return;
        Intent i;
        if (items.size() == 1) {
            i = new Intent(Intent.ACTION_SEND);
            i.setType(items.get(0).video ? "video/*" : "image/*");
            i.putExtra(Intent.EXTRA_STREAM, items.get(0).uri);
        } else {
            i = new Intent(Intent.ACTION_SEND_MULTIPLE);
            i.setType("*/*");
            ArrayList<Uri> uris = new ArrayList<>();
            for (Media m : items) uris.add(m.uri);
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { context.startActivity(Intent.createChooser(i, null)); } catch (RuntimeException ignored) { }
    }

    private void deleteSelected() {
        delete(selectedMedia());
    }

    private void delete(final List<Media> items) {
        if (items.isEmpty() || !(context instanceof Activity)) return;
        final ArrayList<Uri> uris = new ArrayList<>();
        for (Media m : items) uris.add(m.uri);
        pendingDelete = () -> {
            all.removeAll(items);
            buildAlbums();
            if (openAlbum != null) {
                Album keep = null;
                for (Album a : albums) if (a.id == openAlbum.id) keep = a;
                openAlbum = keep;
            }
            endSelectQuiet();
            closeViewer();
            render();
        };
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                ((Activity) context).startIntentSenderForResult(MediaStore.createDeleteRequest(
                        context.getContentResolver(), uris).getIntentSender(),
                        REQUEST_DELETE, null, 0, 0, 0);
            } else {
                for (Uri u : uris) context.getContentResolver().delete(u, null, null);
                pendingDelete.run();
                pendingDelete = null;
            }
        } catch (Throwable t) {
            pendingDelete = null;
        }
    }

    void onDeleteResult(boolean ok) {
        Runnable r = pendingDelete;
        pendingDelete = null;
        if (ok && r != null) r.run();
    }

    // ------------------------------------------------------------ viewer

    private int viewerIndex;
    private ImageView cur;
    private FrameLayout holder;
    private TextView viewerTitle;
    private float zoom = 1f, panX, panY;
    private final Matrix matrix = new Matrix();
    private Bitmap curBitmap;
    private int token;

    private void openViewer(int index) {
        if (viewer != null) return;
        viewerIndex = index;
        viewer = new FrameLayout(context);
        viewer.setBackgroundColor(0xFF000000);
        holder = new FrameLayout(context);
        viewer.addView(holder, match());

        LinearLayout top = row();
        top.setPadding(dp(8), dp(30), dp(8), dp(6));
        top.setBackgroundColor(0x99000000);
        ImageView back = iconButton(R.drawable.ic_nav_back, "Back");
        back.setBackground(null);
        top.addView(back, new LinearLayout.LayoutParams(dp(42), dp(42)));
        viewerTitle = text("", 13f, 0xFFFFFFFF);
        viewerTitle.setSingleLine(true);
        top.addView(viewerTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView sh = iconButton(R.drawable.ic_share, "Share");
        sh.setBackground(null);
        ImageView dl = iconButton(R.drawable.ic_delete, "Delete");
        dl.setBackground(null);
        top.addView(sh, new LinearLayout.LayoutParams(dp(42), dp(42)));
        top.addView(dl, new LinearLayout.LayoutParams(dp(42), dp(42)));
        viewer.addView(top, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        back.setOnClickListener(v -> closeViewer());
        sh.setOnClickListener(v -> share(one()));
        dl.setOnClickListener(v -> delete(one()));

        addView(viewer, match());
        viewer.setPivotX(getWidth() / 2f);
        viewer.setPivotY(getHeight() / 2f);
        viewer.setScaleX(0.86f);
        viewer.setScaleY(0.86f);
        viewer.animate().scaleX(1f).scaleY(1f).setDuration(460L)
                .setInterpolator(new SpringInterpolator(0.55f, 460L)).start();
        showImage(0);
        installGestures();
    }

    private List<Media> one() {
        List<Media> l = new ArrayList<>();
        if (viewerIndex >= 0 && viewerIndex < shown.size()) l.add(shown.get(viewerIndex));
        return l;
    }

    private void closeViewer() {
        final FrameLayout v = viewer;
        if (v == null) return;
        viewer = null;
        v.animate().cancel();
        v.animate().scaleX(0.9f).scaleY(0.9f).translationY(dp(40)).setDuration(220L)
                .setInterpolator(Motion.EASE_OUT)
                .withEndAction(() -> removeView(v)).start();
    }

    /** dir: 0 = initial, 1 = came from right, -1 = came from left. */
    private void showImage(int dir) {
        if (viewer == null || viewerIndex < 0 || viewerIndex >= shown.size()) return;
        final Media m = shown.get(viewerIndex);
        for (int i = holder.getChildCount() - 1; i >= 0; i--) {
            if ("play".equals(holder.getChildAt(i).getTag())) holder.removeViewAt(i);
        }
        viewerTitle.setText(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(m.taken)));
        final ImageView next = new ImageView(context);
        next.setScaleType(ImageView.ScaleType.MATRIX);
        holder.addView(next, match());
        final ImageView old = cur;
        cur = next;
        zoom = 1f; panX = 0f; panY = 0f;
        curBitmap = null;
        final int my = ++token;
        Bitmap thumb = CACHE.get("t" + m.id);
        if (thumb != null) { curBitmap = thumb; fit(); }
        IO.execute(() -> {
            final Bitmap full = decode(m);
            main.post(() -> {
                if (my != token || full == null || cur != next) return;
                curBitmap = full;
                fit();
            });
        });
        if (dir != 0 && !Motion.isPowerSaver()) {
            next.setTranslationX(dir * getWidth());
            next.animate().translationX(0f).setDuration(480L)
                    .setInterpolator(new SpringInterpolator(0.7f, 480L)).start();
            if (old != null) old.animate().translationX(-dir * getWidth() * 0.4f)
                    .setDuration(380L).withEndAction(() -> holder.removeView(old)).start();
        } else if (old != null) {
            holder.removeView(old);
        }
        if (m.video) {
            TextView play = text("▶", 40f, 0xFFFFFFFF);
            play.setGravity(Gravity.CENTER);
            play.setBackground(NovaTheme.pill(context, 40, 0x99000000, 0));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(80), dp(80), Gravity.CENTER);
            holder.addView(play, lp);
            play.setOnClickListener(v -> {
                Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(m.uri, "video/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try { context.startActivity(i); } catch (RuntimeException ignored) { }
            });
            play.setTag("play");
        }
    }

    private Bitmap decode(Media m) {
        try {
            ContentResolver cr = context.getContentResolver();
            if (m.video) {
                if (Build.VERSION.SDK_INT >= 29) return cr.loadThumbnail(m.uri, new Size(1080, 1080), null);
                return MediaStore.Video.Thumbnails.getThumbnail(cr, m.id,
                        MediaStore.Video.Thumbnails.MINI_KIND, null);
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = cr.openInputStream(m.uri)) { BitmapFactory.decodeStream(in, null, o); }
            int sample = 1;
            while (o.outWidth / sample > 2400 || o.outHeight / sample > 2400) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            Bitmap b;
            try (InputStream in = cr.openInputStream(m.uri)) { b = BitmapFactory.decodeStream(in, null, o); }
            if (b == null) return null;
            int rot = 0;
            try (InputStream in = cr.openInputStream(m.uri)) {
                int ori = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
                if (ori == ExifInterface.ORIENTATION_ROTATE_90) rot = 90;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_180) rot = 180;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_270) rot = 270;
            } catch (Throwable ignored) { }
            if (rot != 0) {
                Matrix mx = new Matrix();
                mx.postRotate(rot);
                b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), mx, true);
            }
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    private float baseScale() {
        if (curBitmap == null || getWidth() == 0) return 1f;
        return Math.min(getWidth() / (float) curBitmap.getWidth(),
                getHeight() / (float) curBitmap.getHeight());
    }

    private void fit() {
        if (cur == null || curBitmap == null) return;
        cur.setImageBitmap(curBitmap);
        applyMatrix();
    }

    private void clampPan() {
        if (curBitmap == null) return;
        float s = baseScale() * zoom;
        float w = curBitmap.getWidth() * s, h = curBitmap.getHeight() * s;
        float maxX = Math.max(0f, (w - getWidth()) / 2f), maxY = Math.max(0f, (h - getHeight()) / 2f);
        panX = Math.max(-maxX, Math.min(maxX, panX));
        panY = Math.max(-maxY, Math.min(maxY, panY));
    }

    private void applyMatrix() {
        if (cur == null || curBitmap == null) return;
        clampPan();
        float s = baseScale() * zoom;
        matrix.reset();
        matrix.postScale(s, s);
        float w = curBitmap.getWidth() * s, h = curBitmap.getHeight() * s;
        matrix.postTranslate((getWidth() - w) / 2f + panX, (getHeight() - h) / 2f + panY);
        cur.setImageMatrix(matrix);
    }

    private void installGestures() {
        final ScaleGestureDetector sg = new ScaleGestureDetector(context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override public boolean onScale(ScaleGestureDetector d) {
                        zoom = Math.max(1f, Math.min(6f, zoom * d.getScaleFactor()));
                        applyMatrix();
                        return true;
                    }
                });
        final GestureDetector gd = new GestureDetector(context,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onDoubleTap(MotionEvent e) {
                        final float from = zoom, to = zoom > 1.05f ? 1f : 2.5f;
                        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0f, 1f);
                        a.setDuration(420L);
                        a.setInterpolator(new SpringInterpolator(0.6f, 420L));
                        a.addUpdateListener(v -> {
                            zoom = from + (to - from) * (Float) v.getAnimatedValue();
                            if (to == 1f) { panX *= 0.9f; panY *= 0.9f; }
                            applyMatrix();
                        });
                        a.start();
                        return true;
                    }
                });
        final float[] down = new float[2];
        final boolean[] swiping = {false};
        viewer.setOnTouchListener((v, e) -> {
            sg.onTouchEvent(e);
            gd.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getX(); down[1] = e.getY();
                    swiping[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (e.getPointerCount() > 1 || sg.isInProgress()) return true;
                    float dx = e.getX() - down[0], dy = e.getY() - down[1];
                    if (zoom > 1.05f) {
                        panX += dx; panY += dy;
                        down[0] = e.getX(); down[1] = e.getY();
                        applyMatrix();
                    } else if (Math.abs(dx) > dp(8) || swiping[0]) {
                        swiping[0] = true;
                        if (cur != null) cur.setTranslationX(dx);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (swiping[0] && cur != null) {
                        float tx = cur.getTranslationX();
                        int step = tx < -getWidth() * 0.2f ? 1 : tx > getWidth() * 0.2f ? -1 : 0;
                        int target = viewerIndex + step;
                        if (step != 0 && target >= 0 && target < shown.size()) {
                            viewerIndex = target;
                            showImage(step);
                        } else {
                            cur.animate().translationX(0f).setDuration(420L)
                                    .setInterpolator(new SpringInterpolator(0.5f, 420L)).start();
                        }
                    }
                    swiping[0] = false;
                    return true;
                default:
                    return true;
            }
        });
    }

    /** Back inside the app: viewer, selection, album, then leave. */
    @Override boolean onBack() {
        if (viewer != null) { closeViewer(); return true; }
        if (selecting) { endSelect(); return true; }
        if (openAlbum != null) { openAlbum = null; render(); return true; }
        return false;
    }
}
