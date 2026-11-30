#!/bin/sh
# Runs every offline test of the project with one command and says at the end what passed:
#   1. the native tests (native/dsptest/run_all.sh): DSP units (loudness, spectrum, stretch, pitch, LFO, curves, formulas, envelope controller, finalize, banks),
#      the plugin robustness fuzz, the golden renders of the real engine (render checks against golden/engine.txt) and the factory-preset render check;
#   2. the JVM unit tests of the app (./gradlew testDebugUnitTest): project format, MIDI files, project zip, audio editing, pitch model, theory...
# Nothing here needs the phone. What is NOT covered: the sound itself (nothing is judged by ear), Wine/plugin hosting, the Android UI.
#   tools/test-all.sh          full run (30 s of plugin fuzzing)
#   tools/test-all.sh --fast   5 s of fuzzing
cd "$(dirname "$0")/.."
FUZZ=30; [ "$1" = "--fast" ] && FUZZ=5
fail=0; summary=""
step() {  # step "name" command...
  name="$1"; shift; start=$(date +%s)
  if "$@" > "/tmp/zedok-test-$$.log" 2>&1; then r="ok"; else r="FAILED"; fail=1; echo "---- $name: last lines ----"; tail -15 "/tmp/zedok-test-$$.log"; fi
  summary="$summary\n  $r  $name ($(( $(date +%s) - start )) s)"
}
step "native tests (DSP, engine golden, presets)" sh native/dsptest/run_all.sh "$FUZZ"
step "app unit tests (JVM)" ./gradlew -q testDebugUnitTest
# optional: the FL Studio project writer's sample file read back by PyFLP, an independent parser of FL Studio projects. PyFLP needs Python 3.10 or older:
#   uv venv --python 3.10 /tmp/pyflp && uv pip install --python /tmp/pyflp/bin/python pyflp && PYFLP_PY=/tmp/pyflp/bin/python tools/test-all.sh
if [ -n "$PYFLP_PY" ] && [ -f app/build/flp-sample.flp ]; then step "FL Studio project read back by PyFLP" "$PYFLP_PY" tools/check-flp.py app/build/flp-sample.flp; fi
rm -f "/tmp/zedok-test-$$.log"
# JVM counts from the JUnit reports
if ls app/build/test-results/testDebugUnitTest/*.xml >/dev/null 2>&1; then
  python3 - <<'PY'
import glob, re
t = f = s = 0
for p in glob.glob('app/build/test-results/testDebugUnitTest/*.xml'):
    m = re.search(r'tests="(\d+)" skipped="(\d+)" failures="(\d+)" errors="(\d+)"', open(p).read())
    if m: t += int(m[1]); s += int(m[2]); f += int(m[3]) + int(m[4])
print(f"JVM tests: {t} run, {f} failed, {s} skipped")
PY
fi
printf "$summary\n"
[ $fail = 0 ] && echo "ALL OK" || echo "SOMETHING FAILED"
exit $fail
