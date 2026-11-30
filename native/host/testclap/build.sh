#!/bin/sh
# Builds testplug.clap (a test CLAP plugin for the host) with mingw-w64.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
x86_64-w64-mingw32-g++ -std=c++17 -O2 -I"$HERE/../clap_inc" -shared -o "${1:-$HERE/testplug.clap}" "$HERE/testplug.cpp" -static -Wl,--export-all-symbols
