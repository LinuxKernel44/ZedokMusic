<p align="center">
  <img src="docs/images/logo.svg" alt="ZedokMusic logo" width="160" height="160">
</p>

<h1 align="center">ZedokMusic</h1>

<p align="center"><b>A digital audio workstation for Android, with real Windows plugins.</b></p>

<p align="center">
  <img src="https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin">
  <img src="https://img.shields.io/badge/C%2B%2B-00599C?style=for-the-badge&logo=cplusplus&logoColor=white" alt="C++">
  <img src="https://img.shields.io/badge/C-A8B9CC?style=for-the-badge&logo=c&logoColor=black" alt="C">
  <img src="https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose">
  <img src="https://img.shields.io/badge/Android-3DDC84?style=for-the-badge&logo=android&logoColor=black" alt="Android">
  <img src="https://img.shields.io/badge/Gradle-02303A?style=for-the-badge&logo=gradle&logoColor=white" alt="Gradle">
  <img src="https://img.shields.io/badge/CMake-064F8C?style=for-the-badge&logo=cmake&logoColor=white" alt="CMake">
  <img src="https://img.shields.io/badge/Python-3776AB?style=for-the-badge&logo=python&logoColor=white" alt="Python">
  <img src="https://img.shields.io/badge/Shell-4EAA25?style=for-the-badge&logo=gnubash&logoColor=white" alt="Shell">
</p>

<p align="center">
  <a href="../../releases"><img src="https://img.shields.io/github/v/release/LinuxKernel44/ZedokMusic?include_prereleases&style=flat-square&label=release" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue?style=flat-square" alt="MIT license"></a>
  <img src="https://img.shields.io/badge/platform-Android%209%2B%20(arm64)-3DDC84?style=flat-square" alt="Android 9+ arm64">
</p>

ZedokMusic is a digital audio workstation for Android, in the spirit of FL Studio: patterns and a playlist, piano roll, mixer with buses and sends, automation, eight built-in instruments and effects, and the ability to run **real Windows plugins** (VST3, VST2, CLAP) through Wine and Box64.

> **Status: version 1.0 (preparation).** It runs end to end on a Galaxy S10 (Android 12). See *What is tested and what is not* before relying on it for something important.

The full, version-by-version log of every feature is in [docs/CHANGELOG.md](docs/CHANGELOG.md).

## What it does

**Compose**
- Tracks, **patterns and a playlist**, a **step-sequencer rack**, a piano roll (C0–C7) with per-note pan, cutoff, resonance, fine pitch and release, slide notes, ghost notes, scale highlighting and snapping, chord stamping, selection with clone / copy / cut / quantize.
- Markers, tempo changes and time signatures, loop region, tempo tap, on-screen keyboard.
- One undo / redo for the whole project; autosave and restorable backups.

**Sound** (built in, no Windows runtime needed)
- **Zedok Hybrid** (analog / wavetable / FM synth), **Zedok Grain** (granular), **Zedok Sampler** (slices, loops, envelopes, time-stretch), **Zedok Piano** (sampled concert grand), **Zedok Drums** (synth + sample kits), **Zedok Bank** (SFZ, SoundFont, Decent Sampler), and the effects **Zedok EQ + Comp**, **Zedok Space** (reverb, delay), **Zedok Color** (chorus, phaser, saturation…).
- About 660 factory presets, a preset browser with search, favourites, A/B and your own presets. Details: [docs/native-plugins.md](docs/native-plugins.md).
- Windows plugins: **VST3**, **VST2** and **CLAP** (64-bit `.dll` / `.vst3` / `.clap`), with their own editor, parameters, MIDI and automation. Direct3D plugins use DXVK on Vulkan.

**Audio**
- Audio clips with waveform, fades and crossfades, volume envelope, splitting, slicing by transients, time-stretch (SoundTouch, five modes), an audio editor with spectrogram and noise clean-up, pitch correction.
- Recording from the microphone or a USB interface.

**Mix and master**
- Mixer with track and bus strips, sends, effect chains (also on buses) with delay compensation, stereo width, freeze track.
- Master loudness meter (LUFS momentary / short-term / integrated, loudness range, true peak, spectrum), and a **mastering helper** that measures the mix and sets the master volume for a target loudness.
- Export: WAV (16/24-bit/float), FLAC, MP3, AAC, with level options and dither; stems.

**Automation**
- Lanes per parameter with line / step / smooth / curve segments, automation clips, LFO, peak, envelope, formula and link controllers, recording while a knob moves.

**Connect**
- MIDI input from USB and Bluetooth devices, **MIDI learn** (CC to master, volume, pan or any instrument parameter), **MIDI clock in** (follow a device's tempo and transport), **MIDI out** on USB and Bluetooth (clock, transport, the notes of the selected track).
- Standard MIDI File export and import; **Export for FL Studio** (a folder with one WAV per track, the MIDI, and an `.flp` file) and `.flp` import (see below).
- Project zip for backup or moving to another phone.

**App**
- In-app updates from GitHub Releases (checked, with the release notes, SHA-256 verified).
- A full Wine desktop for installers, with the phone storage as the `F:` drive.
- Interface in US English.

## Requirements

- An **arm64** Android device, **Android 9 or newer**. A recent flagship is strongly recommended: plugins run under CPU emulation.
- About 450 MB of internal storage for the runtime and about 400 MB in the folder you choose.
- Windows plugins that you own (`.vst3`, VST2 `.dll` or `.clap`; none are included). The built-in Zedok plugins need none.

## Install

1. Download the APK from the [Releases](../../releases) page and install it (allow installs from your browser or file manager).
2. Open ZedokMusic, tap **Install**, allow storage access, then choose or create a folder (not the top level of your storage).
   The first start takes about a minute and a half.
3. Either run the plugin's Windows installer: **Add → Install plugin (.exe)…**, **Import…** the `.exe`/`.msi` (it is copied to `<your folder>/Installers`), **Run** it, and use its windows with touch (**Keys** brings up the keyboard). Plugins installed to `C:\Program Files\Common Files\VST3` are found automatically. Or copy your `.vst3` plugins into `<your folder>/Plugins/VST3`. Plugins that keep resources in a data folder (for example u-he's `Podolski.data`) need that folder **next to the `.vst3` file**, otherwise they show a "data missing" dialog and their editor cannot open.
4. **Add → Instrument track (VST3)…**, pick a plugin, wait for the green dot, tap the pattern and write notes.

Every release APK is signed with the same key. Certificate SHA-256: see the release notes.

## How it works

```
Compose UI ── JNI ── C++ engine (Oboe) ──┐
                                          │  shared memory (events in, audio out)
                    Wine + Box64 ── zhost.exe ── your VST3 plugin
```

- `app/src/main/cpp/` — engine (`engine.cpp`), plugin bridge endpoint (`plugin_bridge.h`), WAV I/O, tar.zst extractor.
- `native/common/bridge.h` — the shared-memory protocol, used by both sides.
- `native/host/` — `zhost.exe`, the Windows-side VST3 host (cross-compiled with mingw-w64).
- `app/src/main/java/com/zedokmusic/` — UI (`ui/`), project model (`model/`), runtime installer (`wine/`), engine facade (`engine/`).

### Why `targetSdk 28` and the package name `com.zedokmusic`

Android 10+ forbids executing binaries from writable app storage for apps targeting API 29 or higher, and Wine/Box64 need exactly that.
ZedokMusic therefore targets API 28, which is **not accepted by Google Play** — releases are published here on GitHub instead.
glibc, Box64 and Wine also have their install prefix compiled in, so the app id and the `files/root` directory name are fixed
(the prefix is rewritten at build time to a string of identical length).

## Building

Needs: JDK 21, Android SDK + NDK 27, `gh` or `curl`, `unzip`, `zstd`, `perl`, and for the plugin host `mingw-w64`.

```sh
git clone --depth 1 https://github.com/steinbergmedia/vst3_pluginterfaces.git build/vst3_pluginterfaces
./tools/build-rootfs.sh     # downloads Winlator 11.2 and produces app/src/main/assets/root.tar.zst (~80 MB, not in git)
./tools/build-host.sh       # builds app/src/main/assets/zhost.exe
./gradlew :app:assembleDebug
```

For a signed release, put a keystore description in `~/.zedokmusic-signing/keystore.properties`
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) or point `ZEDOK_SIGNING_PROPS` at one, then run `./gradlew :app:assembleRelease`.
Debug builds contain adb test hooks (`DebugHooks`); release builds do not.

## What is tested and what is not

Tested for real, on a Galaxy S10 (Android 12): installing and updating the release APK, the first-launch flow, playback and editing, export, the Windows plugin hosting, and the built-in plugins and presets (listened to by the author). The offline test suite (`tools/test-all.sh`: DSP tests against reference signals, audio golden files, preset checks, and about 200 unit tests, including 17 projects saved by older versions) passes.

**Not verified, and why you should know:**
- **FL Studio export:** the `.flp` file has never been opened in FL Studio itself. The folder with WAV files and the MIDI file is the dependable way to move a project. Treat `.flp` export as experimental.
- **MIDI hardware:** MIDI learn, MIDI clock in/out and MIDI out (USB and Bluetooth) are covered by unit tests and by the app not crashing, but have never been driven by a real controller or synth.
- **One device only.** Other phones, Android 13+ and SD-card storage with `targetSdk 28` are untested.
- **Windows plugins** depend on Wine and Box64 and on the plugin: ones that need a GPU feature Wine lacks, an online licence service (iLok…) or a Windows driver may not run. Each plugin host uses roughly 40% of a CPU core while playing; heavy plugins can exceed the CPU budget on older phones (the status line shows xruns).
- The mastering helper's loudness numbers follow ITU-R BS.1770-4 and match reference signals, but a lack of true-peak headroom can stop it short of the target; it says so.

Other limits: plugin editors are mirrored at about 30 fps (up to three open at once); installers run in a 1024×768 virtual desktop; automation curves are stored per parameter in beats. Not in 1.0: a video track, MPE, a native Android CLAP host.


## License

ZedokMusic is MIT-licensed. Bundled third-party components keep their own licenses: see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
