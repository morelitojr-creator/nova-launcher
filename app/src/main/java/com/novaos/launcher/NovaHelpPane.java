package com.novaos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** A real, scrollable guide to NOVA's gestures, tools and optional access. */
final class NovaHelpPane extends NovaToolPane {
    NovaHelpPane(Context context) {
        super(context);
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(10), dp(14), dp(18));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout hero = card(20);
        hero.setGravity(Gravity.CENTER);
        ImageView icon = icon(R.drawable.ic_app_help, 40, "NOVA Help");
        hero.addView(icon);
        TextView title = text("NOVA help", 19f, NovaTheme.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(8), 0, 0);
        hero.addView(title);
        TextView intro = text("A quick guide to the home screen, the Dynamic Island and the "
                + "floating NOVA tools. Everything here runs on this phone.", 12.5f, NovaTheme.DIM);
        intro.setGravity(Gravity.CENTER);
        intro.setPadding(dp(8), dp(5), dp(8), 0);
        hero.addView(intro);
        page.addView(hero, cardLp());

        addSection(page, R.drawable.ic_launcher_grid, "Home screen",
                "Tap an app icon to open it. Long-press an app for shortcuts, app info, "
                        + "NOVA window conversion and floating-window sizes. The Apps button "
                        + "opens the drawer; Settings controls the clock, wallpaper, home icon "
                        + "grid and navigation style.");
        addSection(page, R.drawable.ic_sparkle, "Dynamic Island",
                "Tap the island to expand controls, then tap again to collapse. Tap the "
                        + "collapsed island to wake it after a merge. After 5 idle seconds it "
                        + "shrinks into the camera bezel; a new track or notification wakes it. "
                        + "Long-press the island to hide it. Long-press the top-centre strip to "
                        + "bring it back. Media, notification previews, reply and seek controls "
                        + "need notification access.");
        addSection(page, R.drawable.ic_tools, "NOVA tools",
                "Open Notes, Calculator, Files, Optimizer, Timer and Help from the NOVA tools "
                        + "dock or the Apps sheet. Drag a window by its title bar, resize from "
                        + "the lower-right grip, minimize to a floating bubble, maximize or "
                        + "close with the window buttons. Opening the same tool again focuses "
                        + "the existing window instead of stacking a copy. Windows stay inside "
                        + "the screen and reflow above the keyboard.");
        addSection(page, R.drawable.ic_keys_mic, "NOVA Keys",
                "Enable NOVA Keys in Android Settings > System > Languages & input > On-screen "
                        + "keyboard. It adds suggestions, learned words, clipboard actions and "
                        + "voice typing. Password fields are never learned. The microphone key "
                        + "uses the system speech recognizer and asks for microphone access the "
                        + "first time.");
        addSection(page, R.drawable.ic_nav_controls, "Navigation and gestures",
                "NOVA's optional navigation service adds back, home, recents and notifications. "
                        + "Gesture mode adds edge gestures, including a held edge drag for "
                        + "brightness or volume. The service is off until you enable it in "
                        + "Settings > Accessibility. The normal Android navigation bar always "
                        + "works as a fallback.");
        addSection(page, R.drawable.ic_app_files, "Files and privacy",
                "Files lists NOVA's own internal and app-specific external folders without a "
                        + "storage permission. Shared folders are opened only through Android's "
                        + "document picker. NOVA has no internet permission and does not upload "
                        + "your notes or files. Notification access, overlay access and "
                        + "accessibility are optional and can be revoked at any time.");
        addSection(page, R.drawable.ic_app_optimizer, "Shizuku and floating apps",
                "Shizuku is a separate optional app that runs a privileged helper through ADB "
                        + "or root. NOVA cannot bundle it. If Shizuku is installed and running, "
                        + "grant NOVA access in Optimizer; NOVA can then open apps in true "
                        + "freeform windows, trim caches and change the screen timeout. Without "
                        + "Shizuku the Optimizer stays honest and only tidies NOVA's own windows.");
        addSection(page, R.drawable.ic_app_calc, "If something looks stuck",
                "Swipe the island down or tap it to wake it. If the overlay island disappears, "
                        + "open NOVA Settings and toggle Dynamic Island over other apps. On Vivo, "
                        + "allow NOVA under Auto-start and battery optimization so Funtouch does "
                        + "not stop the island or navigation service. A long-press on the island "
                        + "hides it; the top-centre strip restores it.");

        TextView version = text("NOVA Launcher " + BuildConfig.VERSION_NAME
                + " · build " + BuildConfig.VERSION_CODE, 10.5f, NovaTheme.DIM);
        version.setGravity(Gravity.CENTER);
        version.setPadding(0, dp(12), 0, 0);
        page.addView(version);
        stagger(page);
    }

    private void addSection(LinearLayout page, int iconRes, String heading, String body) {
        LinearLayout card = card(20);
        LinearLayout titleRow = row();
        ImageView icon = icon(iconRes, 26, heading);
        titleRow.addView(icon);
        TextView title = text(heading, 14.5f, NovaTheme.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(9), 0, 0, 0);
        titleRow.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(titleRow);
        TextView copy = text(body, 12.5f, NovaTheme.DIM);
        copy.setPadding(0, dp(8), 0, 0);
        card.addView(copy);
        page.addView(card, cardLp());
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(9);
        return lp;
    }
}
