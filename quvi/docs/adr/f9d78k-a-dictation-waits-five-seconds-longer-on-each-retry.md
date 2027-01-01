# f9d78k. A dictation waits five seconds longer on each retry, up to thirty — Decision Record

> Partly superseded 2026-10-24 by [but8cz](but8cz-a-dictation-tries-again-by-itself-up-to-the-thirty-second-try.md): a failed try is now followed by the next one by itself up to the 30 s try, unless the person turns 자동 재시도 off (§3 retry automatically).
> Date: 2026-10-24
> Affects: partly supersedes [w4n8tq](w4n8tq-a-dictation-waits-ten-seconds-and-keeps-what-it-could-not-write-down.md) §2 (3) · `../spec/console_chat.md` (I50 · §5 the start state) · `server/src/config/stt.properties.ts` · `server/src/modules/webchat/WebChatTranscribeService.ts` · `server/src/controllers/web-chat.controller.ts` · `contracts/src/chat.ts` · `web/src/chat/{composer,api,App}.tsx`

## 0. Summary / TL;DR

The first try of a recording still waits 10 seconds (w4n8tq). **Each 다시 시도 of the same recording waits 5 seconds
longer, and no try waits more than 30**: 10, 15, 20, 25, 30, 30 … (decided 2026-10-24). The screen counts the tries
of the recording it keeps and sends the count with the audio. The server sets the call's limit from it and caps it,
because the count comes from the browser.

## 1. Context

- w4n8tq kept a recording that did not become text and let the person try it again with one press. But the retry
  waited the same 10 s. If the recording could not be written down within 10 s the first time (a long recording, or
  a slow day at qap), the same audio usually needed more than 10 s again, so every retry failed the same way
  (reported 2026-10-24).
- The 10 s limit is in two places: the screen stops waiting, and the server's call to qap times out. A longer wait
  on the screen alone would still end at the server's 10 s. So both have to know which try this is.

## 2. Decision

1. **The wait grows by try**: try n waits `min(30, 10 + 5 × (n − 1))` seconds. A new recording starts again at try 1.
   Every 다시 시도 counts as a try, whatever ended the one before: the wait ran out, 취소, or a failure.
2. **The screen sends the try's number** as the form field `attempt` (left out on the first try). The server reads a
   whole number from 1 and takes anything else as 1. It uses the number only for the call's limit and caps that at
   30 s, so a crafted number cannot hold a call open longer.
3. **The start state gives the steps**: `waitSeconds` (10) as before, plus `waitStepSeconds` (5) and `waitMaxSeconds`
   (30). The screen works out each try's wait from them, so the shown "최대 n초" and the bar follow the try. A server
   without the two new fields waits the same on every try, as before.

## 3. Alternatives

- **A limit that grows with the recording's length** — offered and not taken in w4n8tq. The retry step answers the
  case where the person chose to wait longer, and leaves the first try at the 10 s the person will put up with.
- **Stop growing at 25 s, or at 60 s** (60 was the old limit before w4n8tq). 30 was chosen (decided 2026-10-24).
- **Retry automatically with a longer limit** — rejected in w4n8tq for the same reason: the person decides to wait.

## 4. Consequences

- A person who presses 다시 시도 four times waits at most 10 + 15 + 20 + 25 + 30 = 100 s in all, with the bar showing each
  try's limit.
- A server call can now take up to 30 s. When the screen stops waiting first (취소), the server's call may still run
  to its own limit and leave a `failed:timeout` timing line, as w4n8tq noted. The timing line does not record the
  try's number.
