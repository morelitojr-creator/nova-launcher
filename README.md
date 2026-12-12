# NOVA Launcher

A minimal Android home screen for the NOVA OS project. It is a normal app: it does **not** replace or modify Android, and you can switch back or uninstall it at any time.

**Status:** builds successfully in GitHub Actions. It has not been tested on the Vivo phone yet.

## What it does
- A button-only home screen for **Apps**, **NOVA tools**, **Controls**, **Set up navigation**, and **Home settings**.
- **Apps** opens a draggable app window at the bottom-left with the phone's launchable apps and search. Tap an app to request a medium freeform window; on Android 11 NOVA also requests freeform windowing mode. Long-press for small, medium, or large launch bounds, normal launch, and App info. If Android opens a true freeform task, use the system's window edges/controls to resize it. NOVA cannot force apps that opt out of resizing to become resizable, and Vivo may ignore freeform requests, and the Android 11 mode request uses an undocumented system option.
- **NOVA tools** opens NOVA's own Notes, Calculator, Files demo, and Help in movable/resizable windows. Notes save locally; Files is a sample list and does not read phone storage.
- **Controls** opens the control panel: flashlight (real toggle), Wi-Fi, Bluetooth, mobile data, auto-rotate, airplane mode, and a brightness slider.
- **Home settings** opens Android's own screen for choosing the default home app.

No internet permission, no accounts, no background services, no libraries.

### Control panel: what is real and what is not
Android 10+ does not let apps switch Wi-Fi, Bluetooth or mobile data on and off. Those tiles show the current state (Wi-Fi and Bluetooth) and open Android's own switch in one tap. Flashlight is a real toggle. Brightness and auto-rotate need a one-time "Modify system settings" permission that you grant yourself (the first time you use them, Android opens the page). The panel only appears on the NOVA home screen, not over other apps. Phones with unusual brightness ranges may respond differently to the slider; this is untested.

## NOVA navigation bar (optional)
A floating pill with **Back, Home, Recent apps, Notifications/quick settings**, drawn with the same line icons as the web preview. It is an Android *accessibility service*, so you turn it on yourself: tap **Set up navigation** on the home screen (or Settings → Accessibility → NOVA Navigation). Back, Home and Notifications use Android's supported accessibility actions. Recents is NOVA's own list of up to 12 apps opened from the Apps window; tap one to open it, × removes it from NOVA's list, and **Clear all** clears that list. Android does not let a regular launcher inspect or close every system task, so this is a launch history rather than a copy of Android's task cards.

While enabled, the service reapplies immersive mode when apps or windows change so NOVA's controls can cover the system status and navigation bars. The draggable glass-style navigation pill hides after 10 seconds without selected accessibility activity events and reappears when activity is detected. The service requests immersive mode again as apps/windows change, but Android or Vivo may still reveal or override system bars. The button-only home screen also requests immersive mode. Back, Home and Notifications remain Android accessibility actions; a normal launcher cannot replace Android's privileged system navigation service. Turn NOVA Navigation off in Settings → Accessibility at any time. The service does not read screen contents or typing, and the app has no internet permission.

The Android UI is a functional first pass and still needs visual polish, especially button hierarchy, spacing, and the bottom-left app window. Freeform app launches and immersive mode need checking on the actual Vivo phone.

## Get the APK (no computer tools needed)
1. On GitHub open this repo, then the **Actions** tab, then **Build APK**.
2. Open the newest run (green tick = success). If it is red, copy the error text to Claude.
3. Under **Artifacts** download `nova-launcher-debug-apk`, unzip it, and you have `app-debug.apk`.
4. Copy it to the phone and open it. Android will ask to allow installing from that source (your browser or Files app). Allow it for this one install.
5. Open **NOVA Launcher** once. Press Home and choose NOVA Launcher, then "Just once" first to try it.

## Updating
Every build is signed with the same key (kept in this repo; it is a personal debug key), so a newer APK installs **over** the old one with no uninstall and keeps your settings. The one exception is a copy installed from a build made before this key was added (version 0.2.x or older): uninstall that one once.

The home screen and accessibility overlay request immersive mode. Android may reveal system bars temporarily after an edge swipe or may ignore immersive/freeform requests on some Vivo builds.

## Go back
Press Home, pick your old launcher, or go to Settings → Apps → Default apps → Home app. To remove NOVA Launcher: Settings → Apps → NOVA Launcher → Uninstall.

## Build details
Java, Android Gradle Plugin 8.5.2, Gradle 8.7, JDK 17, compileSdk 34, minSdk 26, targetSdk 30 (Android 11, the target phone).
