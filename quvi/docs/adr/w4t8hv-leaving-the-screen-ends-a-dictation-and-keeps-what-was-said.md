# w4t8hv. Leaving the screen ends a dictation and keeps what was said — Decision Record

⚠️ **Superseded by ADR [anp73e](anp73e-inside-the-console-one-voice-takes-all-speech-and-writes-words-down.md)** (2026-12-28) — the console has no dictation of its own; the voice writes words down.

> Date: 2026-12-28
> Decision: When the conversation's screen is left while somebody dictates, the microphone is let go at once and the recording counts as
>   ended. Its words become that conversation's unsent text; a piece that could not be written down waits there with its sound.
> Rejected: going on recording on the next screen — a microphone nobody sees; dropping the recording, as before — a dictation has no cap
>   (kz7n3w), so one press on the rail could cost many minutes of speech; asking before the screen is left — the person has pressed
>   already, and the answer would always be to keep it; storing the sound to pick it up later — quring keeps no recording
> Affects: `../spec/orchestrator_adapter.md` (AGH-I28)

## 1. Context

[kz7n3w](kz7n3w-a-dictation-is-as-long-as-the-person-speaks-and-is-written-down-in-pieces.md) took the cap off dictation and left one
thing as it was: leaving the conversation's screen dropped every recording not in the box yet, the pieces already written included. Text typed into the same
box stays with its conversation when the person goes elsewhere.

## 2. Decision

- **The microphone goes with the screen.** The last sound is handed over (half a second at most), the device is released, and a notice
  on the next screen says that the recording ended and where the words are.
- **The words follow the unsent text.** They go in at their place in the conversation they were said in
  ([r6c2yp](r6c2yp-the-next-dictation-does-not-wait-for-the-one-before.md)), whichever screen stands when the answer comes. A new conversation that opens meanwhile takes them along, as it takes the typed text.
- **A failed piece waits there.** Coming back shows it with the same choices as before: try again, put in what was written, save, drop.
- **Memory of the page only.** Closing or reloading the page, or signing out, drops what is not written yet, as it drops unsent text.

## 3. Consequences

- The last piece is sent to the model although nobody pressed finish. Only discarding keeps it from being sent.
- An installed app that waits for a quiet moment to restart into a new version waits for these pieces too.
- An input that is not a conversation's (one with no unsent text of its own) still drops the recording with its screen.
