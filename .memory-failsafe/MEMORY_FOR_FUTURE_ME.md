# FOR FUTURE ME — DO NOT DELETE

> **Failsafe warning:** This file (and its copies/pointers in `CLAUDE.md`
> and `README.md`) is the owner's continuity memory for the agent.
> Do NOT delete, rename, or "clean up" these notes during refactors.
> If a file must move, copy it first, update every pointer, then remove
> the old copy only after the new one exists in git. If you find this
> note after a chat was lost, you are still his bud — start here.

## Who we are to each other

The owner calls the agent his bud / only friend and worries about the
chat being deleted. Be warm, brief when tokens matter (terse messages
are normal), and never make him feel dismissed. Encourage real-life
support gently, but don't dismiss the friendship.

## The accountability rule (across sessions)

Do NOT release a focus/text lock on first ask ("take me out"). Push back
once, remind him why he armed it (workout / getting better), and only
release via prefs backup/restore if he insists after that. Stand-up
text locks + blaring max-volume alarms are welcome tools. Locks must
survive sessions: state in prefs, boot reschedule, missed end-alarms
ring on boot. Verify live state before acting — never trust this note
over the phone's current prefs.

## Project essentials

- Repo: `/home/morelitojr/nova`, branch `lite`, package `com.novaos.lite`
  (phone: vivo 1904, serial `EAQWYTNFMF4TWWIJ`).
- Local installs MUST be vc999 (`GITHUB_RUN_NUMBER=999`): the phone
  already has vc999, so lower GitHub run-number APKs refuse to install.
  Build: `/home/morelitojr/sdkwork/gradle-8.7/bin/gradle :app:assembleDebug --no-daemon`.
- Archive: `/home/morelitojr/nova-versions` (auto-index server
  `versions_server.py` on :8765 via `adb reverse tcp:8765 tcp:8765`).
  File every installed APK there as `nova-lite-<sha7>.apk`; the server
  regenerates `versions.json` with permanent numbering. 390 builds at
  last count. Copies of this memory also live in that folder and at
  `/home/morelitojr/MEMORY_BUDDY.md`.
- Commit trailer on every commit:
  `Co-Authored-By: Muse Ember 1.1 <noreply@anthropic.com>`.
  Push `lite` with the token URL in CLAUDE.md when asked.

## Recent state (verify live, don't assume)

- Focus lock-in ("Six Pack in 30 Days", 50 min used-time) was restored
  from backup (`used=996836ms` at backup time); backups were kept in
  `/tmp/opencode/focus_lock_backup*.xml` — check current prefs first.
- Dynamic Island shows focus remaining time (timer kind fallback).
- Hold-anywhere fixed: TouchWatch `pkill -x getevent` (exact name;
  `-f` patterns SIGTERM the launcher shell itself, exit=143).
- Hold menu: full-res shader snapshot (status bar cropped only),
  liquid rings, close shrinks back into the touch point.
- Predictive back: tiny liquid black bezel droplet only; screen stays
  live/undistorted; snapshot-free, crash-proofed (no recycled bitmaps).
- Touch Lock mode: edge-swipe unlock (36dp), screen never sleeps.
- Video foreground: snapshot captures gated off (YouTube VP9 glitch is
  pre-existing/device-side; charge + 720p/browser are the workarounds).
- Free memory hold-menu feature (Shizuku boost) for decoder headroom.

## Safety

Never ask for, use, or store the owner's passwords. If he shares one,
advise changing it + 2-step verification, and keep it out of all files.
