# NOVA Launcher — Claude Handoff

This file summarizes the current project state and the next fixes requested by the owner. Start by reading the current source; this handoff describes observed behavior and intent, and should not replace checking the code.

## Project

NOVA Launcher is a Java Android launcher app in `morelitojr-creator/nova-launcher`. It is an ordinary app, not a custom ROM or system launcher with platform privileges. The intended target phone is a Vivo 1904 / Vivo Y12 running Android 11 (Funtouch OS 9.0).

Current default-branch head at handoff: `7a2eb8250c5afed034d2b28e81fc7c080f80d92f`. The latest known APK is versionCode 13 / versionName 0.3.0 (GitHub Actions run [48990979553](https://github.com/morelitojr-creator/nova-launcher/actions/runs/48990979553), artifact `nova-launcher-debug-apk`). Owner has installed and tried this build.

## Product intent

The home screen should stay minimal and contain only launcher buttons. Pressing **Apps** opens a draggable app-picker window near the bottom-left, listing installed launchable apps. Selecting an app attempts to open it in an Android freeform/floating task. The phone's ordinary system status/navigation bars should be hidden where Android permits, while NOVA provides its own floating navigation controls.

The owner asked for a crystal/glass visual style. The UI is explicitly a first pass and needs substantial visual polish, especially the launcher buttons, app-picker window, window controls, spacing, and consistent glass appearance. Preserve the button-only home concept.

## Current reported bug (highest priority)

The owner reports that freeform app windows now open, but their background/content is black. They clarified this is a **black background bug**. No screenshot or logs were provided. Reproduce and diagnose before changing visuals.

Suggested investigation:
1. Compare an affected app launched from NOVA in normal mode vs freeform mode.
2. Try more than one app and note whether the black region is the whole task surface, only transparent app content, or a black area behind the app.
3. Capture logcat and inspect task/window state when launching, then check whether Vivo's window manager is honoring the requested freeform mode and bounds.
4. Check how NOVA draws/hosts its own mini-app windows separately from launching installed third-party apps; those are different mechanisms.
5. Keep a reliable normal-launch fallback when freeform mode is unsupported. Do not mistake a successful activity launch for successfully rendering a functional desktop window.

## Relevant source files

- `app/src/main/java/com/novaos/launcher/HomeActivity.java` — button-only launcher, app picker, installed-app launch requests, bounds choices and home immersive behavior.
- `app/src/main/java/com/novaos/launcher/NavService.java` — accessibility overlay with floating navigation controls, immersive reapplication, idle hiding and supported accessibility actions.
- `app/src/main/java/com/novaos/launcher/NovaWorkspace.java` — NOVA-owned mini-app/freeform workspace implementation. Distinguish these windows from real third-party Android activities.
- `app/src/main/java/com/novaos/launcher/RecentApps.java` — NOVA launch-history data for its custom Recents view.
- `app/src/main/AndroidManifest.xml` and `app/src/main/res/xml/nav_service.xml` — launcher and accessibility-service declarations.
- `README.md` — user setup and known platform limitations.

## Implemented work (merged PRs)

- [PR #1](https://github.com/morelitojr-creator/nova-launcher/pull/1): custom NOVA navigation overlay and NOVA Recents launch history.
- [PR #2](https://github.com/morelitojr-creator/nova-launcher/pull/2): NOVA-owned floating mini-app workspace.
- [PR #3](https://github.com/morelitojr-creator/nova-launcher/pull/3): bottom-left app-picker window and auto-hiding glass navigation controls.
- [PR #4](https://github.com/morelitojr-creator/nova-launcher/pull/4): button-only home layout.
- [PR #5](https://github.com/morelitojr-creator/nova-launcher/pull/5): small/medium/large launch-bound choices.
- [PR #6](https://github.com/morelitojr-creator/nova-launcher/pull/6): best-effort Android 11 freeform windowing request.

The custom Recents is a NOVA launch history, not Android's privileged system task switcher. Back, Home and notification/quick-settings controls use AccessibilityService actions. The navigation overlay needs the user to enable NOVA Navigation in Android Accessibility settings. Android/Vivo can still reveal or override system bars.

## Freeform implementation and target-device observations

The app requests launch bounds and, on Android 11, adds the undocumented framework option `android.activity.windowingMode=5` as a best-effort request. This hidden option is not a stable public API and Vivo may ignore or reject it. NOVA cannot embed arbitrary third-party app activities inside its own view hierarchy as a general-purpose container; freeform activities are still launched and rendered by Android's window manager.

The owner enabled Developer options for freeform/resizing on the Vivo. During a connected-device check, these values were observed:
- Android 11; model/device reported as `vivo 1904` / `1904`.
- `enable_freeform_support=1` (it was previously 0 and was changed with ADB).
- `force_resizable_activities=1`.
- `enable_sizecompat_freeform=1`.
- `force_desktop_mode_on_external_displays=1`.
- PackageManager did not list `android.software.freeform_window_management`; it listed picture-in-picture only among the queried windowing features.

These settings do not prove the Vivo firmware supports usable freeform windows. Recheck current source and device state before relying on them.

## Build and workflow

GitHub Actions builds the debug APK using Java, Android Gradle Plugin 8.5.2, Gradle 8.7 and JDK 17 (compileSdk 34, minSdk 26, targetSdk 30). The APK artifact is downloaded from the latest successful Actions run. Do not claim a behavior is fixed based on CI build success; the owner needs to verify the actual phone behavior.

## Next work

1. Reproduce and fix the black-background rendering issue in freeform app windows.
2. Polish the user-facing Android UI to the crystal/glass direction while retaining button-only home and the bottom-left Apps window concept.
3. Improve app-window affordances (move, resize, minimize/close where supported) and make unsupported freeform behavior clear with graceful fallback.
4. Verify immersive mode and navigation overlay behavior on the Vivo 1904, since OEM behavior can differ from emulator behavior.
