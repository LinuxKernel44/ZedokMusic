#!/bin/sh
# Builds the offline tools, runs the plugin robustness test and the engine golden renders (run_engine.sh), then regenerates the factory presets (which also checks every preset renders cleanly).
set -e
cd "$(dirname "$0")"
gcc -O2 -c ../dsp/stb_vorbis_impl.c -o /tmp/zstbv.o
g++ -std=c++17 -O2 -pthread fuzz.cpp ../dsp/registry.cpp ../../app/src/main/cpp/wav.cpp /tmp/zstbv.o -o /tmp/zfuzz
g++ -std=c++17 -O2 -pthread render.cpp ../dsp/registry.cpp ../../app/src/main/cpp/wav.cpp /tmp/zstbv.o -o /tmp/zrender
/tmp/zfuzz "${1:-30}"
g++ -std=c++17 -O2 t_loudness.cpp -o /tmp/zloud && /tmp/zloud
g++ -std=c++17 -O2 -fsanitize=address,undefined t_finalize.cpp -o /tmp/zfinal && /tmp/zfinal
g++ -std=c++17 -O2 t_spectrum.cpp -o /tmp/zspec && /tmp/zspec
ST=../../app/src/main/cpp/third_party/soundtouch
g++ -std=c++17 -O2 -I$ST/include -I$ST/source t_stretch.cpp ../../app/src/main/cpp/stretch.cpp $ST/source/*.cpp -o /tmp/zstretch && /tmp/zstretch
./run_engine.sh
python3 t_slicepts.py
g++ -std=c++17 -O2 t_pitch.cpp -o /tmp/zpitch && /tmp/zpitch
g++ -std=c++17 -O2 t_lfo.cpp -o /tmp/zlfo && /tmp/zlfo
g++ -std=c++17 -O2 t_curve.cpp -o /tmp/zcurve && /tmp/zcurve
g++ -std=c++17 -O2 -fsanitize=address,undefined t_formula.cpp -o /tmp/zformula && /tmp/zformula
g++ -std=c++17 -O2 -fsanitize=address,undefined t_envctl.cpp -o /tmp/zenv && /tmp/zenv
g++ -std=c++17 -O2 -fsanitize=address,undefined -pthread t_bank.cpp ../../app/src/main/cpp/wav.cpp -o /tmp/zbankt && /tmp/zbankt
g++ -std=c++17 -O2 -fsanitize=address,undefined -pthread t_sf2.cpp ../../app/src/main/cpp/wav.cpp -o /tmp/zsf2t && /tmp/zsf2t
g++ -std=c++17 -O2 -fsanitize=address,undefined -pthread t_dspreset.cpp ../../app/src/main/cpp/wav.cpp -o /tmp/zdspt && /tmp/zdspt
../presets/build.sh
