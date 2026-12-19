package com.novaos.launcher;

/** Lite build flag. Same features as full NOVA (launcher, keyboard, tools);
 *  Lite differs by applicationId (com.novaos.lite) so it installs side-by-side
 *  with the main app. Only current effect: the QuickControls settings tile is
 *  labelled "Setup" instead of "Launcher". */
final class Lite {
    static final boolean ON = true;

    private Lite() { }
}
