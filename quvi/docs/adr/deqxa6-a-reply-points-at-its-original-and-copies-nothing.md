# deqxa6. A reply points at its original and copies nothing — Decision Record

> Date: 2026-11-17
> Affects: `../spec/messages.md` (Vocabulary, I11, §4 Sending and Reading) · `server/src/db/schema/person_message.ts` · `server/drizzle/0134_message_reply.sql` · `server/src/modules/messages/PersonMessageService.ts` · `server/src/controllers/messages.controller.ts` · `web/src/messages/Thread.tsx` · #1768

## 0. Summary / TL;DR

A 메시지 can be sent as a reply to another 메시지 of its thread (#1768). The reply stores the original's id and nothing of
its words; reading draws who wrote the original and its first line from the original as it is now, or says it is gone. A
휘발 메시지 cannot be replied to, because it is shown once; a reply may itself be a 휘발 메시지.

## 1. Context

- With many messages piled up in a thread there was no way to say which one an answer is for.
- A 메시지 is kept 7 days and a taken-back one disappears at once (messages I2, I7). A quote that carried a copy of the
  words would keep a taken-back message on screen, and one that outlived the original's 7 days would keep its words
  past them.
- A 휘발 메시지's words are given to each recipient once (I5). A quote of it would be a second showing.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What a reply stores | One nullable number, `reply_to_id`, on the message row. No words, no files, no sender | decided 2026-11-17 | The original stays the only copy, so I2 and I7 hold for the quote too |
| (2) What a reader gets | `quote`: the original's sender's name, its first non-empty line (80 characters at most; empty for files only) and its file count — or `gone` | decided 2026-11-17 | An edit of the original shows in every quote at once |
| (3) When it is gone | The original is not among the thread's shown messages: taken back, past its 7 days, or its row deleted | decided 2026-11-17 | The same test that hides the original hides its quote, with no second rule |
| (4) What may be replied to | A sent `MESSAGE` of the same thread, not taken back, within its 7 days. Anything else is refused with one sentence; a 휘발 메시지 gets its own | decided 2026-11-17 | A 휘발 메시지 is read once (I5); another thread's number must not read its first line |
| (5) A reply that is a 휘발 메시지 | Allowed. It carries the pointer while it holds its words and loses it when they are emptied | decided 2026-11-17 | The audit record stays without words (I10) |
| (6) A reply to a reply | Allowed; the quote is the original's first line only, never a chain | decided 2026-11-17 | One level is what a chat quote shows |
| (7) A scheduled reply | Allowed. The original is looked at when the reply is sent into the thread and again at every reading | decided 2026-11-17 | It is the same pointer |
| (8) The screen | A right click (a long press on a touch screen) on a 메시지 bubble opens a menu with [답글]; my own bubble's ⋯ menu gets [답글] as well. On a touch screen a drag of the bubble to the right replies at once, as in the phone's other chats. A bar above the box says who is answered and the first line, with ✕. The quote in the bubble takes the eye to the original; a gone one reads "삭제된 메시지" | decided 2026-11-17, from #1768 and the drag added in review | The drag is the gesture people already know on a phone; the long press stays because #1768 asked for it and the menu holds the other actions |
| (9) The touch numbers | Long press 500 ms; a finger that moved less than 10 px is still resting; a drag of 56 px or more to the right replies (the bubble follows the finger up to 80 px); a drag starting within 24 px of the left edge is left to the browser's back gesture | arbitrary | A touch screen's usual values |

## 3. Alternatives

- **A foreign key with `ON DELETE SET NULL`.** Deleting the original would leave null, which is also what a message
  that replies to nothing holds — the two could not be told apart, and the reply would stop looking like a reply
  instead of showing "삭제된 메시지". The column holds a number that is never reused (a serial), so a number with no row
  is the whole meaning of gone. Not chosen; the cost is that the database does not check the number.
- **Copy the first line into the reply.** Simple to draw, but it keeps a taken-back message's words and does not follow
  an edit. Not chosen.
- **Quote a 휘발 메시지.** It would show its words a second time. Not chosen.
- **Show the quote only to who the original reached.** Every person of the thread reads the original, so there is
  nothing to hide.

## 4. Consequences

- A reply sent while the original is taken back lapses on screen: the bar above the box goes and a send carries no
  pointer. One sent just before is refused with one sentence.
- The push and the toast of a reply do not carry the quote, and no screen gathers replies (out of scope in #1768).
- Not looked at in a running app: the right click and the long press on a real device. They are tested against the
  events a browser sends, and a phone that sends no context menu for a long press is covered by the timer. The drag's
  numbers are guesses to be tuned on a phone.
