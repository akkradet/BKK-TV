# STALE - read 2026-12-15, work continued

## In flight

Nothing part-done. No background agent or local server is running; adb reverse was removed; the other session's playlist pref on emulator-5554 was restored after every test.

## Committed, or not

All code is committed and pushed to the private repo `akkradet/BKK-TV` (`main`). This file and `OPEN-WORK.md` are the only new files. `outputs/` (review reports r1-r5, fix-round notes, runtime screenshots) is gitignored on purpose and exists only on this machine.

## Decided, and why

- Work since review round 5 was done in this main session, without the shode-house agents: the user answered "ต่อไป" after spawns started failing ("plugin synced for another account") on 2026-12-15. So those changes have NO independent review (OPEN-WORK rank 10).
- Quality badge = top video height the stream offers (read from the manifest via `Tracks`, remembered per channel key in prefs `heights`), else the name tag. A channel named "HD" that streams 1080p shows FHD: the measured height is the truth (Thai digital "HD" channels are 1920x1080).
- BACK is handled in the root `onPreviewKeyEvent` via `TvState.back()` / `canGoBack()`, because Compose spends the first BACK on clearing focus and `BackHandler` never fires. `BackHandler` stays only for touch/gesture back.
- `url|Header=value` headers: channel key is the url WITHOUT the pipe part, so favourites survive header changes; pipe User-Agent/Referer win over `#EXTVLCOPT`; header names must be tokens, values single-line.
- S-4: cleartext http stays allowed (most IPTV is http), warning shown when an http URL likely carries credentials; S-6: prefs excluded from backup and device transfer. Both user decisions from review round 1.
- EPG limits 50k programmes / 10k names / 128-char text and ids, counting only the playlist's channels.

## Decided against, and why

- No `material-icons-extended` dependency (APK size): missing icons are hand-built vectors in `Ui.kt`.
- No independent review via bare agent types: house rules forbid retrying a failed `shode-house:` spawn as a bare type.

## Still open, untouched

- rank 10: independent review of post-round-5 changes - see OPEN-WORK.md
- rank 20: unrun device tests (reorder persist, retry, pause+Home, credentials warning, CH keys, dialogs) - see OPEN-WORK.md
- rank 30: Android 6 device run - see OPEN-WORK.md
- rank 40: error message hidden under the sidebar - see OPEN-WORK.md
- ranks 50-80: Low findings and the background-manifest offer - see OPEN-WORK.md

## Lessons for the next nap

- When testing BKK TV on emulator-5554, back up `shared_prefs/bkktv.xml` with run-as first and restore it after; another session runs BKK TV there with its own playlist.
- When an emulator test step depends on the foreground app, check `dumpsys activity activities | grep mResumedActivity` right before trusting it; the other session switches apps mid-test.
- When pressing BACK on the BKK TV info bar in a test, do it within 5 s: the bar auto-hides and a late BACK exits the app.
- When a reorder test long-presses OK in the sidebar, first press UP to the right row; focus starts on the current channel, not the first row.
- When the account behind the session changes, expect `shode-house:` spawns to fail with "plugin synced for another account"; offer the in-session path at once.
- tooling: the README table formatter hook re-pads Markdown tables after Write, so a later exact-string edit of a table row fails; edit by line instead.

## The exact next action

Rank 10 is blocked on the user (plugin re-sync), rank 20 on the emulator being shared. Ask the user, in one message: (1) has the shode-house plugin been re-synced to this account, (2) can the other session on emulator-5554 be stopped. If (1) yes, dispatch `shode-house:verify` (standards) and `shode-house:secure` for the post-round-5 changes. If neither, rank 40 is workable now: in `app/src/main/java/com/bkktv/app/Ui.kt`, move the `s.message?...Text(...)` block below the overlay `when (s.overlay)` in `TvApp` (or skip it while `Overlay.Sidebar`), then rerun the checks below.

## Files that matter

- `app/src/main/java/com/bkktv/app/Ui.kt` - all screens, root key handling (BACK, number keys), badges, tabs
- `app/src/main/java/com/bkktv/app/Tv.kt` - TvState: player, reload, tabs/groups, digits, heights, back()
- `app/src/main/java/com/bkktv/app/M3u.kt` - playlist parser incl. `|Header=` suffix
- `app/src/main/java/com/bkktv/app/Channels.kt` - pure logic: order, zap, groups, number lookup, quality
- `app/src/main/java/com/bkktv/app/Net.kt`, `Epg.kt`, `Store.kt`, `ClearKey.kt`
- `app/src/test/java/com/bkktv/app/*Test.kt`
- `outputs/review/` (local only) - security-r1..r5.md, standards-r1..r5.md, fix-round-2..5.md
- `outputs/runtime/` (local only) - device screenshots

## How to verify

```bash
export JAVA_HOME="C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot"
./gradlew --offline testDebugUnitTest --rerun lintAnalyzeDebug --rerun lintReportDebug --rerun lintDebug assembleDebug
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml   # expect 74 tests, 0 failures (as of d5c7138)
grep -c 'severity="Error"' app/build/reports/lint-results-debug.xml   # expect 0
git status -sb   # expect main in sync with origin/main
```

Device testing: serve files with `python -m http.server 8765 --bind 127.0.0.1` from a scratch dir plus `adb reverse tcp:8765 tcp:8765` (10.0.2.2 is blocked by an HTTP Toolkit VPN on the emulator).

---

Read this, then replace the first line with `# STALE - read <date>, work continued`. Do not delete it - if this session ends badly it is the only record of where things stood.
