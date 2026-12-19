package com.novaos.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.widget.Toast;

/** System shortcut picker bridge, kept separate from the HOME activity. */
final class LauncherShortcuts {
    interface Listener {
        boolean isLocked();
        int currentPage();
        int nextCell();
        void onShortcutCreated(LauncherItem item, int page, int cell);
    }

    private static final int REQUEST_SHORTCUT = 7401;
    private final Activity activity;
    private final Listener listener;

    LauncherShortcuts(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
    }

    void start() {
        Intent create = new Intent("android.intent.action.CREATE_SHORTCUT");
        PackageManager pm = activity.getPackageManager();
        if (pm.queryIntentActivities(create, 0).isEmpty()) {
            Toast.makeText(activity, "No shortcut providers available", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            activity.startActivityForResult(create, REQUEST_SHORTCUT);
        } catch (RuntimeException e) {
            Toast.makeText(activity, "Can't add shortcut", Toast.LENGTH_SHORT).show();
        }
    }

    boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_SHORTCUT) return false;
        if (resultCode != Activity.RESULT_OK || data == null || listener.isLocked()) return true;
        try {
            Intent target = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT);
            if (target == null) return true;
            String label = data.getStringExtra(Intent.EXTRA_SHORTCUT_NAME);
            Bitmap icon = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON);
            if (icon == null) {
                Intent.ShortcutIconResource resource = data.getParcelableExtra(
                        Intent.EXTRA_SHORTCUT_ICON_RESOURCE);
                icon = WallpaperStore.shortcutResourceBitmap(activity, resource);
            }
            String iconFile = WallpaperStore.saveShortcutIcon(activity, icon);
            int page = Math.max(0, listener.currentPage());
            int cell = Math.max(0, listener.nextCell());
            listener.onShortcutCreated(LauncherItem.shortcut(label, target.toUri(0), iconFile), page, cell);
        } catch (Exception ignored) {
            Toast.makeText(activity, "Can't add shortcut", Toast.LENGTH_SHORT).show();
        }
        return true;
    }
}
