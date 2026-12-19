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
    }

    private LauncherMenus() { }

    static void showItemMenu(Activity activity, LauncherItem item, View anchor,
                             boolean locked, ItemActions actions) {
        PopupMenu menu = new PopupMenu(activity, anchor);
        menu.getMenu().add("Open").setOnMenuItemClickListener(mi -> {
            actions.open();
            return true;
        });
        if (LauncherItem.APP.equals(item.type)) {
            menu.getMenu().add("App info").setOnMenuItemClickListener(mi -> {
                openAppInfo(activity, item.packageName);
                return true;
            });
            menu.getMenu().add("Uninstall").setOnMenuItemClickListener(mi -> {
                uninstallPackage(activity, item.packageName);
                return true;
            });
        }
        menu.getMenu().add("Remove from home").setOnMenuItemClickListener(mi -> {
            if (!locked) actions.remove();
            return true;
        });
        menu.show();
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

    private static void openAppInfo(Activity activity, String packageName) {
        try {
            activity.startActivity(new android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + packageName)));
        } catch (RuntimeException ignored) { }
    }

    private static void uninstallPackage(Activity activity, String packageName) {
        try {
            activity.startActivity(new android.content.Intent(
                    android.content.Intent.ACTION_DELETE, Uri.parse("package:" + packageName)));
        } catch (RuntimeException ignored) { }
    }
}
