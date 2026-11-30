#!/bin/sh
# Offline test of the CLAP host: builds zhost.exe and the test plugin, runs them under Wine (the desktop Wine, not the phone's) and checks what comes out.
set -e
HERE=$(cd "$(dirname "$0")" && pwd); T=${TMPDIR:-/tmp}/zclaptest.$$; mkdir -p "$T"; trap 'rm -rf "$T"' EXIT
sh "$HERE/../build.sh" "$T/zh.exe" >/dev/null; sh "$HERE/build.sh" "$T/tp.clap" >/dev/null
export WINEDEBUG=-all WINEPREFIX="$T/wp"
fails=0
check() { if [ "$2" = ok ]; then echo "clap host: $1 ok"; else echo "clap host: $1 FAILED ($3)"; fails=$((fails+1)); fi; }
out=$(timeout 200 wine "$T/zh.exe" --clapdump "$T/tp.clap" 2>/dev/null | tr -d '\r')
get() { echo "$out" | sed -n "s/^$1=//p" | head -1; }
[ "$(echo "$out" | grep -c '^name=Zedok Test Synth id=zedok.test.synth')" = 1 ] && check "reads the plugin name and id" ok || check "reads the plugin name and id" no "-"
[ "$(get kind)" = 1 ] || [ "$(echo "$out" | grep -c 'kind=1')" = 1 ] && check "recognises an instrument" ok || check "recognises an instrument" no "-"
[ "$(get params)" = "2 gui=0" ] || [ "$(echo "$out" | grep -c '^params=2')" = 1 ] && check "lists 2 parameters" ok || check "lists 2 parameters" no "-"
[ "$(echo "$out" | grep -c 'name=Wave range=0..1 default=0 stepped=1')" = 1 ] && check "a stepped parameter is flagged" ok || check "a stepped parameter is flagged" no "-"
[ "$(get silent_rms)" = "0.00000" ] && check "silent without a note" ok || check "silent without a note" no "$(get silent_rms)"
awk "BEGIN{exit !($(get note_rms) > 0.17 && $(get note_rms) < 0.18)}" && check "a note sounds at the expected level (0.177)" ok || check "a note sounds at the expected level" no "$(get note_rms)"
[ "$(get param0_zero_rms)" = "0.00000" ] && check "a parameter value sent to the plugin (volume 0) silences it" ok || check "volume 0 silences" no "$(get param0_zero_rms)"
awk "BEGIN{exit !($(get param0_full_rms) > 0.34 && $(get param0_full_rms) < 0.37)}" && check "volume 1 doubles the level (0.354)" ok || check "volume 1 doubles the level" no "$(get param0_full_rms)"
[ "$(get after_off_rms)" = "0.00000" ] && check "note off stops the sound" ok || check "note off stops the sound" no "$(get after_off_rms)"
timeout 100 wine "$T/zh.exe" --probe "$T/tp.clap" "$T/probe.txt" >/dev/null 2>&1; [ "$(tr -d '\r' < "$T/probe.txt")" = "$(printf '1\tZedok Test Synth')" ] && check "--probe says: instrument, with its name" ok || check "--probe" no "$(cat "$T/probe.txt")"
timeout 100 wine "$T/zh.exe" --probe "$T/zh.exe" "$T/probe2.txt" >/dev/null 2>&1; [ "$(head -c 2 "$T/probe2.txt")" = "-1" ] || [ "$(head -c 1 "$T/probe2.txt")" = "0" ] && check "--probe of a file that is not a plugin does not claim it is one" ok || check "--probe of a non-plugin" no "$(cat "$T/probe2.txt")"
[ "$fails" = 0 ]
