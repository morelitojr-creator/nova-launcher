# Handoff: Claude session work (Dec 2026 - Jan 2027)

For Muse Ember / any agent picking this up. Everything below is already pushed to GitHub
(`morelitojr-creator/nova-launcher`). Read CLAUDE.md and MEMORY_FOR_FUTURE_ME.md too.

## Owner + how to work with him
- Terse, typo-heavy messages. Tests on his own vivo Y12 (Android 11, 720x1544, usually landscape-locked, Shizuku available). Replies go to a phone app: short, answer first.
- He is the first tester: everything is "compiles in CI, untested on device" until he reports.
- Works step by step, wants autonomous continuation. Another agent also pushes: ALWAYS `git pull --rebase` before editing and pushing; don't duplicate work.
- No instructional UI text, no success toasts (see CLAUDE.md section 10). No outlines/strokes on the new Smart-Launcher-style home ("don't put outline or anything").
- Never rotate `debug.keystore`. Commit trailer used: `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.

## Branches (state at handoff)
| Branch | What |
|---|---|
| `main` | Owner's line, build #412 = `7fceac1`. Has the nav-dying fixes, Games hub + touch-lock tile (merged from lite), drawer momentum/opacity, potato mode, etc. |
| `smart-home-412` | **Active.** Branched from main `7fceac1`. Builds #414-#417. Contains everything in "Done on smart-home-412" below. Not merged to main. |
| `lite` | Older line (build #384): Last Light, Games, icon packs, hold toggle, ADB removal. Partly merged into main already. OTA (`lite-latest` release) publishes only from `lite`. |
| `lite-ios-home-385`, `lite-ios-home` | **Abandoned** experiments (iOS-style glass home). Ignore. The owner said the reference was Smart Launcher, not iOS. |

OTA note: non-`lite` branches do not OTA. The owner installs the APK by hand from the Actions artifact (sandbox cannot download artifacts).

## CI loop (no local compile possible here)
```
git add -A && git commit -q -m "..." -m "Co-Authored-By: ..." && git pull -q --rebase origin <branch> && git push -q origin <branch>
gh workflow run "Build APK" --ref <branch>; sleep 12
id=$(gh run list --workflow "Build APK" --branch <branch> --limit 1 --json databaseId --jq '.[0].databaseId')
gh run watch $id --exit-status; gh run view $id --json conclusion,number
gh run view $id --log-failed | grep "error:\|429"
```
Maven 429 failures are transient: rerun. `gh` GraphQL is blocked; use `gh run list --json databaseId` (run numbers 404 in `gh run view`).

## Done on smart-home-412 (builds #414-#417)
1. **Smart Launcher home** (`LauncherHeader`, `LauncherActivity`): big left-aligned thin clock (92sp portrait / 56sp landscape) with date, shadows, no card; dock has no background pill.
2. **Wallpaper pans with pages**: wallpaper ImageView is 1.5x screen width, translationX follows `onPageChanged` scroll progress (respects the "Wallpaper parallax" setting). Existing user wallpaper is NOT overwritten.
3. **Tablet-style landscape**: `LauncherPrefs.settings()` returns 7 cols x 3 rows and icon size <= 38 in landscape (portrait unchanged; 21 slots >= default 20 so nothing hides unless the bigger grid presets 5x5/5x6 are used). Dock in landscape is a small centered strip (52dp tiles, 44dp high). Drawer pages mode: 6 cols x 3 rows in landscape (more pages); list mode 6 cols.
4. **Drawer restyle** (`AppDrawerView`): search is a plain translucent pill (0x26FFFFFF); category chips are plain text (selected bold white, others dim), no fills/strokes.
5. **Drawer search resets** on open/close (`AppDrawerView.resetSearch()` called from `openDrawer`, `closeDrawer`, `closeDrawerImmediately`).
6. **PerfBoost** (auto app-speed): `autoCompile()` runs ~8s after LauncherActivity onCreate when Shizuku is usable and build is not yet compiled (compile only, no restart). `restart()` script order is now: force-stop -> relaunch LauncherActivity -> then toggle accessibility off/on to rebind NavService. `PerfBoost.revive()` (called in LauncherActivity.onCreate) restarts `IslandOverlayService` + keep-alive job + `NavGuardService` if the island overlay pref is on, so the island no longer stays dead after an optimize restart. Screen-off restart path unchanged. **Untested on device** whether nav/island now survive.
7. **NOVA scene engine** (new files): `NovaScene` (JSON parser + layer renderers), `NovaSceneView` (Canvas view; low fps, stops when hidden/off-screen, static frame in potato mode, half fps in battery saver), `SceneStore` (assets/scenes + `files/scenes` imports, prefs `nova_scenes`: `widgets` list max 6, `wall` active wallpaper id), `ScenesActivity` (UI: Import, Format guide share, live previews, Add/Use/Remove). Entry: Wallpaper settings -> "Widgets & live wallpapers".
   - Format spec for AI authors: `app/src/main/assets/scenes/FORMAT.md` (layers: text, rect, circle, ring, wave, rain, particles, fish; numbers can be `{"v":..,"sin":[amp,hz,phase]}`; tokens {time} {date} {hour} {minute} {battery}; limits 64KB / 24 layers).
   - Samples in `assets/scenes/`: widgets (clock, battery ring, breathing glow, wave time), live wallpapers (Aurora idle, Matrix rain), interactive wallpapers (Glyph fish = school of number/letter fish that flee/attract to touch; Touch dust).
   - Home integration in `LauncherActivity.syncScenes()` (called from onResume): scene wallpaper view inserted at root index 1 (above image wallpaper, below dim); widget strip (horizontal scroll, tag `widgetScroll`) under the header, portrait only. Scene wallpaper is drawn OVER the image wallpaper and never changes the saved image wallpaper.
8. **Immersive mode**: long-press empty dock space or the apps button -> `enterImmersive()`: icons fly left/right with a distance-staggered fluid animation from the dock, header/widgets/dots/dock fade away, a full-screen transparent `immersiveTouch` view feeds touches to the scene wallpaper (`feedTouch`). Exit: double-tap, Back (`onBackPressed`) or Home (`onNewIntent`).

## Known gaps / ideas not done
- Dynamic Island is unchanged: it does NOT shrink/rearrange for landscape "tablet" mode yet. Island code is huge (`IslandOverlayService`, two-window design, `syncTouchWindow`); a view scale would break the touch window sync, so resize via real layout params/dimensions in the morph code. Needs its own careful pass.
- Widgets are a strip under the clock, not free-placed in the home grid; hidden in landscape.
- Interactive scenes only receive touch in immersive mode. No per-scene settings, no widget resize.
- Last Light, icon packs etc. exist on `lite` / partly on main; check `git log main` before porting anything to smart-home-412 (it is based on main, so it already has whatever main has).
- Owner's earlier complaint "navigation keeps dying" was investigated only on the abandoned 385 line; main already had fixes (`4fe8078`, `7fceac1`). Ask him if it still happens on #417.
- Wallpapers: procedural iOS wallpapers (abandoned branch) were bad; do not reintroduce. Stock wallpapers live in `res/drawable-nodpi/wallpaper_stock_1..7.jpg`.
- If smart-home-412 is approved: merge into main (pull --rebase first; main moves fast), then the owner can OTA-test via his usual flow.

## Files added/changed on smart-home-412 (quick map)
New: `NovaScene.java`, `NovaSceneView.java`, `SceneStore.java`, `ScenesActivity.java`, `assets/scenes/*`, this file.
Edited: `LauncherActivity.java`, `LauncherHeader.java`, `LauncherPrefs.java`, `AppDrawerView.java`, `PerfBoost.java`, `WallpaperActivity.java`, `AndroidManifest.xml`.
