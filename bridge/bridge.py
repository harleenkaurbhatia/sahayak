#!/usr/bin/env python3
"""
Sahayak bridge: lets the phone app use Claude Code on this computer as its brain, so no API key
is stored on the phone. It uses whatever account `claude` is already logged in with.

    python3 bridge/bridge.py
    adb reverse tcp:8765 tcp:8765     # phone/emulator -> this computer, over USB/adb only

Each help session keeps one `claude` process open, so only the first step pays for starting it. The app POSTs
the current screen to /step and gets one JSON line per action, each sent the moment the model has finished
writing it, then a last line {"done": true}.
"""
import json
import os
import subprocess
import sys
import tempfile
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HOST, PORT = "127.0.0.1", int(os.environ.get("SAHAYAK_PORT", 8765))
MODEL = os.environ.get("SAHAYAK_MODEL", "opus")  # same family as the app's API mode
STEP_TIMEOUT = 120
IDLE_TIMEOUT = 600
STOPPED = "Claude Code stopped. Check that `claude` works and is logged in on this computer."
WORKDIR = tempfile.mkdtemp(prefix="sahayak-bridge-")  # neutral cwd: no project CLAUDE.md gets loaded

TOOLS = ["tap", "tap_at", "long_press", "type_text", "scroll", "press", "open_app",
         "open_settings", "app_info", "phone_status", "volume", "torch", "wait", "say", "ask_user", "finish"]
SCHEMA = {
    "type": "object",
    "properties": {
        "actions": {
            "type": "array",
            "minItems": 1,
            "items": {
                "type": "object",
                "properties": {
                    "tool": {"type": "string", "enum": TOOLS},
                    "element_id": {"type": "integer"},
                    "x": {"type": "integer"},
                    "y": {"type": "integer"},
                    "text": {"type": "string"},
                    "direction": {"type": "string", "enum": ["up", "down", "left", "right"]},
                    "key": {"type": "string", "enum": ["back", "home", "recents", "notifications"]},
                    "name": {"type": "string"},
                    "page": {"type": "string"},
                    "change": {"type": "string", "enum": ["up", "down", "max"]},
                    "state": {"type": "string", "enum": ["on", "off"]},
                    "seconds": {"type": "integer"},
                    "question": {"type": "string"},
                    "say_to_person": {"type": "string"},
                    "report_for_child": {"type": "string"},
                },
                "required": ["tool"],
            },
        }
    },
    "required": ["actions"],
}


def finished_actions(text):
    """The actions fully written so far in a partial {"actions": [...]} reply."""
    start = text.find("[")
    out, pos, decoder = [], start + 1, json.JSONDecoder()
    while start >= 0:
        while pos < len(text) and text[pos] in " ,\n\t":
            pos += 1
        try:
            action, pos = decoder.raw_decode(text, pos)
        except json.JSONDecodeError:
            break
        if isinstance(action, dict) and action.get("tool") in TOOLS:
            out.append(action)
    return out


class Session:
    """One help session: a `claude` process that stays open between steps."""

    def __init__(self, system_prompt):
        self.id = uuid.uuid4().hex
        self.system_prompt = system_prompt
        self.used = time.time()
        self.busy = False  # the last reply's closing events haven't been read yet
        self.proc = subprocess.Popen(
            ["claude", "-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose",
             "--include-partial-messages", "--json-schema", json.dumps(SCHEMA), "--system-prompt", system_prompt,
             "--model", MODEL, "--effort", "low",
             "--tools", "",                # Claude Code only decides; the phone executes
             "--strict-mcp-config",        # don't load this computer's MCP servers,
             "--setting-sources", "",      # plugins or hooks: they slow every step and add unrelated instructions
             "--no-session-persistence"],  # don't keep the parent's screens on disk
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, cwd=WORKDIR)

    def close(self):
        self.proc.kill()
        self.proc.wait()
        for pipe in (self.proc.stdin, self.proc.stdout):
            try:
                pipe.close()
            except OSError:  # unsent data for a process that is already gone
                pass

    def events(self):
        for line in self.proc.stdout:
            try:
                yield json.loads(line)
            except json.JSONDecodeError:
                continue

    def step(self, content):
        """Yields actions as they are written. Raises RuntimeError with a readable reason when there are none."""
        self.used = time.time()
        watchdog = threading.Timer(STEP_TIMEOUT, self.proc.kill)
        watchdog.start()
        try:
            if self.busy:
                self.finish_reading()
            self.busy = True
            self.proc.stdin.write(json.dumps({"type": "user", "message": {"role": "user", "content": content}}) + "\n")
            self.proc.stdin.flush()
            sent, text, reading = 0, "", False
            for e in self.events():
                if e.get("type") == "result":
                    self.busy = False
                    if not sent:
                        raise RuntimeError(str(e.get("result") or "no actions in the reply")[:300])
                    return
                ev = e.get("event", {}) if e.get("type") == "stream_event" else {}
                kind = ev.get("type")
                if kind == "content_block_start":
                    reading, text = ev["content_block"].get("type") == "tool_use", ""
                elif kind == "content_block_delta" and reading:
                    text += ev["delta"].get("partial_json", "")
                    ready = finished_actions(text)
                    for action in ready[sent:]:
                        sent += 1
                        yield action
                elif kind == "content_block_stop" and reading and sent:
                    return  # the rest is bookkeeping; read it while the phone acts
            if not sent:
                raise RuntimeError(STOPPED)
        except BrokenPipeError:  # the process died between steps
            raise RuntimeError(STOPPED) from None
        finally:
            watchdog.cancel()

    def finish_reading(self):
        for e in self.events():
            if e.get("type") == "result":
                break
        self.busy = False


SESSIONS, SPARE, LOCK = {}, {}, threading.Lock()


def warm(system_prompt):
    """Start a process ahead of time, while the parent is still speaking."""
    with LOCK:
        for old in list(SPARE.values()):
            if old.system_prompt == system_prompt and old.proc.poll() is None:
                return
            SPARE.pop(old.id).close()
        s = Session(system_prompt)
        SPARE[s.id] = s


def session_for(body):
    with LOCK:
        for s in list(SESSIONS.values()):
            if time.time() - s.used > IDLE_TIMEOUT:
                SESSIONS.pop(s.id).close()
        s = SESSIONS.get(body.get("session") or "")
        if s is None:
            if not body.get("request"):
                raise RuntimeError("this help session has ended")
            s = next((x for x in SPARE.values() if x.system_prompt == body["system_prompt"] and x.proc.poll() is None), None)
            if s:
                SPARE.pop(s.id)
            else:
                s = Session(body["system_prompt"])
            SESSIONS[s.id] = s
        return s


def end_session(s):
    with LOCK:
        SESSIONS.pop(s.id, None)
    s.close()


def content_for(body):
    parts = []
    if body.get("request"):
        parts.append(f'The person said: "{body["request"]}"')
    if body.get("results"):
        parts.append("Results of your last actions:\n" + "\n".join(body["results"]))
    parts.append("Current screen elements:\n" + body["elements"])
    content = [{"type": "text", "text": "\n\n".join(parts)}]
    if body.get("screenshot"):
        content.append({"type": "image",
                        "source": {"type": "base64", "media_type": "image/jpeg", "data": body["screenshot"]}})
    else:
        content[0]["text"] += "\n(Screenshot blocked by this app.)"
    return content


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        self.send_response(200 if self.path in ("/step", "/warm", "/end") else 404)
        self.send_header("Content-Type", "application/x-ndjson")
        self.end_headers()
        if self.path == "/warm":
            warm(body["system_prompt"])
        elif self.path == "/end":
            with LOCK:
                s = SESSIONS.get(body.get("session") or "")
            if s:
                end_session(s)
        elif self.path == "/step":
            self.step(body)

    def step(self, body):
        started = time.time()
        if body.get("request"):
            print(f'\n🎤 "{body["request"]}"')
        s, error, over = None, None, False
        try:
            s = session_for(body)
            for a in s.step(content_for(body)):
                args = {k: v for k, v in a.items() if k != "tool"}
                print(f"  → {a['tool']} {json.dumps(args, ensure_ascii=False)}  ({time.time() - started:.1f}s)")
                self.line({"action": a, "session": s.id})
        except (BrokenPipeError, ConnectionResetError):
            error, over = "the phone hung up (session stopped)", True
        except Exception as e:  # noqa: BLE001 - report anything back to the phone
            error, over = str(e), True
        if error:
            print(f"  ! {error}")
        sys.stdout.flush()
        if s and over:
            end_session(s)
        try:
            self.line({"done": True, "session": s.id if s else None, "error": error})
        except OSError:
            pass

    def line(self, data):
        self.wfile.write((json.dumps(data) + "\n").encode())
        self.wfile.flush()

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    print(f"Sahayak bridge on http://{HOST}:{PORT}  (run: adb reverse tcp:8765 tcp:{PORT})")
    try:
        ThreadingHTTPServer((HOST, PORT), Handler).serve_forever()
    finally:
        for s in [*SESSIONS.values(), *SPARE.values()]:
            s.close()
