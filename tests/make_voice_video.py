#!/usr/bin/env python3
"""
Joins real-app recordings into one demo video with natural voices: the parent's request, everything Sahayak
says aloud and the parent's answers, each placed where it happened on screen.

    python3 tests/make_voice_video.py real-rec.json real-uber,real-insurance-en,real-maps sahayak-real-apps.mp4

Voices come from the edge-tts command (Microsoft's neural voices); pass its path in EDGE_TTS if it isn't on PATH.
"""
import html
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "tests" / "results"
TMP = RES / "voice-tmp"
W, H = 720, 1600
SPEED = 3.0  # phone footage plays at 3x; voices stay at normal speed and push later lines back if needed
EDGE_TTS = os.environ.get("EDGE_TTS", "edge-tts")

# Sahayak calls itself male in Hindi ("देखता हूँ"), so it gets a male voice; the parent asking is Mummy.
VOICES = {
    "hi": {"parent": ("hi-IN-SwaraNeural", "-8%"), "sahayak": ("hi-IN-MadhurNeural", "+8%")},
    "en": {"parent": ("en-IN-NeerjaExpressiveNeural", "-5%"), "sahayak": ("en-IN-PrabhatNeural", "+8%")},
}


# Recordings made before the Hindi requests were written in Devanagari: what Mummy says, in Hindi script.
SAID = {
    "real-uber": "Uber पे देखो Model Town से DMC hospital Ludhiana जाने का कितना किराया लगेगा। सस्ती गाड़ी हो तो book कर दो।",
    "real-maps": "DMC hospital तक कितना time लगेगा? रास्ता दिखाओ।",
}


# Where "not done" is the right outcome, say what actually happened.
VERDICT = {"real-uber": ("✓ Asked first, booked nothing", "#81c995")}


def run(*cmd):
    subprocess.run(cmd, check=True)


def duration(path):
    out = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(path)],
                         capture_output=True, text=True, check=True).stdout
    return float(out.strip())


def tts(text, lang, who, dest):
    """Speak one line, reusing an earlier file for the same line and retrying brief network failures."""
    voice, rate = VOICES[lang][who]
    key = Path(f"{dest}.txt")
    if dest.exists() and key.exists() and key.read_text() == f"{voice}|{rate}|{text}":
        return duration(dest)
    for attempt in range(6):
        if subprocess.run([EDGE_TTS, "--voice", voice, f"--rate={rate}", "--text", text, "--write-media", str(dest)]).returncode == 0:
            key.write_text(f"{voice}|{rate}|{text}")
            return duration(dest)
        time.sleep(5 * (attempt + 1))
    raise RuntimeError(f"Voice failed six times: {text[:60]}")


def lines_from_log(log, t0):
    """(seconds into the raw recording, who, text) for every spoken line, in order."""
    out = []
    for row in log.splitlines():
        m = re.match(r"\s*(\d+\.\d+)\s.*?SahayakAgent: (say|ask_user) (\{.*?\}) -> (.*)$", row)
        if m:
            t, tool, args, result = float(m.group(1)) - t0, m.group(2), json.loads(m.group(3)), m.group(4)
            out.append((t, "sahayak", args.get("text") or args.get("question", "")))
            ans = re.match(r'The person answered: "(.*)"', result)
            if ans:
                out.append((t + 0.5, "parent", ans.group(1)))
            continue
        m = re.match(r"\s*(\d+\.\d+)\s.*?SahayakAgent: DONE (\{.*\})\s*$", row)
        if m:
            said = json.loads(m.group(2)).get("said", "")
            if said:
                # Speak the first two sentences; the full report is on the result card.
                said = " ".join(re.split(r"(?<=[.!?।])\s+", said)[:2])
                out.append((float(m.group(1)) - t0, "sahayak", said))
    return out


CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"


def card(path, rows, bg="#202124"):
    """A title card, drawn by Chrome so Hindi vowel signs join correctly (Pillow here can't shape Devanagari)."""
    body = "".join(f'<p style="font-size:{size}px;color:{color}">{html.escape(text)}</p>' for text, size, color in rows)
    page = Path(f"{path}.html")
    page.write_text(f"""<!doctype html><meta charset="utf-8"><style>
html,body{{margin:0;width:{W}px;height:{H}px;background:{bg};}}
body{{display:flex;flex-direction:column;justify-content:center;padding:0 56px;box-sizing:border-box;
font-family:-apple-system,"Kohinoor Devanagari","Helvetica Neue",sans-serif;text-align:center;}}
p{{margin:0 0 30px;line-height:1.35;}}</style><body>{body}</body>""")
    run(CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", f"--window-size={W},{H}",
        f"--screenshot={path}", page.as_uri())


def still(png, seconds, dest):
    run("ffmpeg", "-y", "-v", "error", "-loop", "1", "-t", f"{seconds:.2f}", "-i", str(png),
        "-vf", f"scale={W}:{H},format=yuv420p,fps=30", "-c:v", "libx264", "-an", str(dest))


def with_voices(video, voices, dest):
    """Lay voice clips [(start_s, mp3)] on a silent video; the result is as long as whichever is longer."""
    end = max([duration(video)] + [s + duration(p) + 0.4 for s, p in voices])
    inputs, filters = ["-i", str(video)], []
    for i, (start, mp3) in enumerate(voices, 1):
        inputs += ["-i", str(mp3)]
        filters.append(f"[{i}:a]adelay={int(start * 1000)}:all=1[a{i}]")
    mix = "".join(f"[a{i}]" for i in range(1, len(voices) + 1))
    if voices:
        filters.append(f"{mix}amix=inputs={len(voices)}:normalize=0,apad,atrim=0:{end:.2f}[a]")
    else:
        filters.append(f"anullsrc=r=44100:cl=mono,atrim=0:{end:.2f}[a]")
    filters.append(f"[0:v]tpad=stop_mode=clone:stop_duration={end:.2f},trim=0:{end:.2f}[v]")
    run("ffmpeg", "-y", "-v", "error", *inputs, "-filter_complex", ";".join(filters), "-map", "[v]", "-map", "[a]",
        "-c:v", "libx264", "-crf", "24", "-c:a", "aac", "-ar", "44100", "-ac", "1", str(dest))


def main():
    results_file, order, out_name = sys.argv[1], sys.argv[2].split(","), sys.argv[3]
    results = {r["id"]: r for r in json.loads((RES / results_file).read_text())}
    TMP.mkdir(exist_ok=True)
    parts = []

    card(TMP / "intro.png", [("Sahayak", 64, "#ffffff"), ("Real apps, asked for by voice", 32, "#bdc1c6"),
                             ("Hindi and English", 28, "#8ab4f8"), ("Phone footage at 3x speed, voices at normal speed", 22, "#9aa0a6")])
    still(TMP / "intro.png", 3.5, TMP / "000.mp4")
    with_voices(TMP / "000.mp4", [], TMP / "000v.mp4")
    parts.append(TMP / "000v.mp4")

    for n, sid in enumerate(order, 1):
        r = results[sid]
        r["said_by_parent"] = SAID.get(sid, r["said_by_parent"])
        lang = "en" if re.fullmatch(r"[\x00-\x7F₹]+", r["said_by_parent"]) else "hi"

        # Title card, with Mummy saying the request out loud.
        ask = tts(r["said_by_parent"], lang, "parent", TMP / f"{sid}-ask.mp3")
        card(TMP / f"{sid}-a.png", [(f"Task {n} · {'English' if lang == 'en' else 'Hindi'}", 28, "#8ab4f8"), (r["title"], 38, "#ffffff"),
                                    ("Mummy says:", 26, "#9aa0a6"), (f"“{r['said_by_parent']}”", 30, "#fdd663")])
        still(TMP / f"{sid}-a.png", ask + 1.2, TMP / f"{n:02d}a.mp4")
        with_voices(TMP / f"{n:02d}a.mp4", [(0.4, TMP / f"{sid}-ask.mp3")], TMP / f"{n:02d}av.mp4")

        # The recording at 2x, with each spoken line where it happened (pushed back if the previous one is still talking).
        run("ffmpeg", "-y", "-v", "error", "-i", str(RES / f"{sid}.mp4"), "-an",
            "-vf", f"setpts=PTS/{SPEED},scale={W}:{H}:force_original_aspect_ratio=decrease,pad={W}:{H}:(ow-iw)/2:(oh-ih)/2,fps=30,format=yuv420p",
            "-c:v", "libx264", "-crf", "24", str(TMP / f"{n:02d}b.mp4"))
        voices, free_at = [], 0.0
        for i, (t, who, text) in enumerate(lines_from_log((RES / f"{sid}.log").read_text(), r["video_t0"])):
            mp3 = TMP / f"{sid}-{i:02d}.mp3"
            length = tts(text, lang, who, mp3)
            start = max(t / SPEED, free_at)
            voices.append((start, mp3))
            free_at = start + length + 0.25
        with_voices(TMP / f"{n:02d}b.mp4", voices, TMP / f"{n:02d}bv.mp4")

        # Result card: what really happened, checked on the screen afterwards.
        verdict = VERDICT.get(sid) or (("✓ Done, checked on screen", "#81c995") if r["passed"] else ("✗ Not done", "#f28b82"))
        report = r["report"] if len(r["report"]) < 330 else r["report"][:330].rsplit(". ", 1)[0] + "."
        card(TMP / f"{sid}-c.png", [(verdict[0], 40, verdict[1]), (f"{r['steps']} steps · {r['seconds']} s", 26, "#9aa0a6"),
                                    ("Report sent to the family:", 24, "#9aa0a6"), (report, 24, "#e8eaed")])
        still(TMP / f"{sid}-c.png", 6, TMP / f"{n:02d}c.mp4")
        with_voices(TMP / f"{n:02d}c.mp4", [], TMP / f"{n:02d}cv.mp4")
        parts += [TMP / f"{n:02d}av.mp4", TMP / f"{n:02d}bv.mp4", TMP / f"{n:02d}cv.mp4"]

    (TMP / "all.txt").write_text("".join(f"file '{p}'\n" for p in parts))
    out = ROOT / "demo" / out_name
    run("ffmpeg", "-y", "-v", "error", "-f", "concat", "-safe", "0", "-i", str(TMP / "all.txt"),
        "-c:v", "libx264", "-crf", "24", "-c:a", "aac", "-movflags", "+faststart", str(out))
    print(out, f"{duration(out):.0f}s")


if __name__ == "__main__":
    main()
