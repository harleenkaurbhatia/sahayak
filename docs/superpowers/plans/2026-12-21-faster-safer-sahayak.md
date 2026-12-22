# Faster, safer Sahayak: implementation plan

**Spec:** ../specs/2026-12-21-faster-safer-sahayak-design.md
**Execution:** inline, test-first. JVM unit tests for logic; `tests/run_scenarios.py` on emulators for behaviour.

- [x] 0. Baseline: old build + old bridge on the scenarios (`before-*.json`), including insurance-form, signup, cab, cab-refused, broken-dns, disabled-app
- [x] 1. `Consent.kt`: `isYes(answer)`, `ConsentGate.onAnswer(question, answer)`, `ConsentGate.check(label): String?`; wired into tap, tap_at, long_press, sideways scroll
- [x] 2. `ScreenWatch.kt`: `onEvent()`, `suspend awaitSettled(): Boolean` (true = something changed); replaces the 1200 ms sleep
- [x] 3. `StepRunner.kt`: `begin()`, `suspend act(name, input): String`; re-finds elements by signature, skips stale ones; used by both brains
- [x] 4. `InstantCommands.kt`: `matchInstant(text): Instant?`
- [x] 5. `phone_status`, `open_settings` tools
- [x] 6. Bridge: one warm process per session, streamed actions; `Agent.kt`: streaming + prompt caching
- [x] 7. After: same scenarios, both suites; README and retro

**Review focus:** mixed yes/no answers; a button whose label changes between the question and the tap; an app that never
stops animating; duplicate elements after a list reloads; the parent tapping stop mid-reply.
