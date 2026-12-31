package com.novaos.launcher;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.TypedValue;
import android.view.View;

/**
 * Liquid Glass, used only on the floating layer (island, dock, panels, windows); lists and
 * settings are matte graphite. Panes are genuinely translucent so the wallpaper and app content show
 * through, with a corner specular spot, a bright rim, a beveled inner edge and a faint
 * bounce glow along the bottom. One light direction, one radius scale, one shadow scale.
 */
final class NovaTheme {
    static final int BG = 0xFF0B0C0F;          // deepest background / on-accent text
    static final int SURFACE = 0xFF1B1C20;     // M3 dark surface container
    static final int TEXT = 0xFFE4E2E6;        // M3 on-surface
    static final int DIM = 0xFFC4C6D0;         // M3 on-surface-variant
    /** Pixel blue (M3 dark primary) by default; the picker can still change it. */
    static final int PIXEL_BLUE = 0xFFA8C7FA;
    static int ACCENT = PIXEL_BLUE;
    static int ACTIVE_SURFACE = 0x2EA8C7FA;
    /** Flat tonal tile fill (M3 surface-container-highest). */
    static final int TILE = 0xFF2E3036;
    static final int TILE_FOCUS = 0xFF3A3D45;
    static final int ACCENT_2 = 0xFFC9B79C;
    static final int SOFT_SURFACE = 0x1CFFFFFF;
    static final int SUBTLE_WHITE = 0x66FFFFFF;
    static final int REMOVE_SURFACE = 0xEE292D33;
    static final int HANDLE = 0xFF565B64;
    static final int[] ACCENTS = {PIXEL_BLUE, 0xFFFFB224, 0xFF4DA3FF, 0xFF34D399,
            0xFFFF5C8A, 0xFFB48CFF, 0xFFFF5A4D};

    static void setAccent(Context context, int color) {
        context.getSharedPreferences("nova_launcher", Context.MODE_PRIVATE).edit()
                .putInt("accent_color", color).apply();
        applyAccent(color);
    }

    private static void applyAccent(int color) {
        ACCENT = color;
        ACTIVE_SURFACE = (color & 0x00FFFFFF) | 0x2E000000;
    }
    static final int WALLPAPER_SHADE = 0xFF000000;

    // Cool blue glass, low alpha: the wallpaper should read through the pane.
    private static final int GLASS_TOP = 0x7A3A3D44;
    private static final int GLASS_MID = 0x5C1B1D21;
    private static final int GLASS_BOTTOM = 0x52131417;
    private static final int GLASS_TOP_STRONG = 0x8C40444C;
    private static final int GLASS_MID_STRONG = 0x7025282D;
    private static final int GLASS_BOTTOM_STRONG = 0x5C16181B;

    // Readability-first pane for panels whose text sits over the bright home clock.
    private static final int PANEL_TOP = 0xE62D3036;
    private static final int PANEL_MID = 0xD91D2024;
    private static final int PANEL_BOTTOM = 0xCC131518;

    private static final int RIM = 0x30FFFFFF;
    private static final int RIM_INNER = 0x12FFFFFF;

    /** "Solid surfaces": opaque panes instead of glass, for readability and low-end speed. */
    private static boolean solid;

    private NovaTheme() { }

    static void refresh(Context context) {
        applyAccent(context.getSharedPreferences("nova_launcher", Context.MODE_PRIVATE)
                .getInt("accent_color", PIXEL_BLUE));
        solid = context.getSharedPreferences("nova_launcher", Context.MODE_PRIVATE)
                .getBoolean("solid_surfaces", false);
    }

    static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    /** Dock / nav chrome: near-opaque tonal surface (flat, no blur). */
    static Drawable glass(Context context, float radiusDp) {
        return flat(context, radiusDp, 0xEB202125);
    }

    static Drawable glassStrong(Context context, float radiusDp) {
        return flat(context, radiusDp, 0xF21A1B1F);
    }

    /** Windows and sheets. */
    static Drawable sheet(Context context, float radiusDp) {
        return flat(context, radiusDp, 0xFF1F2024);
    }

    /** Dense-text panels (island, drawer card). */
    static Drawable panel(Context context, float radiusDp) {
        return flat(context, radiusDp, SURFACE);
    }

    /** Pixel surfaces are flat tonal fills: separation comes from tone and elevation, not blur. */
    private static Drawable flat(Context context, float radiusDp, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(context, radiusDp));
        return d;
    }

    /** Small chip/cell surface: flat fill, no rim or gloss. */
    static Drawable pill(Context context, float radiusDp, int color, int strokeColor) {
        GradientDrawable base = new GradientDrawable();
        base.setColor(color);
        base.setCornerRadius(dp(context, radiusDp));
        return base;
    }

    /** Accent wash used for selected states and the island's inner glow. */
    static Drawable accentWash(Context context, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0x33000000 | (ACCENT & 0xFFFFFF), 0x22000000 | (ACCENT & 0xFFFFFF), 0x14000000 | (ACCENT & 0xFFFFFF)});
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    /** Soft layered elevation; the background's rounded outline supplies the shadow shape. */
    static void elevate(View view, Context context, float elevationDp) {
        if (Motion.potatoOn(context)) { view.setElevation(0f); return; }
        view.setElevation(dp(context, elevationDp));
        view.setClipToOutline(false);
    }

    /** Immersive mode for NOVA activities: system bars hidden, reappear
     *  transiently on an edge swipe and fade away again. Call from
     *  onCreate (and onResume where the surface returns to front). */
    static void immersive(android.app.Activity a) {
        if (a == null) return;
        try {
            android.view.Window w = a.getWindow();
            if (w == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController c = w.getInsetsController();
                if (c != null) {
                    c.hide(android.view.WindowInsets.Type.systemBars());
                    c.setSystemBarsBehavior(
                            android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } else {
                w.getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
            }
        } catch (RuntimeException ignored) { }
    }
}
