package com.novaos.launcher;

/** Persistable home-screen entry. Icons are resolved separately and never shared as Drawables. */
final class LauncherItem {
    static final String APP = "app";
    static final String SHORTCUT = "shortcut";

    String type = APP;
    String packageName = "";
    String className = "";
    String label = "";
    String intentUri = "";
    String iconFile = "";
    int page;
    int cell;

    LauncherItem() { }

    LauncherItem(LauncherItem other) {
        type = other.type;
        packageName = other.packageName;
        className = other.className;
        label = other.label;
        intentUri = other.intentUri;
        iconFile = other.iconFile;
        page = other.page;
        cell = other.cell;
    }

    static LauncherItem app(String packageName, String className, String label) {
        LauncherItem item = new LauncherItem();
        item.type = APP;
        item.packageName = packageName == null ? "" : packageName;
        item.className = className == null ? "" : className;
        item.label = label == null ? "" : label;
        return item;
    }

    static LauncherItem shortcut(String label, String intentUri, String iconFile) {
        LauncherItem item = new LauncherItem();
        item.type = SHORTCUT;
        item.label = label == null ? "Shortcut" : label;
        item.intentUri = intentUri == null ? "" : intentUri;
        item.iconFile = iconFile == null ? "" : iconFile;
        return item;
    }

    String key() {
        if (SHORTCUT.equals(type)) return "s:" + intentUri;
        return "a:" + packageName + "/" + className;
    }
}
