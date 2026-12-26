package com.novaos.launcher;

import android.app.Activity;
import android.net.Uri;
import android.view.View;
import android.widget.PopupMenu;

/** Shared launcher pop-up menus and package-management entry points. */
final class LauncherMenus {
    interface ItemActions {
        void open();
        void remove();
        default void floatTool() { }
    }

    private LauncherMenus() { }

    static void showItemMenu(Activity activity, LauncherItem item, View anchor,
                             boolean locked, ItemActions actions) {
        AppActionMenu.show(activity, item, anchor, locked, actions);
    }

    static void showHomeMenu(Activity activity, View anchor, boolean locked,
                             Runnable wallpaper, Runnable settings, Runnable addShortcut) {
        PopupMenu menu = new PopupMenu(activity, anchor);
        menu.getMenu().add("Wallpaper").setOnMenuItemClickListener(item -> {
            wallpaper.run();
            return true;
        });
        menu.getMenu().add("Home settings").setOnMenuItemClickListener(item -> {
            settings.run();
            return true;
        });
        menu.getMenu().add("Add shortcut").setOnMenuItemClickListener(item -> {
            if (!locked) addShortcut.run();
            return true;
        });
        menu.show();
    }

    static void openAppInfo(Activity activity, String packageName) {
        try {
            activity.startActivity(new android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + packageName)));
        } catch (RuntimeException ignored) { }
    }

    static void setAppEnabled(Activity activity, String packageName, boolean enable) {
        if (NovaShizuku.canUse()) {
            NovaShizuku.exec(activity,
                    "pm " + (enable ? "enable" : "disable-user") + " --user 0 " + packageName,
                    (ok, out) -> {
                        if (!ok) {
                            android.widget.Toast.makeText(activity, "Can't change app state",
                                    android.widget.Toast.LENGTH_SHORT).show();
                        }
                    });
        } else {
            openAppInfo(activity, packageName);
        }
    }

    static void uninstallPackage(Activity activity, String packageName) {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.content.Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:" + packageName));
            i.putExtra(android.content.Intent.EXTRA_RETURN_RESULT, false);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (RuntimeException first) {
            try {
                activity.startActivity(new android.content.Intent(
                        android.content.Intent.ACTION_DELETE, Uri.parse("package:" + packageName))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException second) {
                android.widget.Toast.makeText(activity, "Can't uninstall", android.widget.Toast.LENGTH_SHORT).show();
            }
        }
    }
}
