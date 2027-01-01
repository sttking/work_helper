# h7sm2q. The recording bar can send what it writes down, as a choice beside finishing it — Decision Record

> Date: 2026-10-25
> Decision: The recording bar gets 보내기 beside 끝내기. 끝내기 still puts the text in the composer as a draft; 보내기 waits for the whole text and then sends what the composer holds, through the composer's own send. A recording that does not become text sends nothing.
> Rejected: send the text as soon as any of it is back (there is one pass; a later draft pass must not be sent) — a misheard first pass becomes the turn; auto-send for every recording (dg50ar §3) — the person can no longer read before it goes; a separate dictation-only send path — a second way to send with its own checks; marking a sent message as dictated — needs a field on the message for a hint the text already gives.
> Affects: partly supersedes [dg50ar](dg50ar-the-composer-writes-a-recording-down-through-qap.md) decision 4 · `../spec/console_chat.md` (I50 · §5 the screen · §5 the composer's box · §6) · `web/src/chat/composer.tsx` · `web/src/chat/texts.ts` · `web/src/chat/chat.css` · [#1344](https://github.com/daquv-core/q-play/issues/1344)

## 0. Summary / TL;DR

While a recording runs, the bar holds 버리기, the time and the level, and 끝내기. It now also holds **보내기**, at the end
where the composer's send button stands. 끝내기 does what it did: the text goes into the composer at the caret, and the
person reads it and sends it. 보내기 is one press instead of two. The recording is written down exactly as for 끝내기,
with the same wait, retries and 취소. Once the text is in, the composer sends what it holds, as its send button would.
If the recording does not become text, nothing is sent, and the kept recording says so. A sent message shows the
words as they were heard, and a misheard sentence is corrected in the next turn.

## 1. Context

- dg50ar decision 4 kept dictated text as a draft: "a misheard sentence costs a correction, not a conversation turn".
  Its alternatives rejected auto-send after transcription: a misheard sentence becomes a turn, and the person never
  sees what the model heard.
- The Gemini app's recording has two ways to end it (observed, not checked against any docs; #1344, 2026-10-22).
  **Stop** puts the speech into the input box to read and send. **Send** sends it straight to the agent.
  - What dg50ar rejected was sending as the *only* behaviour. Here sending is a choice the person makes while
    recording, when they accept the risk, so "the person never sees what the model heard" no longer holds.
  - "A misheard sentence becomes a turn" still holds when they choose it; this record says how that is handled.
- There is one transcription pass today, so its answer is the whole and final text. A fast draft replaced later is
  only a candidate (dg50ar decision 10, #1344). #1344 asks that send wait for the accurate text if that is ever built.
- The bar already waits, retries and keeps a recording it could not write down (w4n8tq, f9d78k, but8cz). Sending must
  not get a second version of any of that.
- When the text comes back, the composer puts it at the caret. The text field is not on screen while the bar is, so
  its caret is the start when it comes back. The text then landed before what the person had typed — seen in the
  composer's tests, not checked in a browser. With 끝내기 a draft shows it. With 보내기 it would be sent in that order.

## 2. Decision

1. **보내기 on the recording bar, beside 끝내기.** The order is 버리기 · the time and the level · 끝내기 · 보내기. 보내기
   is in the composer's send colour, with the same arrow, where the composer's send button stands. 끝내기 keeps the
   focus the bar opens with, so a recording ended from the keyboard by default still gives a draft. Esc still discards.
2. **보내기 is 끝내기 and then send.** The recording stops and is written down on the same path as 끝내기, with the
   same wait, the same automatic retries and the same 취소. While it waits, the line also says it will send when the
   text is in. Once the text is in the box, the composer's own send runs on what the box holds: any typed text, the
   spoken text at the caret, attachments and pastes. The same checks apply as for the send button. A box that cannot
   send at that moment — off, or an upload still running — keeps the text as a draft. A send during a running turn
   joins it, as typed text does (I42a).
3. **It waits for the whole text; nothing partial is sent.** With today's one pass, that is the answer. If a fast draft
   is ever shown and then replaced (dg50ar decision 10), 보내기 waits for the replacing text; a draft is never sent.
4. **A recording that does not become text sends nothing.**
   - Nothing heard: the person is told, as for 끝내기, and nothing is sent.
   - The wait ran out on the last try, 취소, or a failure: the recording is kept as for 끝내기, and the kept row says
     nothing was sent.
   - 다시 시도 on a kept recording gives a draft, not a send: after a failure the person reads what came back before
     it goes.
   - Automatic retries (but8cz) carry the choice, because the person is still waiting for the same send.
5. **Pressed once or many times, it sends once.** The recorder stops once. The choice to send is spent by the one send.
   It is dropped when the recording is kept, heard as nothing, discarded, or replaced by a new recording. 끝내기
   pressed after 보내기 changes nothing. The other way round, 보내기 pressed just after 끝내기 can still send that
   recording: the browser finishes a recording asynchronously, and until it has, the bar and its 보내기 are still
   there. It is still one recording, written down once and sent once.
6. **A misheard sentence is corrected in the next turn.** The sent message shows the text as heard; nothing marks it as
   dictated. The person chose not to read it first, and the conversation answers the next message as it would any
   correction.
7. **The spoken text goes where the caret stood when the recording started.** The composer reads it from the text
   field just before the bar takes the field's place, however it got there: typing, a paste, a pointer, or a script
   or caret handle that fires no select event. While the text is being written down the field is back; if the person
   is in it then, its caret counts, and if they typed and left, the caret they left. A selection is not replaced: the
   text goes at its start, as the composer has always done. 끝내기 gets the same.
8. **On a phone the bar holds four thumb-sized buttons**: 버리기, 끝내기 and 보내기 at 44 px, and the time and the level
   between them take what is left. Below 400 px wide, the "/ maximum" after the time is left out; the time stays.
9. Nothing changes on the server: the recording, its call and its timing line are as before (dg50ar decision 9).
   보내기 adds no route, field or setting.

## 3. Alternatives

- **Send as soon as text is back, whatever the pass.** There is one pass today, so this is the same as decision 3 now.
  It would send a draft the day a draft pass exists. Rejected for that day: #1344 asks that send wait for the
  accurate text.
- **Auto-send every recording** (dg50ar §3, rejected there). Still rejected: it takes away 끝내기's chance to read first.
- **A send path of its own for dictated text.** It would bypass the composer's checks: an empty box, uploads still
  running, a box that is off, a running turn. It would also bypass the pastes and attachments the person meant to send
  with it. Rejected: one way to send.
- **Send 다시 시도's text too, after a kept recording that was pressed to send.** The person would get a turn from a
  recording that already failed once, without reading it. Rejected: a kept recording gives a draft.
- **Mark a dictated message in the conversation** (an icon, a "heard as" note). It needs a field on the message and in
  the history for something the person already knows. Out of scope; the text as heard is the record.
- **보내기 instead of 끝내기 as the bar's default focus.** Enter would then send without reading. Rejected: the default
  stays the draft.
- **A keyboard shortcut for 보내기** (Ctrl/⌘+Enter on the bar). Not taken now: Tab reaches the button, and a shortcut is
  one more key to learn for a press that is one Tab away.

## 4. Consequences

- A person who presses 보내기 can send a misheard sentence. They see it as sent and correct it in the next turn. That is
  a turn spent, which dg50ar wanted to avoid; here it is the person's choice for that recording, not the only behaviour.
- A dictation sent this way goes through the same send as typed text, with the same checks. The composer has no second
  send.
- No server, contract, schema or setting change. A screen from before this change has no 보내기 and keeps working.
- A screen reader is not told when a recording pressed to send is kept unsent. The kept row's reason appears together
  with the row, and a live region inserted with its text is not reliably announced. The screen's one standing live
  region is the toast, and saying it there would add a visible toast. This was already so for every kept recording; it
  is left to a change of its own.
- The bar's hint names 끝내기 and 보내기 by their symbols (■, ↑), which a screen reader reads as symbol names. Hiding
  the symbols from it and speaking the buttons' names takes new words in both screen languages; left as it is.
- The caret fix (decision 7) changes 끝내기 too. Text spoken after typing now lands where the caret was left, not
  before the typed text.
- If a draft-then-accurate pass is built (dg50ar decision 10), 보내기 has to wait for the accurate text (decision 3).
  That change has to name this record.
