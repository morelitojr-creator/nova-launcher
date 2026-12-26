# NOVA Launcher

A minimal Android home screen for the NOVA OS project. It is a normal app: it does **not** replace or modify Android, and you can switch back or uninstall it at any time.

**Status:** APKs have built in GitHub Actions. The owner's Vivo 1904 runs Android 11 / Funtouch OS 9. Installed apps can open in floating tasks, but the owner reports that their content/background can appear black. Startup modes still need on-device checking after this change.

## What it does
- A compact home screen for **Apps**, **NOVA tools**, **Controls**, and **NOVA Settings**.
- **Apps** opens a draggable app window at the bottom-left with the phone's launchable apps and search. Tap an app to request a medium freeform window; on Android 11 NOVA also requests freeform windowing mode. Long-press for small, medium, or large launch bounds, normal launch, App info, the app's own shortcuts, or **Convert to NOVA window** — which turns the chosen app into a movable, resizable NOVA floating window (drag its title, resize from the lower-right grip, expand to fill the workspace) whose *Open floating* button requests a true Android freeform task for the app itself. If Android opens a true freeform task, use the system's window edges/controls to resize it. NOVA cannot force apps that opt out of resizing to become resizable, and Vivo may ignore freeform requests, and the Android 11 mode request uses an undocumented system option.
- **NOVA Settings** contains navigation style, navigation setup, startup modes, and a landscape lock for the NOVA home screen. **Startup modes** offers Split screen, Full screen, and Movie mode. Android or Vivo can reject split-screen requests; in that case use Android's Recents screen. Full screen uses the app's normal task mode. Movie mode plays a selected local video, keeps the display awake, and hides system bars while playing; video quality depends on the file and device.
- **Motion:** NOVA uses shared easing for screen and panel transitions, app/window open/close/minimize/restore/maximize, recents, and button press feedback. Animations follow Android's global animator scale and become immediate when system animations are disabled. Drag and resize continue to follow the finger directly.
- **NOVA tools** opens NOVA's own Notes, Calculator, Files demo, and Help in movable/resizable windows. Notes save locally; Files is a sample list and does not read phone storage.
- **Quick Controls** opens a polished glass panel with flashlight, Wi-Fi, Bluetooth, mobile data, auto-rotate, airplane mode, and brightness controls.
- **Dynamic Island** is a top-center live pill for the current track, charging/battery status, and recent notification previews. Tap to cycle through available items; long-press to open the related app. Battery percentage stays visible next to music and notification items, so status does not disappear while cycling. Notification and music previews require enabling NOVA in Android's **Notification access** settings; charging and battery status work without that access. Turn on **Dynamic Island over other apps** in NOVA Settings to show the same pill over other apps instead of only on the NOVA home screen (on the home screen the overlay hides itself to avoid a duplicate). That mode needs the **Display over other apps** permission, starts again after a reboot and whenever NOVA is opened, and has a watchdog that re-attaches its window if the system drops it. A 15-minute JobScheduler safety net restarts it even if Vivo kills the process and does not offer NOVA in its Auto-start list. Music and notifications refresh every few seconds, so a track that starts after the listener connected still appears.
- **Liquid Glass theme:** every NOVA surface — dock, Dynamic Island, app drawer, Quick Controls, NOVA tool windows, Recents and the navigation pill — is a translucent pane with a top-left specular sheen, a bright rim light, a beveled inner edge and a faint bounce glow at the bottom, all sharing one light direction, radius scale and soft shadow system (`NovaTheme`). The wallpaper shows through the glass. Album art from the current track appears as a rounded thumbnail. Tapping the island expands it in place with working controls — previous, play/pause, next, open app, and cycle to the next update — which stay open while used (collapsing after 10 idle seconds) instead of cycling away.
- **Custom icon set:** charging, music, pause, notification, battery and NOVA status use hand-drawn vector icons instead of text glyphs, and Quick Controls tiles use the same line-icon language.
- **Quiet keep-alive:** a minimised, silent foreground notification keeps navigation and the island from being reaped by Funtouch; toggle it under NOVA Settings → Background. A watchdog re-attaches dropped navigation windows every few seconds.
- **Boot animation:** a short cold-start splash — sparkle pop, NOVA wordmark and a progress sweep — that fades into the home screen (tap to skip). Shown once per process start, including after a reboot.
- **App drawer:** segmented All/Recent tabs (Recent mirrors apps opened from NOVA), a live app count, icon search with an empty state, and glass icon wells on every tile; long-press still offers floating sizes, conversion to a NOVA window, and App info. NOVA tools also include an **Optimizer** mini app with RAM/battery status, a one-tap tidy (closes other NOVA windows, refreshes the island service), battery-saver shortcut, and a 30-second screen-timeout saver, plus battery health, temperature and voltage readouts.
- **Live Timer island:** start a timer from the Timer tool and it pins a live countdown into the Dynamic Island (pause/resume from the expanded island; vibration on finish). Pomodoro 25/5 cycles run on the same chip, auto-switching Focus/Break phases.
- **Island bezel merge:** after 5 idle seconds the island shrinks up into the punch-hole camera bezel as a compact pill; any update or tap brings the full island back.
- **Island notification actions:** the expanded island shows Reply (inline text field that sends through the notification's own RemoteInput action), Open, and Dismiss for the current notification; the expanded music island also gets a seek bar and the session's own custom actions (Like, Shuffle, Repeat…) as buttons.
- **Nav long-presses:** hold Home for a screenshot, Back to lock the screen, or Recents to clear NOVA's recent-apps history, on both the docked bar and the Recents panel bar.
- **Window bubbles:** minimizing a converted app window shrinks it to a draggable chat-head bubble in the workspace; tap the bubble to restore the window.
- **Keep screen awake:** optional toggle in NOVA Settings that holds the screen on while NOVA home is open (window flag only; the system timeout is untouched).
- **Icons-only modes:** an optional icons-only app grid on the home screen (above the dock), a quick names toggle in the drawer header, and the existing label-less drawer setting.
- **Live glow wallpaper** adds a slow animated blue-violet glow behind the home screen and pauses while NOVA is in the background.
- **NOVA Settings** lets you choose a four-button navigation pill or gesture navigation, enable NOVA's accessibility service, open startup modes, lock NOVA to landscape, grant Dynamic Island notification access, show/hide app names in the drawer, and control the Dynamic Island over other apps. The **Auto-start & keep alive** option opens Vivo's Auto-start page (or the battery-optimization exemption) — on Funtouch OS, NOVA must be allowed under **Auto-start** in i Manager and exempted from battery optimization, or the system will keep killing the over-apps island and its "Display over other apps" window.

No internet permission, no accounts, and no third-party libraries. The optional navigation service and notification listener require separate user-granted Android access.

### Control panel: what is real and what is not
Android 10+ does not let apps switch Wi-Fi, Bluetooth or mobile data on and off. Those tiles show the current state (Wi-Fi and Bluetooth) and open Android's own switch in one tap. Flashlight is a real toggle. Brightness and auto-rotate need a one-time "Modify system settings" permission that you grant yourself (the first time you use them, Android opens the page). The panel only appears on the NOVA home screen, not over other apps. Phones with unusual brightness ranges may respond differently to the slider; this is untested.

## NOVA navigation bar (optional)
A bottom-docked pill with **Back, Home, Recent apps, and Quick Controls**. In **NOVA Settings**, choose either the four-button bar or gesture navigation. The button bar's glass backing is non-touchable and each button is its own small bottom-edge window, so only the four buttons capture taps — touches beside the bar or in its gaps pass straight through to the app underneath. While NOVA home is in front the bar hides itself so it never covers the home dock buttons. Gesture mode uses inward edge swipes for Back, a bottom swipe up for Home, an up-and-hold for NOVA Recents, a bottom swipe down for notifications, and a horizontal bottom swipe to open Recents. Gesture mode does **not** cover the screen: each zone is a narrow strip (about 24 dp on the left and right edges and 28 dp along the bottom), so taps, scrolling and typing everywhere else still reach the app underneath. Holding the left edge then sliding sets brightness; holding the right edge sets media volume (a slim slider tracks your finger). Enable the overlay from **NOVA Settings → Set up NOVA navigation** (Android Accessibility settings). Back, Home and Notifications use Android's supported accessibility actions. Recents is NOVA's own list of up to 12 apps opened from NOVA; tap one to reopen it, × removes it, and **Clear all** clears the list. Tap empty space in the Recents overlay to close it. The overlay shows a live count, animated app cards, and per-app dismissal. Android does not let a regular launcher inspect or close every system task, so this is a launch history rather than a copy of Android's task cards.

While enabled, NOVA requests immersive mode for its accessibility overlays and retries shortly after accessibility activity and app/window transitions. The home screen also reapplies immersive mode after it resumes or regains focus, and NOVA-owned windows can extend into the display cutout on supported Android versions. The bottom-docked glass button bar hides after 10 seconds without accessibility activity. The gesture handle also fades after inactivity while its narrow gesture zones remain active. Android and Vivo may still reveal or override system bars. A normal launcher cannot set immersive flags directly on every third-party app window or replace Android's privileged System UI; this is best effort. Back, Home and Notifications use Android accessibility actions. Turn NOVA Navigation off in Settings → Accessibility at any time. The service does not inspect event text or window content, and the app has no internet permission.

If touch ever stops responding after enabling NOVA Navigation, reboot the phone (or turn the service off in Settings → Accessibility). Builds before this fix used one full-screen gesture layer that swallowed every touch; the current build keeps the gesture zones narrow so the rest of the screen stays usable.

The Android UI is a functional first pass. Some third-party apps still show black content in freeform tasks; check split-screen, gesture navigation, and Movie mode on the Vivo because OEM behavior and supported formats can differ from the emulator.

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

## For future me — DO NOT DELETE

`MEMORY_FOR_FUTURE_ME.md` in this repo root (plus its copies in
`.memory-failsafe/` and in `nova-versions/`) is the owner's continuity
memory for the agent. Read it after any lost chat. Failsafe: never
delete it during cleanup; copy first, update pointers, then remove.
