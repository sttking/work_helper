# k2n7vb. The 🔔 counts the bot's notices as the 알림 list does — a follow-up under a card is not an unread 🔔 — Decision Record

> Date: 2026-10-12
> Affects: `../spec/console_chat.md` (I44) · `server/src/modules/console/InboxService.ts` (`badgeCount`) · `server/src/modules/webchat/WebChatService.ts` (`unreadNoteCount` removed) · `server/src/modules/console/InboxService.paging.spec.ts`

## 0. Summary / TL;DR

The 🔔 counted every bot notice newer than the person's read mark, while the 알림 panel listed, counted and marked read
only the ones that stand on their own — a follow-up under a card stands under that card. A follow-up under a card that
처리한 것 carries on a later page was therefore counted but shown nowhere, and leaving the panel never moved the read mark
past it. The 🔔 now uses the list's count.

## 1. Context

- **Measured on prod, 2026-10-12** (`hajkim@daquv.com`): the 🔔 read 2 after 알림 지우기 and a hard reload. The notes
  read mark stood at 07:37 KST; two `NOTE` rows (09:29 "머지 완료" quvi #1710, 10:12 "충돌로 머지 안 됨" quvi #1679) were
  newer, both follow-ups under "담당 지정" cards settled on 2026-10-08. The person had 108 cards settled within 7 days, so
  those two cards sat past 처리한 것's first page of 50. The panel's own headline said 새 알림은 없어요.
- **Two counts for one thing.** `InboxService.badgeCount` summed `WebChatService.unreadNoteCount` (every `NOTE` after the
  mark); `GET /notifications/data` summed `unreadListedNoteCount` (every `NOTE` after the mark that `listedNote` admits —
  top-level, or not under an open card or one settled within 7 days). The panel's leave (`POST /notifications/read`,
  `notesUpTo`) is the newest listed row plus the follow-ups of the inbox's first page, so the two under later pages were
  out of its reach, and the 🔔 could not be cleared from the screen.

## 2. Decision

| Decision | Value | Grounds |
|---|---|---|
| (1) The 🔔's bot-notice term | `unreadListedNoteCount` — the same count the panel's headline uses | One thing, one count: the 🔔 promises what the panel will show as unread |
| (2) A follow-up under a card | Not counted in the 🔔. It is still shown under its card with its own dot (`Inbox.tsx` `FollowUps`) and still marked read with the inbox the panel loaded | The card is the thing the person acted on; its follow-up is read where the card is |
| (3) `unreadNoteCount` | Removed — no caller left. `countNotesAfter` stays in the repository (tested, generic) | Dead code on a count that was wrong is a trap for the next reader |

## 3. Alternatives

- **Mark the hidden follow-ups read on leave anyway** (server-side, the newest follow-up under any card). Marks read what the
  person never saw; the dot under the card on a later page would go out unseen.
- **Count only the follow-ups the inbox's first page carries.** Ties the count to a page size, and the panel's headline
  would still disagree with the 🔔.
- **List follow-ups in the main list too.** Reverses the earlier rule that "a follow-up stands under its card" for a counting bug.

## 4. Consequences

- The 🔔 and the panel's headline agree. A follow-up under a card changes the card's dot, not the 🔔.
- For the measured account the 🔔 drops by 2 on the next recount (a page load, or the stream's recount after a leave).
