"""python3 -m unittest tests/test_bridge.py"""
import importlib.util
import subprocess
import sys
import unittest
from pathlib import Path
from unittest import mock

REAL_POPEN = subprocess.Popen

spec = importlib.util.spec_from_file_location("bridge", Path(__file__).parent.parent / "bridge" / "bridge.py")
bridge = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bridge)


class FinishedActions(unittest.TestCase):
    def test_only_complete_actions_come_out(self):
        text = '{"actions": [{"tool": "tap", "element_id": 3}, {"tool": "type_text", "element_id": 1, "text": "Ludh'
        self.assertEqual(bridge.finished_actions(text), [{"tool": "tap", "element_id": 3}])

    def test_nothing_before_the_first_is_done(self):
        for text in ("", '{"act', '{"actions": [', '{"actions": [{"tool": "ta'):
            self.assertEqual(bridge.finished_actions(text), [])

    def test_brackets_and_quotes_inside_text(self):
        text = '{"actions": [{"tool": "say", "text": "bill }] \\"paid\\""}, {"tool": "finish"}]}'
        self.assertEqual([a["tool"] for a in bridge.finished_actions(text)], ["say", "finish"])

    def test_unknown_tools_never_reach_the_phone(self):
        self.assertEqual(bridge.finished_actions('{"actions": [{"tool": "rm"}, {"tool": "wait"}]}'), [{"tool": "wait"}])


class FakeClaude(unittest.TestCase):
    """Session against a stand-in `claude` that answers once and then exits."""

    def session(self, script):
        with mock.patch.object(bridge.subprocess, "Popen", lambda cmd, **kw: REAL_POPEN([sys.executable, "-c", script], **kw)):
            s = bridge.Session("prompt")
        self.addCleanup(s.close)
        return s

    REPLY = r'''
import json, sys
def ev(**e): print(json.dumps({"type": "stream_event", "event": e}), flush=True)
sys.stdin.readline()
ev(type="content_block_start", content_block={"type": "tool_use"})
ev(type="content_block_delta", delta={"partial_json": '{"actions": [{"tool": "press", "key": "back"}, '})
'''

    def test_dying_after_an_action_keeps_that_action_and_explains_the_next_step(self):
        s = self.session(self.REPLY)
        self.assertEqual(list(s.step([])), [{"tool": "press", "key": "back"}])
        s.proc.wait()
        with self.assertRaisesRegex(RuntimeError, "Claude Code stopped"):
            list(s.step([]))

    def test_dying_without_an_answer_is_an_error(self):
        with self.assertRaisesRegex(RuntimeError, "Claude Code stopped"):
            list(self.session("import sys; sys.stdin.readline()").step([]))


if __name__ == "__main__":
    unittest.main()
