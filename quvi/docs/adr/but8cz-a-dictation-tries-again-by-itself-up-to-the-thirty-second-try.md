# but8cz. A dictation tries again by itself up to the thirty-second try, unless the person turns it off — Decision Record

> Date: 2026-10-24
> Affects: partly supersedes [w4n8tq](w4n8tq-a-dictation-waits-ten-seconds-and-keeps-what-it-could-not-write-down.md) §3 and [f9d78k](f9d78k-a-dictation-waits-five-seconds-longer-on-each-retry.md) §3 (retry automatically) · `../spec/console_chat.md` (I50 · §5 the start state) · `server/src/db/schema/console_user_pref.ts` · `server/src/modules/console/ConsolePrefService.ts` · `server/src/controllers/web-chat.controller.ts` · `contracts/src/chat.ts` · `web/src/chat/composer.tsx` · `web/src/settings/Settings.tsx`

## 0. Summary / TL;DR

**A recording that did not become text is sent again by itself**, with the next try's longer wait (f9d78k), as long
as the next try would wait longer than the one that ended — so the last automatic try is the 30 s one: 10, 15, 20, 25,
30. Only the 30 s try's failure keeps the recording for 다시 시도 as before. The wait running out and the server
failing both lead to the next try; 취소 never does. **설정 → 받아쓰기 → 자동 재시도** turns it off for the account;
an account that never chose has it on (decided 2026-10-24).

## 1. Context

- w4n8tq and f9d78k rejected retrying automatically: the person decides to wait, and an automatic retry doubles the
  wait before they learn anything.
- With f9d78k a failed recording usually needs several presses of 다시 시도 before a try is long enough. A person who
  wants the text pressed the same button up to four times, each after watching the bar run out (reported
  2026-10-24). For them the decision to wait was already made when they recorded.
- The person who would rather decide each time still can: the setting turns it off.

## 2. Decision

1. **With auto-retry on, a try that the wait or the server ended is followed at once by the next try** of the same
   recording, with that try's wait (f9d78k). It stops when the next try would not wait longer than the one that
   ended — the capped 30 s try, or every try on a server that gives no step (that one never retries by itself). Then
   the recording is kept with its reason, as w4n8tq says.
2. **취소 stops it.** A try ended with 취소 is kept as before and not followed. Leaving the screen drops it as before.
3. **One setting on the account**, `sttAutoRetry` in `GET/POST /settings/prefs` beside the other display settings,
   stored as a nullable column; null is on. A value that is not true or false is refused like any wrong
   field.
4. **The start state carries it** as `stt.autoRetry`; a server without it (an older one) gives nothing and the screen
   only retries on 다시 시도. A screen already open follows a change after it is reloaded.

## 3. Alternatives

- **A 30 s budget across all tries** (each try gets what is left of 30 s) — offered and not taken: it restarts a call
  that could have finished, and leaves the later tries shorter than the first.
- **One 30 s wait and no retry** when on — offered and not taken: a failure from the server would end at once, with no
  second try.
- **Retry on the wait running out only** — not taken (decided 2026-10-24): a failure from the server is retried too.
- **Off by default** — not taken (decided 2026-10-24); the setting exists for those who want to decide each time.
- **Store it on this device** like the theme — not taken; a dictation habit is the person's, not the browser's.

## 4. Consequences

- With it on, one recording can take up to 10 + 15 + 20 + 25 + 30 = 100 s before the person is shown that it was not
  written down, with the bar showing each try's limit. 취소 is the way out.
- A server that fails at once (qap down, a refused recording) is called five times in quick succession for one
  recording; each call leaves its own timing line. There is no pause between the tries.
- A refusal by qap itself (`X-QAP-Reject`) is also retried, so its error notice may be raised up to five times for one
  recording.
