# NOVA Launcher

A minimal Android home screen for the NOVA OS project. It is a normal app: it does **not** replace or modify Android, and you can switch back or uninstall it at any time.

**Status:** APKs have built in GitHub Actions. The owner's Vivo 1904 runs Android 11 / Funtouch OS 9. Installed apps can open in floating tasks, but the owner reports that their content/background can appear black. Startup modes still need on-device checking after this change.

## What it does
- A button-only home screen for **Apps**, **NOVA tools**, **Controls**, **Set up navigation**, and **Home settings**.
- **Apps** opens a draggable app window at the bottom-left with the phone's launchable apps and search. Tap an app to request a medium freeform window; on Android 11 NOVA also requests freeform windowing mode. Long-press for small, medium, or large launch bounds, normal launch, and App info. If Android opens a true freeform task, use the system's window edges/controls to resize it. NOVA cannot force apps that opt out of resizing to become resizable, and Vivo may ignore freeform requests, and the Android 11 mode request uses an undocumented system option.
- **Startup modes** opens a chooser for Split screen, Full screen, and Movie mode. Split screen asks Android to launch two selected apps into its primary and adjacent panes; Android or Vivo can reject that request, in which case use Android's Recents screen to choose Split screen. Full screen launches one selected app in Android's normal full-screen task mode; the app still controls whether its own status/navigation bars are hidden. Movie mode opens a local video through Android's built-in `VideoView`, keeps the display awake, and hides system bars while playing. Video quality depends on the selected file, decoder, and device; NOVA cannot reserve CPU/GPU time or increase the source resolution.
- **Motion:** NOVA uses shared easing for screen and panel transitions, app/window open/close/minimize/restore/maximize, recents, and button press feedback. Animations follow Android's global animator scale and become immediate when system animations are disabled. Drag and resize continue to follow the finger directly.
- **NOVA tools** opens NOVA's own Notes, Calculator, Files demo, and Help in movable/resizable windows. Notes save locally; Files is a sample list and does not read phone storage.
- **Controls** opens the control panel: flashlight (real toggle), Wi-Fi, Bluetooth, mobile data, auto-rotate, airplane mode, and a brightness slider.
- **Home settings** opens Android's own screen for choosing the default home app.

No internet permission, no accounts, no background services, no libraries.

### Control panel: what is real and what is not
Android 10+ does not let apps switch Wi-Fi, Bluetooth or mobile data on and off. Those tiles show the current state (Wi-Fi and Bluetooth) and open Android's own switch in one tap. Flashlight is a real toggle. Brightness and auto-rotate need a one-time "Modify system settings" permission that you grant yourself (the first time you use them, Android opens the page). The panel only appears on the NOVA home screen, not over other apps. Phones with unusual brightness ranges may respond differently to the slider; this is untested.

## NOVA navigation bar (optional)
A floating pill with **Back, Home, Recent apps, Notifications/quick settings**, drawn with the same line icons as the web preview. It is an Android *accessibility service*, so you turn it on yourself: tap **Set up navigation** on the home screen (or Settings → Accessibility → NOVA Navigation). Back, Home and Notifications use Android's supported accessibility actions. Recents is NOVA's own list of up to 12 apps opened from the Apps window; tap one to open it, × removes it from NOVA's list, and **Clear all** clears that list. Android does not let a regular launcher inspect or close every system task, so this is a launch history rather than a copy of Android's task cards.

While enabled, NOVA requests immersive mode for its accessibility overlays and retries shortly after accessibility activity and app/window transitions. The home screen also reapplies immersive mode after it resumes or regains focus, and NOVA-owned windows can extend into the display cutout on supported Android versions. The draggable glass-style navigation pill hides after 10 seconds without accessibility activity and reappears when activity is detected. Android and Vivo may still reveal or override system bars. A normal launcher cannot set immersive flags directly on every third-party app window or replace Android's privileged System UI; this is best effort. Back, Home and Notifications use Android accessibility actions. Turn NOVA Navigation off in Settings → Accessibility at any time. The service does not inspect event text or window content, and the app has no internet permission.

The Android UI is a functional first pass and still needs visual polish, especially button hierarchy, spacing, and the bottom-left app window. The current freeform bug is that some installed apps open in floating tasks with black content/background. Check split-screen and Movie mode on the actual Vivo because OEM behavior and supported video formats can differ from the emulator.

## Get the APK (no computer tools needed)
1. On GitHub open this repo, then the **Actions** tab, then **Build APK**.
2. Open the newest run (green tick = success). If it is red, copy the error text to Claude.
3. Under **Artifacts** download `nova-launcher-debug-apk`, unzip it, and you have `app-debug.apk`.
4. Copy it to the phone and open it. Android will ask to allow installing from that source (your browser or Files app). Allow it for this one install.
5. Open **NOVA Launcher** once. Press Home and choose NOVA Launcher, then "Just once" first to try it.

## Updating
Every build is signed with the same key (kept in this repo; it is a personal debug key), so a newer APK installs **over** the old one with no uninstall and keeps your settings. The one exception is a copy installed from a build made before this key was added (version 0.2.x or older): uninstall that one once.

NOVA reapplies immersive requests on its home screen and accessibility overlays. Android may still reveal system bars temporarily or ignore requests on some Vivo builds.

## Go back
Press Home, pick your old launcher, or go to Settings → Apps → Default apps → Home app. To remove NOVA Launcher: Settings → Apps → NOVA Launcher → Uninstall.

## Build details
Java, Android Gradle Plugin 8.5.2, Gradle 8.7, JDK 17, compileSdk 34, minSdk 26, targetSdk 30 (Android 11, the target phone).

