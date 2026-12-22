# Faster, safer Sahayak

**Why:** Sahayak took about 12 s per step in the October tests and had never run on a real phone. It must become
fast enough and safe enough to try on one, with measured before/after numbers.

**Source of ideas:** [Freefall](https://github.com/walidboulanouar/freefall) (MIT), a desktop voice agent. Its code is
macOS/Windows/Linux only, so ideas are reimplemented in Kotlin; no code is copied.

| Freefall idea | In Sahayak |
|---|---|
| Instant commands: a small grammar before any model call | Scroll, back, home, open app, volume, torch in Hindi/Hinglish/English |
| Wait for the screen to react, not a fixed sleep; say when nothing changed | Accessibility events decide when the screen has settled |
| Targets go stale: re-check before acting | Several actions per reply, each re-found on the current screen, else skipped |
| Keep the provider warm | One Claude Code process per help session instead of one per step |
| Commands run as they stream | First action starts while the reply is still being written |
| Per-step clocks | `TIMING` log line per step: observe, think, act, settle |

**Ours, not Freefall's:** consent parsing, prompt caching, `phone_status` and `open_settings` tools for "phone is broken" requests.

**Safety rules (non-negotiable)**
- "No" beats "yes" in any mix ("theek nahi hai", "mat karo", "not ok"). Silence is not a yes.
- A yes only unlocks a commit button if the question was about committing, and any ₹ amount on the button was in that question.
- A yes is used once. Long press and swipe-to-confirm go through the same gate.
- Instant commands never pay, send, book, delete or call.

**Rejected:** porting Freefall's code (wrong platform); a remote server driving the phone (parents' screens would pass
through another machine); deleting old screenshots from the history (it would break prompt caching, which saves more).

**Not in scope:** real-phone testing (next step, with Harleen), Play Store, new UI.
