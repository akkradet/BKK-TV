# Handover - 2026-12-18

## In flight

Nothing part-done. No emulator, web server or adb reverse of this session is running (Television_720p on port 5584 was shut down, the http.server on 8765 stopped).

## Committed, or not

All code is committed and pushed to `akkradet/BKK-TV` (`main`, public), the latest being this handover. This session's commits:

- `a0479d1` feat: Resolution tile in the quick menu (Auto, or one of the stream's video tracks until the channel changes); also cleared 3 lint errors already in main (UnstableApi opt-in in Sections.kt, `LocalActivity` instead of casting `LocalContext` in Ui.kt, `\uFEFF` escape in Backup.kt)
- `d931492` fix: tile and tick read Auto after a pick on HLS - variants share one track group, `pickedVideo` now matches the override's track index
- `def371e` docs: backlog [37] closed

`outputs/` (reviews, screenshots) is gitignored and only on this machine.

## Decided, and why

- A hand-picked resolution lasts only for its channel: `startPlayback` clears video overrides when the channel key changes (Tv.kt). The overrides also survive `rebuildPlayer`, which copies trackSelectionParameters.
- Device tests now run on my own AVD `Television_720p` (Android TV, API 36): `~/AppData/Local/Android/Sdk/emulator/emulator.exe -avd Television_720p -port 5584 -no-snapshot-save`. emulator-5554 (LDPlayer) is used by another session that also runs `com.bkktv.app.debug`. It overwrote my test prefs on 2026-12-18. I did not restore my backup there, since that would undo its own changes. The debug APK built from `a0479d1` is installed there and was launched once.

## Decided against, and why

- No API 23 image download yet: no sdkmanager, and C: has only 22 GB free (96% full). This was asked of the user and is not answered yet.

## Still open

- rank 30: Android 6 run + XMLTV `<!ENTITY` guard on the platform parser. Blocked on the user's OK to download cmdline-tools + the API 23 image (~3-4 GB).
- rank 16-19, 22, 33, 36: need a real TV, a network cut or a user answer. See OPEN-WORK.md.
- rank 19: ask whether reminders should wake a closed app.
- rank 80: ask whether to load every manifest in the background for badges (~88 requests per load).
- Nits seen on the resolution picker, not fixed: focus opens on Auto even when a track is picked; the tile uses the gear icon (same as Settings) and the dialog uses the picture-size icon. Not checked on a DASH channel.

## Lessons

- Separate `adb shell input` calls are slower than the 5 s info-bar timeout. Send a key sequence in ONE `adb shell "input keyevent A; input keyevent B"` call, or `input tap` the button (quick menu 593,651 at 1280x720).
- In Git Bash, set `MSYS_NO_PATHCONV=1` before adb commands with `/data/local/tmp` paths.
- Write prefs by piping: `adb shell "run-as com.bkktv.app.debug sh -c 'mkdir -p shared_prefs && cat > shared_prefs/bkktv.xml'" < file`.
- Test HLS with 3 renditions: ffmpeg `testsrc2` + `-var_stream_map "v:0 v:1 v:2"` + `-master_pl_name master.m3u8`, served by `python -m http.server 8765 --bind 127.0.0.1` and `adb reverse tcp:8765 tcp:8765`.

## The exact next action

Ask the user once more about the API 23 download (rank 30). If yes: install cmdline-tools, `sdkmanager "system-images;android-23;google_apis;x86"`, create an AVD, install app-debug.apk, then load a playlist and an XMLTV containing `<!ENTITY`. Expect the guide to be refused and the app not to crash. If no: ask the rank 19 and rank 80 questions.

## How to verify

```bash
export JAVA_HOME="C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot"
./gradlew --offline testDebugUnitTest lintDebug assembleDebug
cat app/build/test-results/testDebugUnitTest/*.xml | grep -o 'tests="[0-9]*"'   # 158 tests, 0 failures as of d931492
grep -c 'severity="Error"' app/build/reports/lint-results-debug.xml            # expect 0
git status -sb                                                                 # main in sync with origin/main
```

---

Read this, then replace the first line with `# STALE - read <date>, work continued`. Do not delete it.
