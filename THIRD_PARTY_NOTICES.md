# Third-party components

ZedokMusic's own code is MIT-licensed (see `LICENSE`). The APK also bundles the following, each under its own license.
They run as separate programs inside the app's private runtime; none of them is modified except as noted.

| Component | Version | License | Source |
|---|---|---|---|
| Wine (x86_64 build) | 10.10 | LGPL-2.1-or-later | https://www.winehq.org / https://gitlab.winehq.org/wine/wine |
| Box64 | 0.4.4 | MIT | https://github.com/ptitSeb/box64 |
| GNU C Library (aarch64) | as shipped in the Winlator 11.2 rootfs | LGPL-2.1-or-later | https://www.gnu.org/software/libc/ |
| Winlator 11.2 rootfs (source of the three above and of the supporting libraries) | 11.2 | MIT (project) | https://github.com/brunodev85/winlator/releases/tag/v11.2.0 |
| Oboe | 1.10.0 | Apache-2.0 | https://github.com/google/oboe |
| Zstandard (decoder only, `app/src/main/cpp/third_party/zstd`) | 1.5.7 | BSD-3-Clause | https://github.com/facebook/zstd |
| Steinberg VST 3 interfaces (`vst3_pluginterfaces`, used to build `zhost.exe`) | 3.8+ | MIT | https://github.com/steinbergmedia/vst3_pluginterfaces |
| Xvfb, xkbcomp, xkb-data, libXfont2, libxkbfile, libXau, libXdmcp (X server for plugin editors, `tools/build-gui-overlay.sh`) | Ubuntu 24.04 (noble) packages | X.Org licenses (MIT/BSD-style) | https://packages.ubuntu.com/noble/xvfb (source packages on the same site) |
| libpixman, libunwind, libglvnd (libGL, libGLX, libGLdispatch), libselinux, liblz4, liblzma, libpcre2, libzstd, libcap, libcap-ng, libmd, libbsd (runtime libraries of Xvfb) | Ubuntu 24.04 (noble) packages | MIT / BSD / public domain / dual BSD-GPL | https://packages.ubuntu.com/noble/ |
| libgcrypt, libgpg-error, libsystemd, libaudit (runtime libraries of Xvfb) | Ubuntu 24.04 (noble) packages | LGPL-2.1-or-later | https://packages.ubuntu.com/noble/ |
| Mesa lavapipe (`libvulkan_lvp.so`, software Vulkan driver, Ubuntu 24.04 arm64 package 25.2.8) | 25.2.8 | MIT | https://www.mesa3d.org / https://packages.ubuntu.com/noble/mesa-vulkan-drivers |
| Mesa Turnip (`libvulkan_freedreno.so`, open-source Vulkan driver for Qualcomm Adreno GPUs; build 26.2.0 taken from the Winlator 11.2 release) | 26.2.0 | MIT | https://www.mesa3d.org / https://gitlab.freedesktop.org/mesa/mesa |
| LLVM (`libLLVM.so.20`, used by lavapipe) | 20.1 | Apache-2.0 with LLVM exceptions | https://llvm.org |
| ICU (`libicuuc`, `libicudata`), libxml2, libdrm, libelf, libexpat, libffi, libedit, libwayland-client, libxcb-*, libxshmfence, libsensors, libpciaccess (runtime libraries of lavapipe) | Ubuntu 24.04 (noble) packages | Unicode / MIT / LGPL-2.1+ / BSD-style | https://packages.ubuntu.com/noble/ |
| DXVK (d3d8/d3d9/d3d10core/d3d11/dxgi, from the Winlator 11.2 release) | 2.4.1 | zlib | https://github.com/doitsujin/dxvk |
| AndroidX / Jetpack Compose / Material 3 | see `app/build.gradle.kts` | Apache-2.0 | https://developer.android.com/jetpack |

## What is changed in the bundled runtime

`tools/build-rootfs.sh` downloads the official Winlator 11.2 release and rewrites one hard-coded install prefix
(`/data/data/com.winlator/files/rootfs` -> `/data/data/com.zedokmusic/files/root`, same length) inside the binaries.
No other change is made. The unmodified upstream sources for Wine, glibc and Box64 are available at the links above;
the exact binaries come from the Winlator release linked in the table.

VST is a trademark of Steinberg Media Technologies GmbH. Podolski and other plugins are the property of their authors
and are **not** distributed with ZedokMusic.

## LAME 3.100 (MP3 encoder)

`libmp3lame` from https://lame.sourceforge.io/ (lame-3.100.tar.gz), unmodified, under the GNU LGPL 2.1 (full text in
`app/src/main/cpp/third_party/lame/COPYING`). It is built as a separate shared library (`libmp3lame.so`) that the app links
dynamically, so it can be replaced by a modified build. The source in this repository is the complete corresponding source.

## SoundTouch 2.3.3 (clip time stretching and pitch shifting)

The SoundTouch library by Olli Parviainen (https://www.surina.net/soundtouch/, source from https://codeberg.org/soundtouch/soundtouch), under the GNU LGPL 2.1
(full text in `app/src/main/cpp/third_party/soundtouch/COPYING.TXT`). Only the library sources are included, unmodified. It is built as a separate shared
library (`libsoundtouch.so`) that the app links dynamically, so it can be replaced by a modified build. The source in this repository is the complete corresponding source.

## Salamander Grand Piano V3 (Zedok Piano sounds)

The piano sounds of Zedok Piano come from the **Salamander Grand Piano V3** (Yamaha C5), recorded and edited by **Alexander Holm**
(https://freepats.zenvoid.org/Piano/acoustic-grand-piano.html), licensed under **Creative Commons Attribution 3.0**
(https://creativecommons.org/licenses/by/3.0/). The 24-bit WAV files were trimmed and converted to Ogg Vorbis (`tools/build-piano-pack.py`);
that is the only change. Credit: "Salamander Grand Piano by Alexander Holm, CC BY 3.0".

## stb_vorbis (Ogg Vorbis decoder)

`native/dsp/third_party/stb_vorbis.c` by Sean Barrett (https://github.com/nothings/stb), public domain.

## CLAP headers (CLAP plugin hosting)

The CLAP plugin interface headers by Alexandre Bique and contributors (https://github.com/free-audio/clap, version 1.2.2), under the MIT license (text in
`native/host/clap_inc/clap/LICENSE`). They are compiled into `zhost.exe` (the Windows-side plugin host that runs under Wine) so that it can host `.clap` plugins.

## Other libraries inside the Winlator 11.2 rootfs (audit of 2026-12-01)

`app/src/main/assets/root.tar.zst` is the Winlator 11.2 rootfs with the install prefix rewritten (see above) and **libmpeg2 (GPL) and Fraunhofer FDK AAC removed** (rootfs version 7; see `tools/build-rootfs.sh`). Besides the components in the
table, it contains the following libraries, which Wine uses for media, networking and fonts. Licenses are those of the upstream projects; the exact
build configuration of each binary is the one of the Winlator release and has **not** been re-verified here. Their sources are available from the
projects and from the Winlator release page (https://github.com/brunodev85/winlator/releases), and on request through this repository's issues.

| Component | License of the upstream project |
|---|---|
| GStreamer core, base, good, bad, ugly plugins (`libgst*`) | LGPL-2.1-or-later |
| gst-libav (`libgstlibav`, FFmpeg libraries) | LGPL-2.1-or-later (FFmpeg can be built GPL; not verified for this build) |
| mpg123 (`libmpg123`, `libout123`, `libsyn123`) | LGPL-2.1 |
| GnuTLS, Nettle / Hogweed, libgcrypt, libgpg-error | LGPL-2.1-or-later / LGPL-3.0 and GPL-2.0 dual for Nettle |
| MIT Kerberos (`libkrb5`, `libgssapi_krb5`, `libk5crypto`, …) | BSD-style (MIT) |
| FreeType, fontconfig, libpng, libjpeg | FreeType License or GPL-2; MIT-style; libpng license; IJG / BSD |
| GLib, GObject, GIO | LGPL-2.1-or-later |
| PulseAudio client libraries, libsndfile, libogg | LGPL-2.1-or-later; LGPL-2.1-or-later; BSD-3-Clause |
| brotli, bzip2, zlib, libX11 and the other libX* | MIT; BSD-style; zlib; MIT |

These are separate shared libraries loaded by Wine and are not linked into ZedokMusic's own code. libmpeg2 (GPL) and FDK AAC (a licence that is not GPL-compatible) were in the Winlator rootfs and have been removed from ours; the consequence is that Windows software run under Wine cannot decode MPEG-2 video or AAC through GStreamer (audio plugins do not need either; ZedokMusic's own AAC export uses Android's encoder).

## Other bundled components

- **DXVK** 2.4.1 (zlib license), **Mesa** lavapipe and Turnip (MIT), **LLVM** 20.1 (Apache-2.0 with LLVM exceptions): see the table.
- **Zedok presets, factory patterns and the code of the Zedok plugins** are original to this project (MIT). The FLAC encoder is written for this project.
