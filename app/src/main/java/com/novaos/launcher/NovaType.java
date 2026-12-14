package com.novaos.launcher;

import android.content.Context;
import android.graphics.Typeface;

/**
 * NOVA's type system. Display: Bricolage Grotesque (clock, titles). Text: Instrument Sans.
 * Numerals: JetBrains Mono. All bundled (SIL OFL), so nothing is fetched at runtime.
 * Call {@link #init} once per process; before that every accessor falls back to the system font.
 */
final class NovaType {
    private static Typeface displayMedium, displaySemi, regular, medium, semi, mono;

    private NovaType() { }

    static void init(Context context) {
        if (regular != null) return;
        Context app = context.getApplicationContext() == null ? context : context.getApplicationContext();
        try {
            displayMedium = app.getResources().getFont(R.font.bricolage_medium);
            displaySemi = app.getResources().getFont(R.font.bricolage_semibold);
            regular = app.getResources().getFont(R.font.instrument_regular);
            medium = app.getResources().getFont(R.font.instrument_medium);
            semi = app.getResources().getFont(R.font.instrument_semibold);
            mono = app.getResources().getFont(R.font.mono_medium);
        } catch (RuntimeException ignored) {
            regular = null; // keep system fallbacks
        }
    }

    private static Typeface or(Typeface face, Typeface fallback) { return face != null ? face : fallback; }

    /** Clock and other large display text. */
    static Typeface display() { return or(displayMedium, Typeface.DEFAULT); }
    /** Titles and wordmarks. */
    static Typeface title() { return or(displaySemi, Typeface.DEFAULT_BOLD); }
    static Typeface body() { return or(regular, Typeface.DEFAULT); }
    static Typeface medium() { return or(medium, Typeface.create("sans-serif-medium", Typeface.NORMAL)); }
    /** Labels, row names, buttons. */
    static Typeface strong() { return or(semi, Typeface.DEFAULT_BOLD); }
    /** Timers, calculator digits, battery readouts. */
    static Typeface mono() { return or(mono, Typeface.MONOSPACE); }
}
