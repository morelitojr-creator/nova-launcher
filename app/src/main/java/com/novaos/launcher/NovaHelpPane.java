package com.novaos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Desktop-style help: topic sidebar on the left, guide content on the right. */
final class NovaHelpPane extends NovaToolPane {
    private static final class Topic {
        final int icon;
        final String title;
        final String body;
        Topic(int icon, String title, String body) {
            this.icon = icon;
            this.title = title;
            this.body = body;
        }
    }

    private final List<View> sectionCards = new ArrayList<>();
    private ScrollView scroll;
    private int selected = -1;

    NovaHelpPane(Context context) {
        super(context);

        Topic[] topics = {
                new Topic(R.drawable.ic_launcher_grid, "Home screen",
                        "Tap an app icon to open it. Long-press an app for shortcuts, app info, "
                                + "NOVA window conversion and floating-window sizes. The Apps button "
                                + "opens the drawer; Settings controls the clock, wallpaper, home icon "
                                + "grid and navigation style."),
                new Topic(R.drawable.ic_sparkle, "Dynamic Island",
                        "Tap the island to expand controls, then tap again to collapse. Tap the "
                                + "collapsed island to wake it after a merge. After 5 idle seconds it "
                                + "shrinks into the camera bezel; a new track or notification wakes it. "
                                + "Long-press the island to hide it. Long-press the top-centre strip to "
                                + "bring it back. Media, notification previews, reply and seek controls "
                                + "need notification access."),
                new Topic(R.drawable.ic_tools, "NOVA tools",
                        "Open Notes, Calculator, Files, Optimizer, Timer and Help from the Apps "
                                + "drawer’s NOVA tools tab. Drag a window by its title bar, resize from "
                                + "its edges or corner grip, minimize to a floating bubble, maximize or "
                                + "close with the window buttons. Windows float over any app and stay "
                                + "inside the screen. Opening the same tool again focuses the existing "
                                + "window instead of stacking a copy."),
                new Topic(R.drawable.ic_keys_mic, "NOVA Keys",
                        "Enable NOVA Keys in Android Settings > System > Languages & input > On-screen "
                                + "keyboard. It adds suggestions, learned words, clipboard actions and "
                                + "voice typing. Password fields are never learned. The microphone key "
                                + "uses the system speech recognizer and asks for microphone access the "
                                + "first time."),
                new Topic(R.drawable.ic_nav_controls, "Navigation",
                        "NOVA's optional navigation service adds back, home, recents and notifications. "
                                + "Gesture mode adds edge gestures, including a held edge drag for "
                                + "brightness or volume. The service is off until you enable it in "
                                + "Settings > Accessibility. The normal Android navigation bar always "
                                + "works as a fallback."),
                new Topic(R.drawable.ic_app_files, "Files & privacy",
                        "Files lists NOVA's own internal and app-specific external folders without a "
                                + "storage permission. Shared folders are opened only through Android's "
                                + "document picker. NOVA has no internet permission and does not upload "
                                + "your notes or files. Notification access, overlay access and "
                                + "accessibility are optional and can be revoked at any time."),
                new Topic(R.drawable.ic_app_optimizer, "Optimizer",
                        "The Optimizer refreshes app memory every second while it is open. With "
                                + "Shizuku granted it can also disable apps permanently or for 15 minutes "
                                + "and re-enable them automatically. Shizuku is a separate optional app "
                                + "that runs a privileged helper through ADB or root; NOVA cannot bundle "
                                + "it. Without Shizuku the Optimizer only tidies NOVA's own windows."),
                new Topic(R.drawable.ic_app_calc, "Stuck?",
                        "Swipe the island down or tap it to wake it. If the overlay island disappears, "
                                + "open NOVA Settings and toggle Dynamic Island over other apps. On Vivo, "
                                + "allow NOVA under Auto-start and battery optimization so Funtouch does "
                                + "not stop the island or navigation service. A long-press on the island "
                                + "hides it; the top-centre strip restores it."),
        };

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setPadding(dp(10), dp(10), dp(10), dp(12));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout sidebar = new LinearLayout(context);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setBackground(cell(12));
        sidebar.setPadding(dp(6), dp(6), dp(6), dp(6));
        root.addView(sidebar, new LinearLayout.LayoutParams(
                dp(118), ViewGroup.LayoutParams.MATCH_PARENT));

        for (int i = 0; i < topics.length; i++) {
            Topic topic = topics[i];
            LinearLayout item = new LinearLayout(context);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(8), dp(7), dp(8), dp(7));
            item.setClickable(true);
            ImageView icon = icon(topic.icon, 18, topic.title);
            item.addView(icon);
            TextView label = text(topic.title, 11.5f, NovaTheme.DIM);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            labelLp.leftMargin = dp(7);
            item.addView(label, labelLp);
            item.setContentDescription(topic.title);
            final int index = i;
            item.setOnClickListener(v -> selectTopic(index, true));
            sidebar.addView(item, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            item.setTag(label);
        }

        View divider = new View(context);
        divider.setBackgroundColor(0x14FFFFFF);
        LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(
                Math.max(1, dp(1)), ViewGroup.LayoutParams.MATCH_PARENT);
        dividerLp.setMargins(dp(8), dp(2), dp(8), dp(2));
        root.addView(divider, dividerLp);

        scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, 0, 0, dp(10));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        for (Topic topic : topics) {
            sectionCards.add(addSection(page, topic));
        }

        TextView version = text("NOVA Launcher " + BuildConfig.VERSION_NAME
                + " · build " + BuildConfig.VERSION_CODE, 10.5f, NovaTheme.DIM);
        version.setGravity(Gravity.CENTER);
        version.setPadding(0, dp(12), 0, 0);
        page.addView(version);
        selectTopic(2, false);
    }

    private View addSection(LinearLayout page, Topic topic) {
        LinearLayout card = card(14);
        LinearLayout titleRow = row();
        ImageView icon = icon(topic.icon, 22, topic.title);
        titleRow.addView(icon);
        TextView title = text(topic.title, 13.5f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        title.setPadding(dp(8), 0, 0, 0);
        titleRow.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(titleRow);
        TextView copy = text(topic.body, 12f, NovaTheme.DIM);
        copy.setPadding(0, dp(6), 0, 0);
        card.addView(copy);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        page.addView(card, lp);
        return card;
    }

    private void selectTopic(int index, boolean scrollTo) {
        if (index < 0 || index >= sectionCards.size()) return;
        selected = index;
        android.view.ViewGroup side = (android.view.ViewGroup) sideItemsParent();
        if (side != null) {
            for (int i = 0; i < side.getChildCount() && i < sectionCards.size(); i++) {
                View item = side.getChildAt(i);
                boolean on = i == index;
                item.setBackground(on ? accentWash(10) : null);
                Object tag = item.getTag();
                if (tag instanceof TextView) {
                    TextView label = (TextView) tag;
                    label.setTextColor(on ? NovaTheme.TEXT : NovaTheme.DIM);
                    label.setTypeface(on ? NovaType.strong() : NovaType.body());
                }
            }
        }
        if (scrollTo && scroll != null) {
            View card = sectionCards.get(index);
            springPop(card);
            scroll.post(() -> scroll.scrollTo(0, Math.max(0, card.getTop() - dp(6))));
        }
    }

    private View sideItemsParent() {
        // sidebar is the first child of the horizontal root
        View root = (View) getChildAt(0);
        if (root instanceof android.view.ViewGroup && ((android.view.ViewGroup) root).getChildCount() > 0) {
            return ((android.view.ViewGroup) root).getChildAt(0);
        }
        return null;
    }
}
