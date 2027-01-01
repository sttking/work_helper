# y9f3kd. A dictation that failed can be saved as one file — Decision Record

⚠️ **Superseded by ADR [anp73e](anp73e-inside-the-console-one-voice-takes-all-speech-and-writes-words-down.md)** (2026-12-28) — the console has no dictation of its own; the voice writes words down.

> Date: 2026-12-28
> Decision: While a piece of a recording is not written down, the person can save the whole recording as one WAV file, the pieces that were
>   written included. The screen therefore holds every piece until the recording is in the box or dropped.
> Rejected: saving only the pieces that failed — fragments nobody can place without the rest; offering it for every recording — one that
>   was written down is not kept; saving by itself — a voice in the downloads folder nobody asked for
> Affects: `../spec/orchestrator_adapter.md` (AGH-I28)

## 1. Context

A piece that failed could be tried again ([kz7n3w](kz7n3w-a-dictation-is-as-long-as-the-person-speaks-and-is-written-down-in-pieces.md)),
but when the model stayed out of reach the only way on was to drop ten minutes of speech. q-play kept a failed dictation to hear and try
again ([w4n8tq](w4n8tq-a-dictation-waits-ten-seconds-and-keeps-what-it-could-not-write-down.md)); a file it gave only for a recorded meeting.

## 2. Decision

- **One file that plays.** The pieces lie end to end with no sample missing or twice, so under one WAV head they are the recording. When
  several recordings failed they follow each other in the order they were said.
- **Saving changes nothing else.** The recording stays to be tried again, left out or dropped.
- **In the page's memory only.** quring still stores no sound.

## 3. Consequences

- A recording takes 32 KB of memory a second until it is written down: 19 MB for ten minutes, 115 MB for an hour.
- Reloading the page still loses it. Keeping it in the browser's storage is a decision of its own, not taken here.
