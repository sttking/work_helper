# w4n8tq. A dictation waits ten seconds and keeps the recording it could not write down — Decision Record

> Partly superseded 2026-10-24 by [but8cz](but8cz-a-dictation-tries-again-by-itself-up-to-the-thirty-second-try.md): a failed try is now followed by the next one by itself up to the 30 s try, unless the person turns 자동 재시도 off (§3 retry automatically).
> Partly superseded 2026-10-24 by [f9d78k](f9d78k-a-dictation-waits-five-seconds-longer-on-each-retry.md): 다시 시도 waits 5 s longer than the try before, up to 30 s — not the same 10 s (§2 (3)).
> Date: 2026-10-23
> Affects: `../spec/console_chat.md` (I50 · §5 the start state · dictation) · ADR [dg50ar](dg50ar-the-composer-writes-a-recording-down-through-qap.md) (decision 8) · `server/src/config/stt.properties.ts` · `server/src/controllers/web-chat.controller.ts` · `contracts/src/chat.ts` · `web/src/chat/composer.tsx` · `web/src/chat/chat.css`

## 0. Summary / TL;DR

The point of the composer's microphone is speed: speaking is about three times faster than typing. A dictation that
keeps the person waiting loses that, and one that waits and then fails also loses what they said. So:

- **One call to qap may take 10 seconds, and the screen waits as long from sending** (decided 2026-10-23: "if I have
  to wait more than 10 seconds I would type"). The same 10 s for every recording length. The screen shows the seconds
  waited against the 10 and a 취소.
- **A recording that does not become text is kept in the screen** — the wait ran out, 취소, or the server could not
  write it down. The person can hear it, try it again with one press (the same audio, no speaking again), or drop it.
  The text field stays usable under it, so the person can type instead. It is not stored anywhere; leaving the
  screen or starting a new recording drops it.
- **The recording bar's level fills the bar at any width**: as many readings as fit, not a fixed 24.

## 1. Context

- Dictation sends a recording after it stops and waits for the whole text (dg50ar). The call to qap was allowed 60 s,
  an arbitrary number. The screen had no limit of its own and no sign of how long the wait might be.
- On any failure the screen said "받아쓰지 못했어요. 다시 말해 주세요" and dropped the recording. In the worst case a person
  spoke for two minutes, waited one minute, and had to say all of it again (reported 2026-10-23).
- The timing line of #1344 measures latency against recording length, but no reading of it from production was
  available when this was decided. The limit is set from what the person will put up with, not from a measurement.
- The recording bar's level showed the last 24 readings at a fixed size, so on a wide screen it filled a small part
  of the bar and read as a stalled progress bar (2026-10-23).

## 2. Decision

1. **10 seconds, flat.** `timeoutMs` is 10 000; the start state gives the screen `waitSeconds` (10), and the screen stops
   waiting that long after it sends, whether the call answers or not. A length-based limit (a base plus seconds per
   10 s of audio) was offered and not taken: past 10 s a person would rather type, whatever they recorded.
2. **The screen shows the wait**: "받아쓰는 중 · n초 / 최대 10초" with a bar that fills toward the limit, and 취소.
3. **A recording that does not become text is kept** at the head of the composer's box with the reason, ▶ listen,
   버리기 and 다시 시도. Trying again sends the same audio and waits the same 10 s. An empty answer (nothing heard) is not
   kept — there is nothing to try again. The recording lives only in the open screen, as it did while it was sent.
4. **The server's failure line no longer asks the person to say it again** — "받아쓰지 못했어요" — since the screen keeps
   the recording. This replaces that part of dg50ar decision 8; qap's own refusal is still a configuration fault that
   goes to the error notice.
5. **The level fills the bar**: one reading per 6 px of the level's width (a 3 px bar and a 3 px gap), measured
   again when the bar changes size, at most 400 kept. A browser that cannot measure the width shows 24.

## 3. Alternatives

- **A limit that grows with the recording** (for example 10 s plus 1 s per 10 s of audio, at most 30 s). Fairer to a
  long recording, but a two-minute recording would still keep the person waiting past the point where typing wins.
- **Keep 60 s until the timing lines are read.** Safe for the limit, but leaves the bad wait in place meanwhile, and
  keeping the recording does not depend on the number.
- **Replace the text field with the kept recording**. Hides the field the person may want to type
  in once the dictation has failed. Rejected.
- **Retry automatically.** Doubles the wait before the person learns anything. The person presses 다시 시도 instead.

## 4. Consequences

- A long recording on a slow day may hit 10 s where 60 s would have answered. The person sees why and has one press
  to try again. If the timing lines show this happens often, the number is changed here with the measurement.
- When the screen stops waiting, the server's call may still run to its own 10 s and leave a `failed:timeout` timing
  line. The two clocks start at different moments (the screen's at sending, the server's after the upload), so the
  screen gives up first when the upload is slow.
- The kept recording stays in browser memory until it is tried, dropped, replaced or the screen closes — under
  500 KB at the 120 s cap.
