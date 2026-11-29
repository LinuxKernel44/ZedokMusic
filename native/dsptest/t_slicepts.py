#!/usr/bin/env python3
# Sampler custom slice points: a sample of three tones (220, 440, 880 Hz) cut at 0.3 / 0.6 plays one tone per key (root, root+1, root+2).
import struct, math, subprocess, sys, wave
R = 48000
def tone(hz, secs): return [0.5 * math.sin(2 * math.pi * hz * i / R) for i in range(int(secs * R))]
x = tone(220, 1.0) + tone(440, 2.0) + tone(880, 1.0)      # 4 s: boundaries at 0.25 and 0.75
with wave.open('/tmp/zslice_in.wav', 'wb') as w:
    w.setnchannels(2); w.setsampwidth(2); w.setframerate(R)
    w.writeframes(b''.join(struct.pack('<hh', int(v * 32000), int(v * 32000)) for v in x))
subprocess.run(['/tmp/zrender', 'sampler', '/tmp/zslice_out.wav', '3.2', '--notes', '60:0:0.9,61:1:0.9,62:2:0.9',
                '--state', 'sample=/tmp/zslice_in.wav', '--state', 'slicepts=0.25,0.75'], check=True, capture_output=True)
d = open('/tmp/zslice_out.wav', 'rb').read(); n = (len(d) - 44) // 8
L = struct.unpack('<%df' % (2 * n), d[44:44 + 8 * n])[0::2]
def hz(a, b): c = sum(1 for i in range(a + 1, b) if L[i - 1] < 0 <= L[i]); return c / ((b - a) / R)
bad = 0
for k, want in enumerate([220, 440, 880]):
    f = hz(int((k + 0.15) * R), int((k + 0.75) * R)); ok = abs(f - want) < want * 0.03
    print('slicepts: key %d plays %d Hz: %s (%.1f)' % (60 + k, want, 'ok' if ok else 'FAILED', f)); bad += not ok
sys.exit(1 if bad else 0)
