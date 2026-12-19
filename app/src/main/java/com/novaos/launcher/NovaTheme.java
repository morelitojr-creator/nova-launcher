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
    static final int BG = 0xFF000000;          // deepest background
    static final int SURFACE = 0xFF111111;     // opaque fallback surface
    static final int TEXT = 0xFFFFFFFF;
    static final int DIM = 0xFF9A9A9A;
    /** Black and white by default; the user can pick any colour from ACCENTS. */
    static int ACCENT = 0xFFFFFFFF;
    static int ACTIVE_SURFACE = 0x2EFFFFFF;
    static final int ACCENT_2 = 0xFFBDBDBD;
    static final int SOFT_SURFACE = 0x1CFFFFFF;
    static final int SUBTLE_WHITE = 0x66FFFFFF;
    static final int REMOVE_SURFACE = 0xEE262626;
    static final int HANDLE = 0xFF555555;
    static final int[] ACCENTS = {0xFFFFFFFF, 0xFFFFB224, 0xFF4DA3FF, 0xFF34D399,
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
    private static final int GLASS_TOP = 0x7A3A3A3A;
    private static final int GLASS_MID = 0x5C1A1A1A;
    private static final int GLASS_BOTTOM = 0x52111111;
    private static final int GLASS_TOP_STRONG = 0x8C424242;
    private static final int GLASS_MID_STRONG = 0x70262626;
    private static final int GLASS_BOTTOM_STRONG = 0x5C161616;

    // Readability-first pane for panels whose text sits over the bright home clock.
    private static final int PANEL_TOP = 0xE62E2E2E;
    private static final int PANEL_MID = 0xD91E1E1E;
    private static final int PANEL_BOTTOM = 0xCC131313;

    private static final int RIM = 0x30FFFFFF;
    private static final int RIM_INNER = 0x12FFFFFF;

    /** "Solid surfaces": opaque panes instead of glass, for readability and low-end speed. */
    private static boolean solid;

    private NovaTheme() { }

    static void refresh(Context context) {
        applyAccent(context.getSharedPreferences("nova_launcher", Context.MODE_PRIVATE)
                .getInt("accent_color", 0xFFFFFFFF));
        solid = context.getSharedPreferences("nova_launcher", Context.MODE_PRIVATE)
                .getBoolean("solid_surfaces", false);
    }

    static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    /** Frosted pane for always-visible chrome (blurred wallpaper behind). */
    static Drawable glass(Context context, float radiusDp) {
        return pane(context, radiusDp, GLASS_TOP, GLASS_MID, GLASS_BOTTOM, false);
    }

    static Drawable glassStrong(Context context, float radiusDp) {
        return pane(context, radiusDp, GLASS_TOP_STRONG, GLASS_MID_STRONG, GLASS_BOTTOM_STRONG, false);
    }

    /** Frosted pane for windows and sheets: blurs the NOVA screen captured just before opening. */
    static Drawable sheet(Context context, float radiusDp) {
        return pane(context, radiusDp, GLASS_TOP_STRONG, GLASS_MID_STRONG, GLASS_BOTTOM_STRONG, true);
    }

    /** Stronger pane for sheets that carry dense text over the bright home screen. */
    static Drawable panel(Context context, float radiusDp) {
        return pane(context, radiusDp, PANEL_TOP, PANEL_MID, PANEL_BOTTOM, true);
    }

    /**
     * No outline and no bevel: the pane is separated by blur, tint, light and shadow. Only panes
     * created inside the NOVA activity can show a backdrop; overlay services sit over other apps
     * that cannot be captured, so they stay tint-only.
     */
    private static Drawable pane(Context context, float radiusDp, int top, int mid, int bottom, boolean live) {
        if (solid) {
            GradientDrawable opaque = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xFF22252B, 0xFF181A1E});
            opaque.setCornerRadius(dp(context, radiusDp));
            return opaque;
        }
        boolean backdrop = context instanceof android.app.Activity;
        return new FrostedGlass.Pane(context, radiusDp, top, mid, bottom, live, backdrop);
    }

    /** Small chip/cell surface: tint + rim + a touch of gloss, for tiles and icon wells. */
    static Drawable pill(Context context, float radiusDp, int color, int strokeColor) {
        int radius = dp(context, radiusDp);
        GradientDrawable base = new GradientDrawable();
        base.setColor(color);
        base.setCornerRadius(radius);

        GradientDrawable spot = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x14FFFFFF, 0x00FFFFFF});
        spot.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        spot.setGradientRadius(Math.max(dp(context, 24), radius * 2));
        spot.setGradientCenter(0.2f, -0.15f);
        spot.setCornerRadius(radius);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{base, spot});
        layers.setPadding(0, 0, 0, 0);
        return layers;
    }

    /** Accent wash used for selected states and the island's inner glow. */
    static Drawable accentWash(Context context, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0x33FFB224, 0x22C9B79C, 0x0D000000});
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    /** Soft layered elevation; the background's rounded outline supplies the shadow shape. */
    static void elevate(View view, Context context, float elevationDp) {
        view.setElevation(dp(context, elevationDp));
        view.setClipToOutline(false);
    }
}
