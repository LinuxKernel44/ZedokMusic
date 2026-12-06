# ZedokMusic 1.0.0 — release plan

Decision of 2026-12-01: leave the alpha and ship a stable **1.0.0**, prepared carefully. No video track and no MPE in 1.0.
1.0.0 is not published until every **blocker** below is ticked. State of each line at 0.92.0-alpha (2026-12-01).

Legend: **[me]** = I can do it and verify it; **[you]** = needs your hands, ears or another device; ✅ done and verified, ⬜ not done, ⚠️ partly.

## A. Blockers (nothing ships with these open)

| # | Item | Who | State |
|---|---|---|---|
| A1 | `tools/test-all.sh` fully green (native DSP, engine golden, presets, JVM) | me | ✅ 2026-12-01: 196 JVM tests, native tests ok. Re-run on the release commit. |
| A2 | The **release APK itself** is the one tested on the phone (not only the debug build): install it over the previous alpha, open a project, play, export, save, reopen | me | 🟡 ✅ for 0.92.0-alpha and the current tree (release-signed APK built locally, installed over, opened, a demo project opened and played, no error). Must be repeated on the exact 1.0.0 APK on release day. |
| A3 | **Upgrade path**: the 1.0.0 APK installs over 0.92.0-alpha and over an old alpha (same signing key since 0.1.0 — checked: same SHA-256 certificate on 0.1.0 and 0.92.0), `versionCode` higher, projects of every format 1…15 still open (17 witness projects in `app/src/test/resources/projects`) | me | ✅ 2026-12-01: release 0.91.0-alpha APK installed, launched, then 0.92.0-alpha installed over it with `adb install -r` (no uninstall), launched, no crash. Key and 17 witnesses ✅. Still to do on the 1.0.0 APK itself. |
| A4 | **Fresh install** on a clean state (`pm clear`): first launch, permissions, workspace folder, the installer flow for Windows plugins, no crash | me | ✅ 2026-12-01 (release 0.92.0 APK, after uninstall): runtime install, storage permission, folder picker (new folder), Windows environment creation, main screen, no FATAL in logcat. Installing a real Windows plugin from scratch ⬜ |
| A5 | **Listening test** (presets of the 8 native plugins: ✅ listened to by the user 2026-12-01, all good). Remaining: Presets of the 8 native plugins, a mix with effects, export WAV/FLAC/MP3/AAC, the mastering helper. Report anything that crackles, clips or sounds wrong | you | ⬜ |
| A6 | **FL Studio opens the exported .flp** (the open point since 0.86.0): open it with its WAV files beside it and tell me FL's exact message if it refuses or shows something wrong. If it cannot be tested, the FLP export ships labelled "experimental" | you | 🟡 2026-12-06: FL Studio 2026.2 (Windows) opened four test projects (`FlpSamplesTest`) with **no message**; tempo, names, colors, notes, playlist blocks, markers, a 7/8 marker, a 960 PPQ project and the linked WAV clip checked on screenshots. **Defect**: the initial 3/4 signature is not applied (4/4 ruler); a web search and 300 real projects gave no fix (FL 24.1.1 writes the same events 17/18 for a 3/4 project), so it ships as a known limit. Not seen: the clip's playlist row, its playback, a re-save by FL. Only FL 2026.2 tried |
| A7 | **A second device** (different phone / Android version): audio output, MIDI, storage permissions with `targetSdk 28`. If there is none, the release notes say "tested on one device (Galaxy S10, Android 12)" | you | ⬜ |
| A8 | **No known crash** open: a pass with `adb logcat` over a long session (30 min of use, many plugins, many edits) with no `FATAL`, no ANR | me | 🟡 2026-12-01: ~40 000 random touch events (Monkey: 8 000 + 30 000 + 20×2 000 in chunks, app relaunched between chunks, `logcat` kept): **no crash (`FATAL`), no native signal**. **Two ANRs** in the chunked run: one trace read (main thread busy 20 s inside Compose's ripple pool while the injector hammered the screen; not our code, not reproduced by hand), the other trace lost; one chunk ended with the app process gone, cause unknown. Not a 30-minute human-paced session: still to do on release day (play a demo for 30 min, `logcat`). |
| A9 | **Data safety**: autosave and backup work, a project is never lost by an import, an export or a crash (kill the app during a save and reopen) | me | ✅ code: project and user-preset files are now written to `.tmp`, synced, then moved over atomically (3 tests incl. a leftover `.tmp`); a project that fails to load is locked (never saved over) and the message points to File → Project info & backups; backups every 10 min, 20 kept. ⬜ not done: killing the app during a real save on the phone (the atomic move makes a half-written file impossible, but it was not demonstrated). |

## B. Release content (what 1.0.0 says it is)

| # | Item | Who | State |
|---|---|---|---|
| B1 | ✅ **README rewritten for a stable release**: the status line says "alpha (0.8.0)" and *Known limitations* is stale (says "VST3 only, no VST2, no CLAP", "USB and Bluetooth MIDI untested…"). New short README at the top (what it is, install, first steps, limits that are true today); the long per-version feature log moves to `docs/CHANGELOG.md` | me | ⬜ |
| B2 | **Honest "what is not verified" list** in the release notes: FLP in FL Studio (opens in 2026.2; initial 3/4 signature not applied, clip playback and re-save unchecked, one FL version), MIDI learn / clock in / MIDI out (USB and Bluetooth) never driven by real hardware, Wine plugins only those tried, one device | me | ⬜ |
| B3 | **Licences**: `THIRD_PARTY_NOTICES.md` checked line by line against what the APK actually contains (Wine, Box64, DXVK, Oboe, SoundTouch LGPL, LAME, stb_vorbis, CLAP headers, Salamander CC-BY attribution shown in the app) and LGPL relinking note for `libsoundtouch.so` | me | ✅ 2026-12-01: audited against the rootfs content; notices and the in-app list completed (GStreamer/libav, mpg123, GnuTLS, FreeType, Kerberos, DXVK, Mesa, Salamander, stb_vorbis, CLAP). **Decision executed 2026-12-03:** libmpeg2 (GPL) and FDK AAC removed from the rootfs (version 7, `tools/build-rootfs.sh` updated). Checked: nothing else in the rootfs references them; the repacked runtime installs on the S10 and Box64 executes. **Not checked:** a Windows plugin running on this runtime (no plugin is installed on the test phone): redo A4 with a real plugin before release. |
| B4 | **In-app help** (roadmap 10.2): a Help entry with the first steps and the list of file formats / limits | me | ✅ 2026-12-01: File → Help… and Settings → About → Help; 12 collapsible topics (first steps, patterns, piano roll, rack, mixer, audio clips, automation, Windows plugins, MIDI, export, loudness, files/formats/limits, troubleshooting). Checked on the S10 (opens, scrolls, expands). Menu names checked against the code. Text to be proof-read by the user. |
| B5 | **Version naming**: `versionName "1.0.0"`, tag `v1.0.0`, GitHub release **not** marked pre-release, `versionCode` 143 or more; the updater (`updPre`) must offer 1.0.0 to alpha users and, afterwards, only stable releases by default | me | 🟡 test ✅ (1.0.0 > 0.92.0-alpha; alpha users offered stable 1.0.0; installed 1.0.0 not re-offered); updPre default now off. Remaining: set versionName/versionCode at release time. |
| B6 | **Release notes** (FR + EN): what is new since the alphas, upgrade advice (back up projects), known limits, how to report a bug (Settings → diagnostic text already exists) | me | ⬜ |
| B7 | Sample projects (roadmap 10.5, "projets témoins"): 2 or 3 small demo projects that open from a menu | me | ✅ 2026-12-01: File → Open demo… (Piano ballad, Beat/bass/pad), each opens as its own new project; built with the app's own functions; opened and played 8 s on the S10 without error. **Not listened to**: the user should judge whether they sound good enough to ship. |

## C. Quality passes (should be done; each is bounded)

| # | Item | Who | State |
|---|---|---|---|
| C1 | **Performance** (roadmap 10.1): CPU of the engine with 8 native plugins + 2 Wine hosts, memory after a long session, project load time; document the safe limits | me | 🟡 2026-12-01, S10, demo (3 native instruments, 100 BPM) playing: audio thread ≈ 52 % of one core, UI main thread ≈ 40 %, render thread ≈ 33 %, 0 xruns at 6 ms, memory ≈ 109 MB PSS. Not measured: 8 native plugins + 2 Wine hosts together, project load time. |
| C2 | **Touch targets and layout** (10.4): portrait and landscape, small and big screens (emulated), every dialog scrolls and keeps its buttons visible (the MIDI dialog is tight in landscape) | me | 🟡 portrait and landscape main screen seen on the S10 (portrait wraps the toolbar to two rows, fine); dialogs (Help, demo, MIDI) scroll. Not tried: other screen sizes. |
| C3 | **Settings → reset** and the first-run defaults reviewed (orientation, immersive, latency) | me | ✅ defaults reviewed (landscape, full screen, notch, latency, MIDI out clock only when a device is chosen, updates stable-only); reset-all exists. |
| C4 | **Keyboard shortcuts** (10.3) for a physical keyboard: only if time; not a blocker | me | ⬜ |
| C5 | Dead or half-finished UI removed (anything that says "alpha", "not done yet", a button that does nothing) | me | ✅ grep for alpha / not done / coming soon / placeholder in the UI strings: nothing left. |
| C6 | Static pass: `./gradlew lint` errors, no `TODO`/`FIXME` left in user paths, strings reviewed (UI stays US English) | me | ✅ `lintRelease`: the one error fixed (LocalActivity); 46 warnings left (KTX style, dependency versions, the X11 socket folder permissions inside private storage: reviewed, fine); no TODO/FIXME in our code. |

## D. Release day sequence

1. Freeze: no feature work after A–C are done; only fixes.
2. `versionName "1.0.0"`, `versionCode` bump, README/CHANGELOG/NOTICES final, commit.
3. `tools/test-all.sh` (full, not `--fast`) on that commit.
4. Build the **release** APK with the release key; `apksigner verify` shows the same certificate SHA-256 as 0.1.0 (`2bedf7a2…aa13`).
5. Install it over 0.92.0-alpha on the phone, run the A2 checklist once more on exactly that APK.
6. Tag `v1.0.0`, `gh release create v1.0.0` (not a pre-release) with the APK and `SHA256SUMS`; download it again and `sha256sum -c`.
7. Confirm the in-app updater on an older alpha sees 1.0.0 and installs it.
8. Tell you what was and was not verified, in plain words.

## E. After 1.0.0 (not in 1.0)

Video track and MPE (declined for now), FLP palliers (tempo automation, mixer inserts, audio clip edits), Kontakt format, native Android CLAP, more SFZ opcodes, soft takeover for MIDI learn, MIDI in/out on real hardware, the remaining roadmap leftovers.
