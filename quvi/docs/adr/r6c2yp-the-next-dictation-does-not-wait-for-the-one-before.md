# r6c2yp. The next dictation does not wait for the one before — Decision Record

⚠️ **Superseded by ADR [anp73e](anp73e-inside-the-console-one-voice-takes-all-speech-and-writes-words-down.md)** (2026-12-28) — the console has no dictation of its own; the voice writes words down.

> Date: 2026-12-28
> Decision: The microphone can be pressed again while earlier recordings are written down, or kept because a piece failed. Each recording
>   holds its own place in the text, so the words stand in the order they were said. A message is not sent while words said for it are not
>   in the box.
> Rejected: holding later words back until the earlier ones are in — one failure would stop everything said after it; putting words at the
>   caret when they arrive, as before — the order would be that of the answers; sending by itself once the words are in — the person would
>   not have read them (AGH-I28); sending what is in the box and leaving the rest for the next message — it goes out with a hole
> Affects: `../spec/orchestrator_adapter.md` (AGH-I28)

## 1. Context

After the end of a recording the microphone was off until its words were in, seconds later, and for as long as a failed piece was kept
([kz7n3w](kz7n3w-a-dictation-is-as-long-as-the-person-speaks-and-is-written-down-in-pieces.md)). A person goes on thinking in those
seconds.

## 2. Decision

- **A place, not the caret.** The place is where the caret stood when the recording began. It moves with every edit of the text. What is
  typed right at it comes after the words, since it was typed after they were said. Of two recordings at one place the earlier stands first.
- **One microphone.** Recordings follow each other; they do not overlap. Discarding while one runs drops that one only.
- **A failed piece stays with its recording.** The row to try it again stands whenever nothing is being recorded, for all that failed.
- **Send waits for the person.** Pressing it while words are missing sends nothing and says why: still being written, or a part that
  failed, which the person first tries again, leaves out or discards. The same holds for asking on the side. Stopping an answer is never
  held back.
- **Words wait for a syllable.** Changing a box in which a syllable is being composed breaks it, so they go in when it is done.

## 3. Consequences

- Words no longer follow a caret the person moved while waiting.
- When the box is emptied by something other than sending from it, words still on their way go into the empty box.
- Each recording sends up to three pieces at a time, so several at once ask more of the model at the same moment.
