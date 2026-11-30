#!/usr/bin/env python3
"""Reads an .flp written by ZedokMusic with PyFLP (pip install pyflp), an independent parser of FL Studio projects, and prints what it finds:
tempo, time signature, channels, patterns with their notes, playlist items, markers. Usage: tools/check-flp.py file.flp
It checks that the file is well formed and says what an independent reader understands; it cannot tell whether FL Studio itself accepts the file."""
import sys
import pyflp

def main(path):
    p = pyflp.parse(path)
    print(f"format {p.format.name}, ppq {p.ppq}, FL version {p.version}, tempo {p.tempo}, title {p.title!r}, channels in header {p.channel_count}")
    arr = list(p.arrangements)
    ts = getattr(p.arrangements, "time_signature", None)
    print("time signature:", getattr(ts, "num", None), "/", getattr(ts, "beat", None))
    chans = list(p.channels)
    for c in chans:
        sp = getattr(c, "sample_path", None)
        print(f"  channel {c.iid}: {type(c).__name__} {c.name!r}" + (f" sample={sp}" if sp else ""))
    for pat in p.patterns:
        notes = list(pat.notes)
        print(f"  pattern {pat.iid}: {pat.name!r}, {len(notes)} notes", [(n.position, n.length, n.key, n.velocity, n.rack_channel) for n in notes[:6]])
    for a in arr:
        tracks = list(a.tracks)
        print(f"  arrangement {a.iid}: {a.name!r}, {len(tracks)} playlist tracks")
        for t in tracks:
            items = list(t)
            for it in items:
                what = it.pattern.name if hasattr(it, "pattern") else (it.channel.name if hasattr(it, "channel") else "?")
                print(f"    track {t.iid}: {type(it).__name__} {what!r} position {it.position} length {it.length} offsets {it.offsets}")
        for m in a.timemarkers:
            print("    marker", m)

if __name__ == "__main__":
    main(sys.argv[1])
