# nfr6rw. A bot message is stored once and lands on one surface; a push failure is only a count — Decision Record

> Date: 2026-09-18
> Affects: `../spec/console_chat.md` (I2) · `../spec/console_push.md` (I10) · `server/src/modules/webchat/WebChatService.ts` (`callIfAway`) · `server/src/modules/push/{WebPushService,PushGate}.ts` · `web/src/chat/store.ts` (`placesOf`)
> Written 2026-10-01 from the spec §2 that #606 deleted (#608); the decision is older than this record.

## 0. Summary / TL;DR

Two rules from the day the console got its chat (#377) and its web push (#375):

- **A bot message lands in one place.** It is one stored row, and every screen that shows it reads that row. So a card
  is never pressed in two places, and an edit or a deletion never has to be matched in two places.
- **Push only calls; its failure is a number.** A push goes out after the message is stored. A failure ends as
  "reached 0 devices" and is never raised to the code that stored the message.

ADR [qp0022](qp0022-console-chat.md) §2-2 made the first as "not a copy". Its §3 already rejects copying
to both surfaces for this reason, but the decision row does not carry it; this record does. The
second came with the web push, where the count fed a fallback that was removed with Google Chat.

## 1. Context

- **2026-09-18 (#377, ADR qp0022).** A person who turned on "console 채팅" got every conversation, card and notice on the
  console instead of Google Chat.
  - The rejected alternative was to send to both. The same card would then be pressable in Chat and on the console, and
    every edit or deletion (status cards, progress updates, log follow) would have to reach both copies. Being answered
    twice is exactly what the status card rule exists to prevent.
- **2026-09-18 (#375).** Web push for the six issue notices.
  - Push ran inside the Google Chat webhook handling and the morning cron. A failure there must not break the handling
    or hold its thread.
  - The number of devices reached was the signal for the "여기서만 받기" fallback: if push reached 0 devices, the
    Chat DM went out anyway. A browser can drop a subscription at any time, so trusting the setting alone would lose
    notices silently (measured).

## 2. Decision

As it holds now:

1. **One row per bot message, one surface.** Every bot send is stored once in the screen's message store
   (`console_chat.md` I2). Since Google Chat's removal that store is the only
   surface there is.
   - Where a message appears is a view of that row. A card that asks for work is listed on the 알림 screen and also
     kept in its own thread in the chat
     ([qp0157](qp0157-cards-that-ask-live-on-the-notifications-screen.md); `placesOf` in `web/src/chat/store.ts`). A
     notice is on the 알림 screen alone.
   - Both places show the same row and send the same click. A card settles once and reads as settled wherever it is
     shown.
   - No new surface gets its own copy of a message.
2. **A push failure is a count.** `WebPushService.send` returns how many devices the push services accepted.
   - It catches every failure. A failure on one device does not stop the others.
   - 404 and 410 delete that subscription; any other failure keeps it and counts this one push as failed.
   - Waiting on one push service is capped at **10 s — arbitrary**.
   - `PushGate.deliver` returns 0 too when the person turned 알림 받기 off or it is outside their hours.
   - The message is stored before the call is attempted (`callIfAway` after the save), and that call is wrapped once
     more, so a push problem never undoes or delays the stored notice.

## 3. Alternatives

- **Copy to both Google Chat and the console** (2026-09-18). Rejected for the reason above: two places to press, two
  places to keep in step.
- **A separate copy per screen** (a row for the 알림 screen and another for the chat). It duplicates every edit and
  settle; qp0157 rejected a separate inbox table for the same reason.
- **Raise a push failure to the caller.** The caller is the code storing a notice. A push service's bad moment would
  then fail work that has already succeeded, for a call whose content is on the screen anyway.

## 4. Consequences

- **The count lost its fallback.** The "여기서만 받기" fallback it fed went with Google Chat.
- **The reason of the day moved.** The Google webhook and its handling thread went with #487 (2026-09-22). The same
  rule carried on one level down: push follows the storing of a message, and the storing must not fail because of it.
- **A failed push is not retried.** The notice is on the screen; the 받을 시간대 digest calls later only for what was
  held outside the hours, not for what failed. A person whose subscriptions all failed learns of the notice the next
  time they open the console.
- **Showing one row in two places is the design.** A thread in the chat can start with an inbox card that is also on the
  알림 screen. It is one card, not a second copy.
