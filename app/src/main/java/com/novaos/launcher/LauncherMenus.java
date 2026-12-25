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
        PopupMenu menu = new PopupMenu(activity, anchor);
        menu.getMenu().add("Open").setOnMenuItemClickListener(mi -> {
            actions.open();
            return true;
        });
        boolean tool = LauncherItem.APP.equals(item.type)
                && AppCatalog.TOOL_PKG.equals(item.packageName);
        if (tool && !"setup".equals(item.className)) {
            menu.getMenu().add("Float").setOnMenuItemClickListener(mi -> {
                actions.floatTool();
                return true;
            });
        }
        if (LauncherItem.APP.equals(item.type) && !tool) {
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
