package com.novaos.launcher;

import android.content.Context;
import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Arrays;

/** NOVA Games: every .html in assets/games is a playable game. */
final class NovaGamesPane extends NovaToolPane {
    NovaGamesPane(Context context) {
        super(context);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(14), dp(16), dp(20));
        page.addView(title("Games"));
        String[] files;
        try { files = context.getAssets().list("games"); } catch (java.io.IOException e) { files = null; }
        if (files == null) files = new String[0];
        Arrays.sort(files);
        boolean any = false;
        for (final String f : files) {
            if (!f.endsWith(".html")) continue;
            any = true;
            LinearLayout card = card(20);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(16), dp(14), dp(14), dp(14));
            TextView name = text(label(f), 17, NovaTheme.TEXT);
            name.setTypeface(NovaType.strong());
            card.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView play = deskButton("Play", true);
            card.addView(play);
            View.OnClickListener go = v -> {
                Intent i = new Intent(context, GameActivity.class).putExtra("game", f);
                if (!(context instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
            };
            card.setOnClickListener(go);
            play.setOnClickListener(go);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(10);
            page.addView(card, lp);
        }
        if (!any) page.addView(text("No games", 14, NovaTheme.DIM));
        addView(scroll(page));
    }

    private static String label(String file) {
        String base = file.substring(0, file.length() - 5).replace('-', ' ').replace('_', ' ');
        StringBuilder sb = new StringBuilder();
        for (String w : base.split(" ")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }
}
