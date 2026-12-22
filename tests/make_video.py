#!/usr/bin/env python3
"""Joins the scenario recordings into one video, with a title card before each and the verified result after."""
import json
import subprocess
import sys
import textwrap
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "tests" / "results"
SPEED = float(sys.argv[1]) if len(sys.argv) > 1 else 1.0  # e.g. 4 = agent footage at 4x, cards stay readable
# Optional: a results file (or several, comma-separated), the clips in order, an output name and a headline.
FILES = sys.argv[2].split(",") if len(sys.argv) > 2 else ["results.json"]
ORDER_ARG = sys.argv[3].split(",") if len(sys.argv) > 3 else None
OUT_ARG = sys.argv[4] if len(sys.argv) > 4 else None
HEADLINE = sys.argv[5] if len(sys.argv) > 5 else "When something goes wrong on Papa's phone"
OUT = ROOT / "demo" / (OUT_ARG or ("sahayak-phone-problems.mp4" if SPEED != 1 else "sahayak-phone-problems-realtime.mp4"))
W, H = 720, 1600
FONT = "/System/Library/Fonts/Supplemental/Arial Unicode.ttf"
ORDER = ORDER_ARG or ["airplane", "dnd", "inverted", "tiny-text", "dark-screen", "missing-icon", "camera-permission", "scareware"]


def short(text, limit=300):
    """Cut a long report at the last full sentence that fits."""
    if len(text) <= limit:
        return text
    cut = text[:limit]
    end = max(cut.rfind(". "), cut.rfind("; "))
    return cut[: end + 1] if end > 80 else cut.rsplit(" ", 1)[0] + "…"


def card(path, lines, bg="#202124"):
    img = Image.new("RGB", (W, H), bg)
    d = ImageDraw.Draw(img)
    y = 420
    for text, size, color in lines:
        f = ImageFont.truetype(FONT, size)
        for row in textwrap.wrap(text, width=max(10, int(W / (size * 0.55)))) or [""]:
            w = d.textlength(row, font=f)
            d.text(((W - w) / 2, y), row, font=f, fill=color)
            y += int(size * 1.35)
        y += 30
    img.save(path)


def still(png, seconds, dest):
    subprocess.run(["ffmpeg", "-y", "-v", "error", "-loop", "1", "-t", str(seconds), "-i", str(png),
                    "-f", "lavfi", "-t", str(seconds), "-i", "anullsrc=r=44100:cl=mono",
                    "-vf", f"scale={W}:{H},format=yuv420p,fps=30", "-c:v", "libx264", "-c:a", "aac",
                    "-shortest", str(dest)], check=True)


def normalize(src, dest):
    subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", str(src),
                    "-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono",
                    "-vf", f"setpts=PTS/{SPEED},scale={W}:{H}:force_original_aspect_ratio=decrease,pad={W}:{H}:(ow-iw)/2:(oh-ih)/2,fps=30,format=yuv420p",
                    "-c:v", "libx264", "-crf", "24", "-c:a", "aac", "-shortest", str(dest)], check=True)


results = {r["id"]: r for f in FILES for r in json.loads((RES / f).read_text())}
tmp = RES / "tmp"
tmp.mkdir(exist_ok=True)
parts = []

passed = sum(results[i]["passed"] for i in ORDER if i in results)
card(tmp / "intro.png", [("Sahayak", 64, "#ffffff"),
                         (HEADLINE, 32, "#bdc1c6"),
                         (f"{len([i for i in ORDER if i in results])} tasks, asked for by voice", 30, "#8ab4f8"),
                         ("Each result checked on the device afterwards", 24, "#9aa0a6")]
     + ([(f"Phone footage shown at {SPEED:g}x speed", 22, "#9aa0a6")] if SPEED != 1 else []))
still(tmp / "intro.png", 4, tmp / "000.mp4")
parts.append(tmp / "000.mp4")

for n, sid in enumerate(ORDER, 1):
    r = results.get(sid)
    if not r or not (RES / f"{sid}.mp4").exists():
        continue
    card(tmp / f"{sid}-a.png", [(f"Task {n}", 28, "#8ab4f8"), (r["title"], 40, "#ffffff"),
                                ("Papa says:", 26, "#9aa0a6"), (f"“{r['said_by_parent']}”", 30, "#fdd663")]
         + ([(f"Shown at {SPEED:g}x speed", 20, "#9aa0a6")] if SPEED != 1 else []))
    still(tmp / f"{sid}-a.png", 4, tmp / f"{n:02d}a.mp4")
    normalize(RES / f"{sid}.mp4", tmp / f"{n:02d}b.mp4")
    verdict = ("✓ Done, checked on device", "#81c995") if r["passed"] else ("✗ Not done", "#f28b82")
    card(tmp / f"{sid}-c.png", [(verdict[0], 40, verdict[1]),
                                (f"{r['steps']} steps · {r['seconds']} s", 26, "#9aa0a6"),
                                ("Report sent to the family:", 24, "#9aa0a6"), (short(r["report"]), 24, "#e8eaed")])
    still(tmp / f"{sid}-c.png", 5, tmp / f"{n:02d}c.mp4")
    parts += [tmp / f"{n:02d}a.mp4", tmp / f"{n:02d}b.mp4", tmp / f"{n:02d}c.mp4"]

card(tmp / "outro.png", [(f"{passed} / {len([i for i in ORDER if i in results])} done", 56, "#81c995"),
                         ("github.com/harleenkaurbhatia/sahayak", 26, "#8ab4f8")])
still(tmp / "outro.png", 4, tmp / "999.mp4")
parts.append(tmp / "999.mp4")

(tmp / "all.txt").write_text("".join(f"file '{p}'\n" for p in parts))
subprocess.run(["ffmpeg", "-y", "-v", "error", "-f", "concat", "-safe", "0", "-i", str(tmp / "all.txt"),
                "-c:v", "libx264", "-crf", "24", "-c:a", "aac", "-movflags", "+faststart", str(OUT)], check=True)
print(OUT)
