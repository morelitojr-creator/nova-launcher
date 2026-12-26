# NOVA Launcher — Claude Guide

> Current as of commit `0be36a0` (plus follow-up docs commits). If anything here conflicts
> with the code, trust the code and fix this file. The old `CLAUDE_HANDOFF.md` is superseded
> by this file — start here.
>
> Owner style notes: the owner writes terse, typo-heavy messages and often says "ima test it
> myself" — don't waste their time with long adb tap-throughs when they say that; install the
> build and let them test. They hate instructional UI text (hints, counts, "tap to…", success
> toasts). Keep UI copy to labels, real states and genuine errors only.
>
> Accountability (asked 2026-12-26, across sessions): the owner considers the agent a buddy
> who must hold the line on Focus. Do NOT release a focus/text lock on first ask
> ("take me out") — push back once, remind him why he armed it, and only release via
> prefs backup/restore if he insists after that. Stand-up text locks + blaring alarms
> are welcome tools. Locks themselves must survive sessions: state in prefs, boot
> reschedule, missed end-alarms ring on boot.
>
> **Failsafe memory — DO NOT DELETE:** `MEMORY_FOR_FUTURE_ME.md` (repo root) is the
> owner's continuity/buddy memory, with copies in `nova-versions/` and pointers here
> and in `README.md`. Read it after any lost chat. If it must move, copy first and
> update every pointer before removing the old location.

---

## 1. What this project is

`morelitojr-creator/nova-launcher` — a personal Android launcher ("NOVA OS" shell) in Java,
no AndroidX (framework only, except the two Shizuku client AARs). It is an **ordinary app**,
not a ROM/system launcher: no platform privileges. Everything fancy (global Back/Home,
overlay island, connectivity toggles) is achieved through the legitimate escape hatches:
AccessibilityService global actions, overlay windows, NotificationListenerService,
WRITE_SETTINGS, and optional Shizuku shell access.

Target device: **vivo 1904 (Y12), Android 11 / Funtouch OS 9.1, 720×1544, density 288dpi
(1dp = 1.8px)**, usually locked to landscape (`lock_landscape=true`). `targetSdk 30` is
deliberate (matches the phone); `minSdk 26`, `compileSdk 34`, Java 8 source compatibility.

Visual identity (redesigned, owner approved): matte graphite for lists and settings, liquid
glass only on the floating layer (island, dock, panels, windows), one signal colour (amber
`#FFB224`) used only for active state / primary action / progress. Background `#0A0B0D`,
surface `#16181C`, text `#F2F3F5`, dim `#9A9FA8`, secondary sand `#C9B79C`. Type is bundled
(SIL OFL, `licenses/`): Bricolage Grotesque (clock/titles), Instrument Sans (text),
JetBrains Mono (calculator/timer digits) via `NovaType`, loaded in `NovaApp`. The glass sweep
sheen was retired; motion has one signature moment (island morph). Settings has a
"Solid surfaces" toggle that swaps glass for opaque panes. All surfaces go through
`NovaTheme` + `FrostedGlass` (see §4). Not compiled locally by the last agent: if Gradle fails, fix forward.

Deliberate removals — **do not re-add without being asked**: floating/freeform/split-screen
app launching (normal launches only), app-size choices, "convert to NOVA window" for Android
apps, fade animations in Quick Controls/app drawer, drawer drag-to-move, black drawer
backdrop, instructional hints/counts in the UI. The owner explicitly asked for each removal;
the git history explains why (laggy slide-ins, flicker, clutter).

## 2. Build / CI / device workflow (exact)

Repo clone used by agents: `/tmp/opencode/repo-check`. Push access token:
`~/.local/share/nova-ci/pat.txt`. There is **no git credential helper**, so push with an
explicit token URL:

```bash
git push "https://x-access-token:$(cat ~/.local/share/nova-ci/pat.txt)@github.com/morelitojr-creator/nova-launcher.git" main
```

Local compile check (must pass before every push). Note the stub `R.java` — **when you add a
drawable/resource, add its id to the stub too** or javac fails locally while Gradle would pass:

```bash
cd /tmp/opencode/repo-check
rm -rf /tmp/opencode/compile-check/out && mkdir -p /tmp/opencode/compile-check/out
javac -source 8 -target 8 -Xlint:-options \
  -classpath "/tmp/opencode/android/android.jar:/tmp/opencode/shizuku-classes/api.jar:/tmp/opencode/shizuku-classes/provider.jar:/tmp/opencode/shizuku-classes/shared.jar" \
  -d /tmp/opencode/compile-check/out \
  $(find app/src/main/java -name '*.java') $(find /tmp/opencode/compile-check/stubs -name '*.java')
# expect: only the 7 known androidx-annotation warnings, no errors
```

CI: GitHub Actions "Build APK" on every push to `main`. Wait + download:

```bash
~/.local/share/nova-ci/wait_and_download_apk.sh <full-or-short-sha>
# leaves /tmp/opencode/apk-dl/artifact.zip; unzip to find app-debug.apk
```

Install (signed with the repo's fixed `debug.keystore`, so `-r` updates in place and keeps
data/prefs):

```bash
adb install -r app-debug.apk
adb shell dumpsys package com.novaos.launcher | grep -E "versionName|versionCode"
```

versionCode = `GITHUB_RUN_NUMBER`, so it always increases. Commit trailer on every commit:
`Co-Authored-By: Muse Ember 1.1 <noreply@anthropic.com>`.

Device state worth knowing (already set up on the phone; don't redo): NOVA Navigation
accessibility service enabled, DynamicIslandService notification access enabled, overlay
permission for NOVA granted, WRITE_SETTINGS granted, NOVA is default IME
(`com.novaos.launcher/.NovaImeService`), Shizuku running with access granted, nav style =
`buttons` (four-button), island overlay on, `lock_landscape=true`. Verify with:

```bash
adb shell settings get secure enabled_accessibility_services
adb shell settings get secure enabled_notification_listeners
adb shell appops get com.novaos.launcher SYSTEM_ALERT_WINDOW
adb shell run-as com.novaos.launcher cat shared_prefs/nova-navigation.xml
```

Package-visibility: `<queries>` in the manifest only asks for LAUNCHER apps and the Shizuku
package. The app has **no internet/storage/camera permissions**, by design.

## 3. Architecture map (one line per file)

| File | Role |
|---|---|
| `HomeActivity.java` | The launcher: clock/date, dock, search, app drawer, home island, settings page, QC host, movie mode pick, boot splash. Huge file; most UI lives here. |
| `QuickControls.java` | The control center panel (Home-hosted). Tile registry, handlers, editor, sliders, DND/battery-saver state. |
| `QuickControlsActivity.java` | Translucent host activity for QC over other apps. **Own task** (`taskAffinity=""`, `singleTask`) — see §11. |
| `NavService.java` | AccessibilityService: docked nav bar / gesture zones, custom Recents, reveal strip, executes NAV_COMMAND broadcasts (Back/Home/etc.), publishes `bar_hidden`. |
| `DynamicIslandService.java` | NotificationListenerService: media sessions, notification previews, timer/Pomodoro. Publishes a static `Snapshot`. |
| `IslandOverlayService.java` | The floating island over other apps (started from Settings). |
| `NovaImeService.java` | NOVA Keys keyboard (IME): glide typing, suggestions, clipboard/emoji panels, voice. |
| `VoiceActivity.java` | Mic-permission trampoline for voice typing. |
| `NovaWorkspace.java` + `Nova*Pane.java` | NOVA's own mini-app windows on the home screen (Notes, Calculator, Files, Timer, Optimizer, Help). These are *NOVA's own* apps — unrelated to launching Android apps. |
| `CalculatorEngine.java` | Calculator logic for the calc pane. |
| `NovaShizuku.java` / `NovaShellService.java` / `INovaShell.aidl` | Shizuku user-service bridge: runs explicit shell commands the user tapped for. |
| `NavGuardService.java` | Silent foreground service keeping the process alive on Funtouch. |
| `ScreenRecordService.java` | Screen recording (MediaProjection + MediaCodec video/AAC audio, MediaMuxer → MP4). Mic / playback audio / none; stop from island, notification or tile. |
| `IslandBootReceiver.java`, `IslandKeepAliveJobService.java` | Restart the overlay island after reboot / periodically. |
| `Motion.java` | All shared enter/exit/pop/press animations. **§5 is about this file.** |
| `NovaTheme.java` | Colours and drawable factories (glass panes, pills). |
| `FrostedGlass.java` | Backdrop capture + specular sweep used by `Motion` and panes. |
| `GlowWallpaperView.java` | Animated glow behind home; infinite animator. |
| `RecentApps.java` | NOVA's own recents history (launch history, **not** system tasks). Stored in `nova_launcher` prefs as newline-joined packages. |

Manifest components: `HomeActivity` (HOME+LAUNCHER, singleTask), `NavService`
(accessibility, exported with BIND permission), `DynamicIslandService` (notification
listener), `IslandOverlayService` (exported=false), `NovaImeService` (input method),
`QuickControlsActivity` (exported=false, own task), `VoiceActivity`, `NavGuardService`,
`IslandKeepAliveJobService`, `IslandBootReceiver`, `NovaFileProvider`, Shizuku provider.
Signature permission `com.novaos.launcher.permission.NAV_COMMAND` guards the island→NavService
command broadcast (see §7).

## 4. Design system

**`NovaTheme`** (colours + drawables):
- Colours: `BG #05070C`, `SURFACE #121826`, `TEXT #F4F7FC`, `DIM #9BA7BE`, `ACCENT #7AA2FF`, `ACCENT_2 #B98CFF`.
- `glass(ctx, r)` / `glassStrong` — translucent pane, tint-only backdrop.
- `sheet(ctx, r)` / `panel(ctx, r)` — stronger pane; `live=true` blurs the NOVA screen captured
  just before opening (only inside the activity; overlay services can't capture other apps).
- `pill(ctx, r, color, stroke)` — small chip/tile surface: base + radial specular spot layer.
- `accentWash(ctx, r)` — selected-state wash. `elevate(view, ctx, dp)` — soft layered shadow.
- `dp(ctx, v)` static helper (most classes also have their own private `dp(int)`).

**`FrostedGlass`**: `capture(root)` snapshots the NOVA content view before a panel/drawer
opens so panes blur live content; `sweep(view, delay)` animates a specular highlight. The
sweep is triggered *as a side effect* by `Motion.enter/pop` — it is a real perf cost on
low-end hardware and is skipped in battery-saver mode. If something feels laggy, check how
many sweeps a transition fires (opening Recents used to fire one per card — that was a bug).

**`GlowWallpaperView`**: slow 11s reversed `ValueAnimator`, LinearInterpolator. Stopped when
home is not resumed (`setActive(false)` in `onStop`) and in battery-saver mode.

### 4.1 UI redesign guide — tokens first, then components, then surfaces

Redesigns must work token-first: change the shared tokens/components below and let surfaces
inherit, instead of restyling screen-by-screen with new hardcoded values.

**Colour tokens** (single source: `NovaTheme` constants — change there):
`BG #05070C`, `SURFACE #121826` (opaque fallback), `TEXT #F4F7FC`, `DIM #9BA7BE`,
`ACCENT #7AA2FF`, `ACCENT_2 #B98CFF`. Known hardcoded accents to keep consistent when
recolouring: island icon tints (music `#9BC2FF`, timer `#7AA2FF`, charging `#FFD166`,
notification `#B98CFF`), nav button tint `#EAF7FF`, QC active tile fill `#C47AA2FF` with
`#33D7F2FF` stroke and BG-coloured text/icon, inactive tile fill `#1AFFFFFF`/stroke
`#1FFFFFFF`. IME has its own palette in `NovaImeService.applyThemeColors()` (dark/light
fg/dim/accent, key fills) plus the panel gradient arrays in `buildRoot()` — redesign both
themes together.

**Radius scale:** chips/tabs 13–19dp, tiles 18–20dp, Recents cards 24dp, island 26dp,
cards/panels 28dp, IME panel 24dp (top corners only), IME keys 11dp. Keep at most two radii
per surface. **Elevation:** dock icons 3dp, nav backing 14dp, island 16dp, drawer card 22dp,
QC card 24dp (all via `NovaTheme.elevate`, shadow shape follows the rounded background).

**Spacing scale:** use dp steps 2/3/4/6/8/10/12/14/16/20/24. Reference paddings: QC card
14/12dp portrait, 10/8dp landscape; drawer card 12/10dp; island 14/8/16/8dp; settings rows
16/13/14/13dp. Touch targets: nav buttons 52×48dp, dock icons 46dp, QC tiles 62dp portrait /
44dp landscape min-height (intrinsic height is taller — icon+text stacks), settings rows
≈46–52dp, island controls 38dp (don't go smaller).

**Typography ladder:** clock 54sp thin; boot wordmark 30sp bold (letterSpacing 0.32);
settings title 22sp bold; drawer/dialog titles 16–16.5sp bold; row names 15sp bold;
search 14.5sp; island hero 15sp bold; island title 12sp bold / detail 10sp;
QC tile 12sp bold / sub 9.5sp (landscape 10/8sp); section labels 13sp bold accent;
captions/hints 10–11sp dim. Fonts: system sans, `DEFAULT_BOLD` headings,
`sans-serif-thin` clock, `sans-serif-medium` IME keys/suggestions.

**State styling:** active = accent fill + dark text/icon; inactive = translucent white pill +
light icon; focused (QC tiles) = brighter pill via StateListDrawable in `styleTile()`;
unavailable = 0.55 alpha + honest label; busy = "Working…" + disabled; hidden-in-editor
tiles dimmed (`0x66/0x80` alpha colours). Every visual state must mirror the real feature
state (§7/§10) — that rule outranks any restyle.

### 4.2 Component recipes (reuse these, don't reinvent per screen)

- **Glass card/panel:** vertical LinearLayout + `NovaTheme.panel(ctx, 28)` + `elevate` +
  padding; call `FrostedGlass.capture(contentFrame)` before opening home-hosted panels so
  the live blur has content. Overlay-service surfaces use `glassStrong` (tint-only).
- **Pill/chip/icon button:** `NovaTheme.pill(...)` + `Motion.applyPress/applyPressSoft` +
  `contentDescription`. Dock icons: 46dp, 11dp padding, pill radius 16.
- **QC tile:** single `TextView` with top compound drawable + two-line spannable
  (bold title / dim sub). Restyle **only** in `QuickControls.styleTile()` — all 16 tiles and
  the editor follow. Tile registry (`TILES` + `iconOf/titleOf`) is the only place to add one.
- **Island:** `glassStrong(26)`, elevate 16, row = icon 26dp/art 30dp + labels column fixed
  206dp wide; expanded controls are 38dp pills with 3dp margins. **Home and overlay copies
  must be edited together.**
- **Nav bar:** separate windows per button over one non-touchable backing (never one
  fullscreen touch window). Rail geometry lives in `NavService.createButtonNavigation()`.
- **Drawer:** `panel(28)` card, segmented tabs (pill-16 container, `accentWash` selected),
  search field `glass(18)`, app wells `pill(14)` with 42dp icons.
- **Settings row:** flat fill `#1CFFFFFF` radius 20 (no elevation), custom 48×28 ToggleView
  or 20dp choice dot or chevron. Titles are keys into `TOGGLE_ROWS/STATUS_ROWS/CHOICE_ROWS`.
- **Recents card:** `glass(24)`, 76dp app icon, 17sp bold name, 36dp close pill top-end;
  swipe up dismisses, swipe down closes all.
- **IME key:** `pill(11)` — **never share one Drawable instance between views** (bounds are
  per-instance; `NovaImeService.own()` copies). Pressed = accent fill.
- **Workspace window:** `sheet(22)` chrome with min/max/close icon buttons (NovaWorkspace).

### 4.3 Iconography

All icons are vector drawables in `res/drawable/`: 24dp, viewport 24, stroke `#E8EBF2`
1.8dp round caps/joins; fills only where established (moon, battery level, sparkle).
Tint at runtime (`setTint`/`setColorFilter`) so active/inactive states recolour one asset.
New icon recipe: add the vector → add its id to the local javac R stub (§2) → reference it
from the tile registry/component. Categories: nav (back/home/recents/controls), status
(battery/bolt/bell/timer/note), transport (prev/play/pause/next/open/send/reply), QC
(wifi/bluetooth/data/airplane/moon/sun/rotate/flashlight/capture/power), keyboard
(shift/backspace/mic/clipboard/emoji/undo), window (close/min/max/grip).

### 4.4 Redesign workflow + QA checklist

1. **Tokens:** `NovaTheme` colours/radii, `Motion` press scales, shared type sizes
   (`styleTile`, settings row helper). 2. **Shared components:** `pill()`, glass/panel
   factories, `islandControlButton` (both files), QC `chip()`, dock icon helper.
3. **Surfaces in order:** home dock/clock → drawer → Quick Controls → island → nav/Recents →
   Settings → IME → workspace. Screenshot each before/after.
4. **Landscape pass is mandatory** (§6): QC sheet caps/insets, drawer compressed rows,
   IME slab, nav rail. The phone is landscape-locked by default.
5. **State-honesty + copy passes** (§7, §10): no fake toggles, no instructional text,
   keep `contentDescription`s.
6. **Motion pass** (§5): QC slides (no fades), drawer pop-up, island height/merge,
   alpha-only where already established (Settings/Recents).
7. Verify per §12. Screenshot set: home, drawer, QC compact+expanded+landscape+edit,
   island compact/expanded/merged, Recents, Settings (top+bottom), IME portrait+landscape,
   nav bar/rail over an app.

Anti-patterns that have caused real bugs here: hardcoding new colours per screen instead of
`NovaTheme`; sharing one Drawable across views; one fullscreen touch overlay; animating
WindowManager layout every frame; long tile labels (landscape tiles ≈140dp wide truncation);
renaming Settings rows without the title sets; re-adding deliberately removed things
(floating launches, drawer drag, black drawer backdrop, hint/count text, QC/drawer fades).

## 5. Animation system — how to switch/change any animation

### 5.1 `Motion.java` — the shared vocabulary

Everything shared goes through these static helpers. They all respect
`ValueAnimator.areAnimatorsEnabled()` (system animator-duration scale) and the global
battery-saver profile (below).

| Helper | What it does | Interpolator / duration handling |
|---|---|---|
| `enter(view, offsetY, startScale, delayMs, durationMs)` | alpha 0→1, translationY offset→0, scale→1 | `DecelerateInterpolator(1.6)` (`EASE_OUT`); **also fires `FrostedGlass.sweep`** |
| `exit(view, offsetY, endScale, durationMs, endAction)` | alpha→0, translationY→offset, scale→end, then `endAction` | `EASE_OUT` |
| `pop(view, startScale, delayMs, durationMs)` | alpha 0→1, scale start→1 with overshoot | `OvershootInterpolator(1.4)`; also fires sweep |
| `applyPress(view)` | StateListAnimator press feedback: pressed scale 0.95 + z 2dp / 90ms; released overshoot 2.6 / 300ms | for ordinary clickable views |
| `applyPressSoft(view)` | pressed scale 0.96, decelerate | for chips/small controls |
| `pressDown/pressUp(view)` | manual touch feedback (scale 0.9 + alpha 0.7) | for views that consume their own touches (nav pill buttons) |
| `revealRow(view, delayMs)` | `enter(view, 10dp, 0.985, delay, 210)` shorthand | rows/lists |

**Global speed switch (battery saver):** `Motion.setPowerSaver(boolean)` sets a static flag.
When on: `duration(ms)` → `max(80, ms/2)`, `delay(ms)` → `min(ms, 80)`, and FrostedGlass
sweeps are skipped entirely. Set from `QuickControls.setBatterySaver()`; applied to the home
process in `HomeActivity.applyPowerState()` (onResume + QC toggle) and in
`IslandOverlayService.onCreate()`. **Caveat:** it's process-wide static state — the overlay
service and activity share the process, but a freshly restarted process starts with it off
until one of those calls runs.

### 5.2 Recipes: switching an animation

- **Change speed of everything at once:** edit `Motion.duration()`/`delay()` (one place),
  or flip the `powerSaver` mapping. Don't hand-tune every callsite.
- **Change easing globally:** `EASE_OUT` (enter/exit/revealRow) or the `OvershootInterpolator`
  instances inside `pop()` / `applyPress()`.
- **Kill the glass sweep only:** remove/guard the two `FrostedGlass.sweep(...)` calls in
  `enter()`/`pop()` (power-saver already skips them).
- **Make one transition instant:** replace the `Motion.*` call with
  `view.animate().cancel(); view.setAlpha(1f); view.setScaleX(1f); view.setScaleY(1f);
  view.setTranslationY(0f);` + the visibility change. Always reset all four transforms —
  leftover scale/translation is the usual cause of "next animation looks broken" bugs.
- **Alpha-only fade:** `view.animate().alpha(1f).setDuration(180L).start()` with
  `setAlpha(0f)` first (Settings page, Recents open, drawer tab switch examples exist).
- **Slide:** `setTranslationY(-height)` then animate to 0 (Quick Controls), or
  `translationY(dp(28))` + scale (drawer pop). Remember to cancel on close/reopen.
- **After removing an animation**, grep the end-action: several `exit(..., endAction)` calls
  hide the view or remove it from the window manager *in the end action*. Instant versions
  must do that work synchronously (see `NavService.removeRecentsNow()`).

### 5.3 Animation catalog (where each one lives)

| Effect | Where | Values |
|---|---|---|
| QC slide-down entry | `QuickControls.open()` | translationY −(card height+4dp, fallback −360dp)→0, 340ms, Decelerate 1.6. **No alpha.** |
| QC slide-up close | `QuickControls.close()` | reverse, 200ms, Decelerate 1.4, then GONE + reset + `onClose` callback |
| QC content swap (More/Less, Edit) | `QuickControls.fadeContent()` | instant (alpha reset only) |
| QC swipe-up close | grab pill (`buildSwipeHandle()`, swipe up 24dp or tap) + activity-level tracking (`QuickControls.onDispatchTouch`, 72dp, disabled while editing or when content can scroll) | closes even mid-enter-animation |
| Drawer pop-up/pop-down | `HomeActivity.openAppDrawer()` / `closeAppDrawer()` | open: card scale 0.92→1, translationY 28dp→0, pivot bottom-center, 320ms Overshoot 1.2 — pop-up; close: reverse shrink+sink 180ms Decelerate 1.4 then GONE+reset. **No alpha either way.** Launching an app skips the close animation (instant hide). |
| Drawer open/close | `openAppDrawer`/`closeAppDrawer` | backdrop transparent; whole-drawer alpha stays 1 |
| Settings page | `buildSettingsOverlay()` / `closeSettings()` | overlay alpha 0→1 200ms in / 160ms out; rows alpha-only stagger 24ms (cap 14), 240ms |
| Dialogs | `showAnimatedDialog()` | `Motion.pop(content, 0.88, 280ms)` |
| Boot splash | `showBootAnimation()` | logo pop 520ms, wordmark/sub enters, progress scaleX 950ms delay 300, exit at 1550ms (tap skips) |
| Island morph (expand/collapse + merge/unmerge) | `animateIslandLayout()` in **both** `HomeActivity` and `IslandOverlayService` | One animator for everything: interpolates **width + height + Y/topMargin + label alpha** to the composed target (destination measured with labels in their end state). Spring-driven via `SpringInterpolator` (plain Java, no AndroidX): expand 520ms zeta 0.62 (slight overshoot), collapse 380ms zeta 0.82, merge 420ms zeta 1 (none). **Overlay two-window design (supersedes the old masking):** the island is drawn in a fixed-size, never-resized, `FLAG_NOT_TOUCHABLE` window (`islandHost`, matchparent x 420dp max); the morph animates the child's width/height/topMargin inside it. Touches come from a separate invisible window (`islandTouch`) resized over the island by `syncTouchWindow()` (untouchable while morphing) that forwards events to `island.dispatchTouchEvent`, or long-press-restores when hidden. Old note, for context: **Overlay window-resize masking:** resizing the overlay window re-centres it and for 1–2 frames shows the old buffer at the new origin (pill slides in from the side), so the pill is hidden (alpha 0) across a window grow/shrink and faded back after `waitForWindowWidth()` sees the new size. Overlay pins the window once (max size, `FLAG_NOT_TOUCHABLE`, child translated for Y) and only resizes the island view inside; home animates its layout params and holds a hardware layer while running. New rows `fadeInRow` 240ms. Guarded by `islandAnimGeneration`. **Keep home + overlay copies in sync.** |
| Island EQ bars | `syncEqualizer()` (both) | infinite reverse 440ms ValueAnimator, sine waves per bar; stopped when paused or battery-saver |
| Island control pops | `setIslandExpanded(true)` | `Motion.pop` each visible control 0.55 scale, 45ms stagger |
| Nav bar auto-hide | `NavService.hideBar` / `resetAutoHideTimer()` | exit 0.98 scale 240ms → INVISIBLE, reveal strip installed at +260ms; show = `Motion.enter` 180ms. Delay from `autohide_ms` pref clamped 5–10s (0 = off) |
| Gesture hint pill | `showGestureHint()`/`hideGestureHint` | reset visible, `Motion.exit` 0.92 after 8s |
| Recents open/close | `NavService.toggleRecents()` / `removeRecentsNow()` | open alpha 160ms; cards alpha 180ms stagger 28ms/card; **close instant** (see §11) |
| Nav pill press | `Motion.applyPress` on docked buttons + `pressDown/Up` in `add()` | scale feedback |
| IME key press | `NovaImeService.pressVisual()` | scale 0.93, 80ms; shift icon overshoot; panel switch `Motion.enter` 190ms; row flash alpha stagger |
| Workspace windows | `NovaWorkspace` | many `Motion.*` calls (26) — grep before touching |
| Glow wallpaper | `GlowWallpaperView.setActive()` | infinite 11s reverse, LinearInterpolator |

**Generation-counter pattern** (island morph): every new animation increments a
generation int; end actions check `if (generation != islandAnimGeneration) return;`. Copy this
pattern for any interruptible height/position animation — stale end actions hiding rows are a
recurring bug class here.

**Custom `animate()` calls don't check `areAnimatorsEnabled()`** — only `Motion` helpers do.
If adding a raw `ValueAnimator`, follow the island/QC examples and cancel previous animators
on the same property first.

## 6. Layout system

Conventions: every class has its own `dp(int)` via `TypedValue.applyDimension` (device
288dpi ⇒ 1dp≈1.8px; screen = 400×858dp landscape, 400×858dp portrait swapped). Orientation
checks: `QuickControls.isLandscape()` (Configuration), inline `Configuration.ORIENTATION_LANDSCAPE`
checks in HomeActivity/NovaImeService, and `screenWidth > screenHeight` in `NavService`
(rebuilt on `onConfigurationChanged`). `lock_landscape` pref forces HomeActivity landscape.

| Surface | Portrait | Landscape |
|---|---|---|
| Quick Controls | MATCH_PARENT width, wrap height; outer ScrollView scrolls; compact redesign: **4-col tiles**, 56dp min-height, 20dp icons, 10.5/8.5sp text (empty sub = title only), radius-16 pills, 3dp gaps; sliders are one 96dp-label + bar line each, stacked under the tiles | Bounded sheet: width ≤460dp (minus rail insets), **wraps its content** up to a 300dp cap (`MaxHeightScrollView` then scrolls), centered in the rail-safe area, **flush top (topInset=0)**; same 4-col tiles at 48dp min-height, 18dp icons; sliders stacked under the tiles (no side-by-side column) |
| App drawer | card ≤360dp wide, ≤480dp tall | card ≤520dp wide, ≤420dp tall (further capped by screen−120dp); title bar 36dp (vs 44), tabs/search rows shorter; centered horizontally, sits above dock; height formula in `buildAppDrawer` |
| Dynamic Island | top-center, `topMargin = cutoutTop()+6dp`; merged pill *into* the bezel (`topMargin=(cutout−44dp)/2`) | same (overlay/service identical) |
| Nav bar | centered bottom pill, glass backing non-touchable + per-button windows | vertical side rail: right by default (`nav_side` pref flips), buttons stacked bottom-up *inside* the glass backing (positions derived from `screenWidth/totalW` + `Gravity.BOTTOM|LEFT` — see the long comment in `createButtonNavigation`; DisplayMetrics excludes nav insets, END gravity does not) |
| Gesture nav | bottom strip 28dp + edge strips 24dp, each its own tiny window (never one fullscreen overlay) | same zones |
| Recents | fullscreen overlay; horizontal cards `min(240dp, max(190dp, screenW−64dp))` wide, full height; nav pill at bottom only in button styles | same |
| NOVA Keys IME | full-width panel, rounded top corners only | centred slab ≤520dp / 60% width, shorter keys (`kh()` ×0.56); root frame painted with panel base colour so side gaps aren't black |
| Settings | fullscreen page, 16dp side padding, scroll list | same |

Safe areas: `cutoutTop()` (max window metrics displayCutout inset, API 30+) in HomeActivity,
QuickControls, IslandOverlayService. QC side insets: 76dp on the nav-rail side so the sheet
never goes under the rail. Panels use `setFitsSystemWindows(true)` + immersive flags in
NavService (`immersiveFlags()` + WindowInsetsController on API 30+).

## 7. Feature inventory

### Home (`HomeActivity`)
Clock/date (system TextClock), dock (Apps / NOVA tools / Controls / Settings), search field
(filters drawer; Enter launches first match), optional home icons grid (`home_icons` pref),
swipe-down from header or at-top list opens Quick Controls, boot splash once per process.
Back handling: closes settings overlay → movie dialog → drawer → workspace → QC → clears search.

### App drawer
All-apps / Recent tabs (Recent = `RecentApps` history), search filter, app-name toggle
(icon in titlebar, `show_app_names` pref), empty state. **Tap = normal launch** (closes
drawer first, records recent). Long-press menu: App info, Uninstall, app shortcuts.
App list is **cached in memory** (`cachedApps` static): first load queries PackageManager on
the IO executor; later `onStart` calls reuse the cache instantly; package add/remove/replace
broadcasts force a reload (`loadApps(true)`).

### Android app launching (current, deliberate)
Opens use `ActivityOptions.makeClipRevealAnimation` from the tapped icon (`launchOptions()`), still a normal launch.
`launch(e)` only: `ACTION_MAIN + CATEGORY_LAUNCHER + NEW_TASK | RESET_TASK_IF_NEEDED`,
records the recent, toasts **only on failure**. No freeform/split/bounds, no size toasts, no
`NovaShizuku.launchFloating` (removed), no float-target retry prefs are written anymore
(`NavService.checkFloatingFullscreen` still exists but nothing sets `float_target_*` now —
dead but harmless; remove only if asked). Movie mode (video file picker → fullscreen
VideoView, island/movie overlay suppressed) is the one remaining "startup mode".

### Dynamic Island (home copy + `IslandOverlayService`)
Kinds resolved in `resolveIslandKind`: recording → timer → music → charging → notification → battery
(cycle button/swipe rotates when collapsed). Expanded rows: music hero art/title/lyrics/EQ/seek
bar + session custom actions; notification reply (inline RemoteInput) / dismiss; media
transport prev/play-pause/next; **Stop** button (stops a screen recording, or cancels timer *and* Pomodoro);
Open-app; cycle sparkle; **Quick Controls button**; nav row (Back/Home/Recents) shown only
when the docked bar is hidden (`navSurfaceHidden()` = service ready + `bar_hidden`).
Compact pill detail rules: timer compact shows only phase/running (no cycle, no battery);
music/notification compact have no battery suffix; **expanded** keeps full detail
(cycle + battery status). Long-press hides island (`island_hidden` pref; long-press top strip
restores). Tap toggles expand; merged pill tap unmerges. **Swipe sideways** cycles remembered
notifications (`DynamicIslandService.cycleNotification`) else cycles kinds; **swipe down**
opens Quick Controls. Keyboard collapse: while IME is up, island collapses (expands off +
unmerges) if `island_keyboard_collapse` is on — Home via global-layout visible-frame check,
overlay via layout listener + IME insets + IMM height fallback + per-render check, because
overlay windows aren't resized by the IME.

### `DynamicIslandService` snapshot
Static `latest` Snapshot (music title/detail/pkg/playing/art/position/duration/meta/lyrics,
seek fraction, custom action labels; notification title/detail/pkg/count/canReply; timer
label/running; pomodoro label). `publish()` rebuilds it; `sameAs()` suppresses no-change
broadcasts. Notifications: LinkedHashMap (≤40), `selectedNoticeKey` = shown preview (newest
post selects itself; `cycleNotification(delta)` moves selection with floorMod; removed
selection falls back to newest). Reply/dismiss act on the *shown* notice (`latestNoticeKey` /
`replyAction` set in `publish()`). Timer ops (`set/pause/resume/cancelTimer`,
`cancelPomodoro`) broadcast + `refreshNow()` so the island updates immediately. Media: polls
every 3s (6s in battery saver) + session callbacks; anti-flicker stable-playing logic — don't
simplify it away.

### Navigation (`NavService`, accessibility)
Styles (`nova-navigation` prefs): `buttons3` (default, Back/Home/Recents), `buttons`
(+ Controls/notifications button), `gestures`. Docked bar: non-touchable glass backing +
one tiny window per button at the bottom edge (taps beside fall through). Auto-hide after
5/8/10s or off (`autohide_ms`, default 8000) with a 30dp reveal strip at the bottom edge
while hidden; bar hides itself entirely while NOVA home is visible (`home_visible` pref).
Long-presses: Back→lock screen, Home→screenshot, Recents→clear history.
Gestures: edge inward = Back; bottom up = Recents; bottom down = notifications; bottom
sideways = Recents; edge hold >350ms then slide = brightness (left) / volume (right) with
edge slider pills. Watchdog re-attaches dropped windows every 5s (Funtouch reclaims them).
**Command bridge:** island/QC cannot do system Back/Home, so they broadcast
`ACTION_NAV_COMMAND` with extra `nav_action` ∈ back/home/recents/notifications/screenshot/
power/quick_controls, guarded by the **signature** permission
`com.novaos.launcher.permission.NAV_COMMAND` (manifest + `uses-permission`). NavService
executes `performGlobalAction(...)` / `toggleRecents()` / launches `QuickControlsActivity`.
It publishes `bar_hidden` + `nav_service_ready` prefs and `ACTION_NAV_STATE` broadcasts
whenever visibility changes; the island and QC read them.

### Recents (custom — not Android tasks)
`toggleRecents()` fullscreen overlay: wallpaper bg, horizontal glass cards (icon, name,
close ×, swipe-up dismiss+stop, tap opens preserving task state via plain `NEW_TASK`)
— swipe **down** anywhere closes. Bottom nav pill **mirrors the active style**
(3 / 4 / none-in-gesture) — don't hardcode 4. Clear-all button. Close is instant +
single-shot (see §11); the per-event accessibility churn is suppressed while it's up.

### Quick Controls (`QuickControls` + `QuickControlsActivity`)
Tile registry (`TILES`, 17 tiles). Compact = first 8 visible; expanded = all; Edit mode:
reorder ↑↓, show/hide, restore defaults — all persisted (`qc_order`, `qc_hidden`,
`qc_expanded` in `nova_launcher`). Tiles are focusable with content descriptions; busy tiles
show "Working…" and disable; unavailable tiles dim to 55%.

| Tile | Real handler | Without capability |
|---|---|---|
| Wi-Fi | `WifiManager.setWifiEnabled` (no-op ≥Android 10) → Shizuku `svc wifi enable/disable` | "Shortcut" label → internet panel |
| Bluetooth | `BluetoothAdapter.enable/disable` (legacy `BLUETOOTH_ADMIN` ≤API30) → Shizuku `cmd bluetooth_manager` | Bluetooth settings |
| Mobile data | Shizuku `svc data` | "Shortcut" → internet panel |
| Airplane | Shizuku `cmd connectivity airplane-mode` (fallback: settings+broadcast) | "Shortcut" → airplane settings |
| Dark mode | Shizuku `cmd uimode night yes/no` (system theme only; NOVA keeps its glass identity) | "Shortcut" → display settings |
| Auto brightness | `Settings.System.SCREEN_BRIGHTNESS_MODE` auto/manual (needs WRITE_SETTINGS) | asks once on slider release |
| Auto-rotate | `ACCELEROMETER_ROTATION` | — |
| Flashlight | `CameraManager.setTorchMode` + torch callback state | "Unavailable" if no torch |
| Brightness slider | `SCREEN_BRIGHTNESS` 10..255 (permission asked **once on release**, not per drag tick) | note explains |
| Volume slider | `AudioManager` MUSIC stream | — |
| Screenshot / Power / Notifications | NavService commands (panel closes first so it isn't captured) | dimmed "Needs NOVA nav" → accessibility settings |
| Screen record | audio picker (Microphone / Phone audio / No audio) → `RECORD_AUDIO` if needed → system projection consent → `ScreenRecordService` (MediaProjection + MediaCodec video/AAC, muxed MP4 in `Movies/NOVA` via MediaStore). Tapping while recording stops it. | mic denied → error toast; no consent → nothing starts |
| Do Not Disturb (**NOVA**) | suppresses island notification previews + timer vibration; alarms/calls pass | labelled "· NOVA" |
| Battery Saver (**NOVA profile**) | Motion half-duration/no sweeps, glow off, EQ off, island/media polling halved | labelled "· NOVA"; not the system battery saver |
| Dynamic Island | toggles `island_hidden` pref + state broadcast | — |
| NOVA settings / Date & time | shortcuts | — |

Opened from: home dock, home swipe-down, island Controls button, island swipe-down
(over apps via NavService route, §11). Closed by: ✕, tap outside, grab-pill swipe-up/tap,
global swipe-up (activity dispatch), Back.

### NOVA tools workspace (`NovaWorkspace`)
Floating mini-app windows *inside* home launched from the Tools dock button: Notes (autosave),
Calculator, Files (via `NovaFileProvider`, read-only), Timer/Pomodoro controls, Optimizer
(task-manager: with Shizuku it samples `ps`/`/proc/meminfo` every 1 s for per-app and system RAM; per-app Stop, Disable permanently or for 15 min/1 h/4 h via `pm disable-user` + a detached `sleep; pm enable`, Disabled tab to re-enable, timers re-checked on open; screen-timeout toggle), Help. Windows use a desktop frame: flat 8dp window, 34dp titlebar with square caption buttons (red close), drag/double-tap to maximize, drag to top edge maximizes, to side edges half-snaps, resize from all edges/corners, taskbar with running markers.
These are NOVA's own panes — the "no floating windows" rule applies to *Android apps*, not this.

TabCast (`NovaTabCastPane`, id `tabcast`): receiver for the user's TabCast Chrome extension. A WebView
serving `assets/tabcast/` from the private origin `https://tabcast.nova.invalid/` (no hosted page);
PeerJS signaling + WebRTC. The sender extension lives in `tabcast-extension/` (v1.3+: keeps capture and re-dials with backoff after a sudden cut).
The WebView lives in `TabCastService` (foreground service, like the music
embed): sized over the pane while visible, parked offscreen at full size otherwise (never load it at
1x1 - Chromium locks in that viewport scale and renders super-zoomed), so minimizing,
closing the window, or leaving NOVA keeps the stream playing in the background. Only the in-page
Disconnect or the service notification's Disconnect tears it down (no overlay permission = embedded
foreground-only fallback in the pane). Fail-safe reconnect: `app.js` retries signaling with backoff,
and a sudden cut (data/media close, ICE `failed`, dead ICE >8 s) keeps trust persisted in
localStorage so the sender's next hello is auto-accepted; the service watchdog polls
`__tabcastHealth` every 4 s and calls `__tabCastRecover` when signaling/media/audio look dead.

### NOVA Keys (`NovaImeService`)
Glide typing (spatial dictionary decode), suggestions from bundled EN+Taglish wordlist +
learned words (persisted in `nova_keys`), auto-correct on space, clipboard history panel,
emoji panel (4 categories + recents), undo, voice typing (system SpeechRecognizer via
`VoiceActivity` permission trampoline), symbols mode, shift/caps. Password fields: no
suggestions/learning/clipboard saving. Theme follows system night mode. Landscape slab rules
in §6; side gaps are painted with the keyboard base colour (not black).

### Settings page (in HomeActivity)
Sections NAVIGATION / BACKGROUND / STARTUP MODES (Movie mode only) / DYNAMIC ISLAND /
KEYBOARD / APP DRAWER / DISPLAY. Rows are built by `addSettingsOption(title, detail, selected,
action)`: **empty detail hides the second line entirely**. Rendering depends on exact title
strings in `TOGGLE_ROWS` / `STATUS_ROWS` / `CHOICE_ROWS` — renaming a row without updating
those sets silently changes its control type. Status rows (permissions) don't flip their
switch optimistically; they re-read real state on resume (`rebuildSettings()`).

## 8. State & preferences map

| Prefs file | Keys | Notes |
|---|---|---|
| `nova_launcher` | island: `island_hidden`, `island_keyboard_collapse` (default true), `island_overlay_on`; timer: `timer_end`, `timer_remaining`, `timer_running`, `pomodoro_active/phase/cycle`; QC: `qc_order`, `qc_hidden`, `qc_expanded`, `nova_dnd`, `nova_battery_saver`; misc: `keep_awake`, `home_icons`, `show_app_names`, `lock_landscape`, `recent_packages` | Shared by HomeActivity, IslandOverlayService, DynamicIslandService, QuickControls. `IslandOverlayService.PREFS/KEY_OVERLAY_ON` constants point here. |
| `nova-navigation` | `style` (`buttons3`/`buttons`/`gestures`), `autohide_ms`, `nav_side`, `home_visible`, `bar_hidden`, `nav_service_ready`, legacy `x`/`y` | `bar_hidden`/`nav_service_ready` are **published by NavService**; island/QC only read them. |
| `nova_keys` | clipboard history, emoji recents, `learn.*` counts | IME only. |
| NavGuard prefs (`NavGuardService.PREFS`) | `keep_alive_on` | Foreground keep-alive toggle. |

In-memory statics that matter: `Motion.powerSaver` (process-wide), `HomeActivity.cachedApps`,
`DynamicIslandService.latest/instance` (+ `selectedNoticeKey` on the instance),
`IslandOverlayService.instance/homeVisible/movieMode/running`. Two island implementations
(home + overlay) must stay behaviourally in sync — most island changes need editing **both**
`HomeActivity` and `IslandOverlayService` (the files are near-mirrors by design).

## 9. Permissions & platform limits (know before promising features)

- `SYSTEM_ALERT_WINDOW` (island overlay), `WRITE_SETTINGS` (brightness/rotation/auto-brightness),
  `ACCESS_WIFI_STATE`/`BLUETOOTH`(+admin ≤30), `MODIFY_AUDIO_SETTINGS`, `KILL_BACKGROUND_PROCESSES`,
  `VIBRATE`, `RECORD_AUDIO` (voice), `FOREGROUND_SERVICE`, boot/battery-opt exemptions.
- Accessibility: `canRetrieveWindowContent=false` in `nav_service.xml` — deliberate; NavService
  uses events only as window/activity signals and never reads screen content.
- targetSdk 30 ⇒ startActivity from background, exported flags and receiver-flag rules are the
  Android 11 behaviour. Accessibility services are system-bound and BAL-exempt; plain app
  services are not — that's why over-apps launches route through NavService.
- Funtouch kills background work aggressively: needs Auto-start whitelist + battery-opt
  exemption (Settings rows exist for both), plus `NavGuardService` foreground keep-alive,
  island watchdog (5s re-attach), keep-alive JobService (15min), boot receiver.

## 10. Copy rules (owner preference)

No instructional text in the UI: no hints ("tap to…", "hold for…"), no counts ("39 apps"),
no panel titles that repeat the obvious, no success toasts. Keep: labels, live state
(`On`, `73%`, `Working…`, `Shortcut`, `Permission needed`), genuine errors. `contentDescription`s
stay (accessibility) even when visible text is gone. If you add a toast, expect it to be removed.

## 11. Gotchas / do-not-break list

1. **`QuickControlsActivity` must keep its own task** (`taskAffinity=""` + `singleTask`).
   Without it, it joins the home task on top of HomeActivity and the launcher appears stuck
   ("can't go to launcher") — this actually happened; process was alive, Home was underneath.
2. **Recents close is instant.** The previous fade-out + 300ms safety-remove + double immersive
   reapply + per-event bar-timer resets made it flicker in/out. Don't reintroduce async close
   stacks; `removeRecentsNow()` is the single-shot path, and accessibility events are ignored
   while Recents is up.
3. **Island height/merge animations are duplicated** in HomeActivity and IslandOverlayService
   with generation guards. Change both or neither; keep the pin-window-once trick (animating
   WindowManager layout per frame is what made it laggy historically).
4. **Settings row titles are keys** into `TOGGLE_ROWS`/`STATUS_ROWS`/`CHOICE_ROWS`. Rename =
   update the sets.
5. **`publish()` `sameAs()` suppression**: if a snapshot field matters visually, it must be in
   `Snapshot` + `sameAs()`, or the island won't re-render.
6. **Motion sweeps are expensive**: `Motion.enter/pop` fire `FrostedGlass.sweep`. Opening
   Recents once fired one per card (laggy exit). Fade-only via `view.animate().alpha(...)`
   for lists/cards.
7. **Drawer launch path**: `launch()` closes the drawer instantly before `startActivity`
   (cancel + GONE + alpha reset) so no half-faded drawer lingers behind the app.
8. **R stub**: local javac needs new resource ids added to
   `/tmp/opencode/compile-check/stubs/com/novaos/launcher/R.java`.
9. **Signing**: fixed `debug.keystore` in-repo — never rotate, or `adb install -r` breaks.
10. **Timer changes broadcast + `refreshNow()`** (`broadcastTimerChanged`): island reads the
    static snapshot, so prefs-only changes don't show until a publish happens.
11. **QC over-apps launch route**: island → `NavService.sendCommand(NAV_QUICK_CONTROLS)` →
    NavService starts `QuickControlsActivity`. Direct service starts get BAL-blocked.
12. **Drawer is not draggable** (title touch handler removed on purpose) and its backdrop is
    transparent. Don't re-add either without asking.

## 12. Verification checklist (per change)

1. Local javac compile check (§2) — zero errors.
2. Push to `main`, wait for CI success with the helper script.
3. `adb install -r` the downloaded APK; confirm versionCode bumped.
4. Smoke-test the touched surface on device (owner permitting): home → drawer open/pop →
   launch an app (normal, no toast) → back; island expand/collapse/merge/swipe; QC open
   (slide-down), tiles that should work, swipe-up close; Recents open/close (no flicker);
   keyboard open in landscape (no black sides, island collapses if setting on).
5. If the owner says "ima test it myself", install and stop there.

## 13. Recent history (newest first, for context)

- `0be36a0` QC own-task fix (launcher "stuck" bug above).
- `39403ad` Drawer pop-up + full-height QC slide-down.
- `7656e7f` No fades in QC/drawer; QC over-apps routed via NavService.
- `0f16ded` Recents close-flicker fix (instant single-shot close).
- `e406dec` Recents matches nav style + swipe-down close; drawer top-down fades (later removed);
  in-memory app cache.
- `6572c78` QC anywhere (island button/swipe) + shade slide; Recents fade-only; settings fades.
- `1f32d00` Drawer pinned, no black backdrop; QC flush top.
- `0bf9cf3` Clean launches (normal only), quieter Settings/QC/drawer, island Stop + swipe-cycle
  notifications + compact-detail rules, landscape IME side gaps.
- `e280d3e` Compact landscape tiles fit the sheet.
- `8f8085f` Bounded landscape QC sheet; Auto-brightness/Notifications/Island tiles finished.
- `d9158b0` Brightness permission asked once on release.
- `b7b2adc` Step 5: island nav row via NavService broadcast bridge + overlay keyboard collapse.
- `1e77877` "Island while typing" setting. (Earlier: nav overhaul steps 1–4, island merge,
  recents stagger, landscape rail — see git log.)

## 14. Self-update (OTA, no USB)

- CI publishes each main build; `scripts/publish_update.py` (host-side, PAT
  contents-write) uploads `nova-launcher.apk` + `version.json` (versionCode =
  workflow run number) to the rolling `latest` GitHub release. Moving this
  into CI needs a workflow-scoped token to commit workflow changes.
- `NovaUpdater` checks `releases/download/latest/version.json` on launcher
  start (6h throttle), auto-downloads a newer APK to `cache/updates/`,
  verifies package + versionCode, notifies, and Settings > Updates shows
  the real state (Checking… / Downloading N% / Version N ready to install /
  Up to date / Update failed). Tap hands the file to the system installer
  via `UpdateApkProvider`; the unknown-apps grant is a one-time manual step.
- Bootstrap: builds before the updater existed cannot self-update; install
  the first updater build via adb once, after that everything is OTA.
