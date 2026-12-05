#!/usr/bin/env python3
"""Generates the README badges (docs/images/badges/*.svg): original monogram pills, no third-party logos."""
import os
out = os.path.join(os.path.dirname(__file__), "..", "docs", "images", "badges")
os.makedirs(out, exist_ok=True)
# file, monogram, label, background, foreground
B = [
 ("kotlin", "Kt", "Kotlin", "#7F52FF", "#FFFFFF"),
 ("cpp", "C++", "C++", "#2B6CB0", "#FFFFFF"),
 ("c", "C", "C", "#5B6B7F", "#FFFFFF"),
 ("compose", "Ui", "Jetpack Compose", "#2F6FDE", "#FFFFFF"),
 ("android", "A", "Android", "#3DDC84", "#0B2A18"),
 ("gradle", "G", "Gradle", "#1F3A44", "#FFFFFF"),
 ("cmake", "Cm", "CMake", "#0B5A8F", "#FFFFFF"),
 ("python", "Py", "Python", "#3C6E9F", "#FFFFFF"),
 ("shell", "$_", "Shell", "#3F8F3A", "#FFFFFF"),
 ("license", "MIT", "License", "#2C3A55", "#FFFFFF"),
 ("platform", "64", "Android 9+ · arm64", "#1B2230", "#3DDC84"),
]
H = 40
for f, mono, label, bg, fg in B:
    w = int(58 + len(label) * 9.2)
    mono_size = 14 if len(mono) < 3 else 12
    svg = f'''<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{H}" viewBox="0 0 {w} {H}" role="img" aria-label="{label}">
  <rect width="{w}" height="{H}" rx="{H//2}" fill="{bg}"/>
  <circle cx="{H//2}" cy="{H//2}" r="15" fill="{fg}" fill-opacity="0.18"/>
  <text x="{H//2}" y="{H//2+5}" text-anchor="middle" font-family="DejaVu Sans Mono, Menlo, Consolas, monospace" font-size="{mono_size}" font-weight="700" fill="{fg}">{mono.replace("&","&amp;")}</text>
  <text x="{H+4}" y="{H//2+5}" font-family="DejaVu Sans, Verdana, Arial, sans-serif" font-size="15" font-weight="700" fill="{fg}">{label}</text>
</svg>
'''
    open(os.path.join(out, f + ".svg"), "w").write(svg)
