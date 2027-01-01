# m7xq4d. People message each other in the chat, and a vanishing message replaces the urgent alert — Decision Record

> ⚠️ **Partially superseded** (2026-12-08) — §2 (13)'s "No adding or leaving": a person may leave a group, and take a 1:1 off their own list; a group's people are those still in it. No one is ever added. Everything else holds.

> Date: 2026-11-12
> Affects: `../spec/messages.md` (new) · `../spec/urgent_alert.md` · `../spec/console_push.md` (I20a, §4 the 알림 screen) · `../spec/console_chat.md` (I19a) · `../spec/web_auth.md` (§4 the audit log screen) · `../spec/ui_glossary.md` · `server/src/modules/messages/` · `server/src/controllers/messages.controller.ts` · `server/src/controllers/urgent-alerts.controller.ts` · `server/src/controllers/console-events.controller.ts` · `server/src/controllers/admin-audit.controller.ts` · `server/src/db/schema/person_message.ts` · `server/drizzle/0128_person_message.sql` · `web/src/messages/` · `web/src/islands/bell.tsx` · `web/src/shell/` · `web/src/audit/Audit.tsx` · #1735
> 2026-11-13: §2 (1)(7) are partly superseded — 메시지 is a screen of its own, the rail's third row; the 채팅 알림 button and its list are gone, and what waits is told by that row's red and blue counts.

## 0. Summary / TL;DR

The 긴급 알림 was used little: its name said "only when it is on fire". What people wanted from it was a place to talk
that does not keep what was said. Work is still shared on GitHub, but some talk is not work — what to eat for lunch —
and it is neither secret nor worth keeping. So the chat screen gets a 메시지 side: people send each other a **메시지**,
kept 7 days, or a **휘발 메시지**, which each recipient opens once. Both can be scheduled (#1735), a sent 메시지 can be
edited or taken back, and a thread holds any number of messages. Neither reaches the 🔔: a 채팅 알림 button beside it,
the [채팅] badge, a toast and a push carry them — blue for a 메시지, red for a 휘발 메시지. The 휘발 메시지 inherits the
urgent alert's push past 받을 시간대 and its audit record, and [긴급 알림 보내기] goes.

## 1. Context

- **#1735 asked to schedule an urgent alert.** Reading it, the request was wider: the alert is under-used because its
  name and its one-reply shape make it a fire alarm, and people still had no place in q-play to talk to each other.
- **The word 대화 is taken.** In q-play a 대화 is a conversation with an agent (`ui_glossary.md`). Person-to-person
  talk needs its own word.
- **What is kept is the point.** The urgent alert's ADR (zpj5ky) kept only who-whom-when because logs and captures carry
  customer data. Lunch talk carries none of that, but it is also not worth keeping.
- **The upload store keeps a file 7 days** (`console_chat.md` I17); anything carrying its files cannot outlive that.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What it is | Person-to-person talk in the chat screen, under [대화 \| 메시지]: 메시지 and 휘발 메시지, any number per thread | decided 2026-11-12 | Talk that is not work, with a place in q-play |
| (2) Names and colours | 메시지 (two speech bubbles, blue) · 휘발 메시지 (a bubble with a flame, red — the danger red's family) | decided 2026-11-12, from the mockup's candidates | Told apart from the agent's single bubble at a glance |
| (3) Keeping a 메시지 | 7 days from when it was actually sent, then the row is deleted with its files; nothing of it stays | decided 2026-11-12 | Not secret, not worth keeping; 7 days is the upload store's own |
| (4) A 휘발 메시지 | Each recipient opens it once; leaving the screen it was opened on, it cannot be seen again. Its words and files go once every recipient opened it, or 7 days after it was sent | decided 2026-11-12 | "Vanishing" is per reader |
| (5) Files of an opened 휘발 메시지 | Fetchable by the one who opened it for 10 minutes; the words and files are deleted only after that, once all opened | arbitrary (10 min) | An image is fetched after the words, by the screen that opened it |
| (6) Push hours | A 메시지 respects 받을 시간대. A 휘발 메시지 passes only 알림 받기, as the urgent alert did | decided 2026-11-12 | The 휘발 메시지 takes over the urgent alert's role |
| (7) Where it is told | Never the 🔔. A 채팅 알림 button beside it (red when an unopened 휘발 메시지 waits, else blue), the [채팅] badge (red and blue counts), a toast, a push. A push and a toast carry a 메시지's first words and never a 휘발 메시지's | decided 2026-11-12 | The 🔔 is for what the system says; talk is the chat's |
| (8) The urgent alert | [긴급 알림 보내기] and its sending route go. Alerts already sent run their 7 days as before; their audit record stays | decided 2026-11-12 | One urgent path, not two |
| (9) Changing what was sent | A 메시지: edit ("수정됨") or take back, any time while it exists. A 휘발 메시지: take back only while nobody has opened it; no edit | decided 2026-11-12 | An opened 휘발 메시지 was already read once and only once |
| (10) Read marks | 1:1 "읽음", a group "N명 읽음"; a 휘발 메시지 "N/M명 열어 봄" | decided 2026-11-12 | What the sender waits for, as the urgent alert's open notice was |
| (11) Audit | A sent 휘발 메시지: who, to whom, when, who opened when, whether taken back — on the audit log screen, never its words. A 메시지 leaves nothing | decided 2026-11-12 | The urgent alert's accountability, on the path that inherited it |
| (12) Scheduling | Up to 7 days ahead; checked every minute on the scheduler's slot. At the time, a recipient who has left is left out; if nobody is left it is not sent and the sender gets one 🔔 notice | decided 2026-11-12 (7 days, 1 minute, leaving out) | Within the upload store's life; minute-level times need a minute's tick |
| (13) Recipients | Any 재직자, one or more; several make a group with an optional name. 1:1 reuses the thread with that person, a group reuses the one with the same people and name. No adding or leaving | decided 2026-11-12 | The smallest group that works |
| (14) Files | Up to 5 per message, from the chat's upload store | decided 2026-11-12 | The urgent alert's |
| (15) The cleanup | Every hour on the scheduler's slot, as the urgent alert's; reads stop at 7 days whatever its timing. A thread with no message left is deleted with its members | arbitrary (hour) | It only empties what reads already hide |
| (16) The 채팅 알림 list | The newest 20, unopened 휘발 메시지 first | arbitrary | A glance, not an archive; the thread holds the rest |
| (17) A group's name | At most 100 characters | arbitrary | Room for any name a person types |
| (18) The toast | At most 3 at once, each for 6 seconds; only what arrives while the page is open | arbitrary | A nudge toward the 채팅 알림, not a second list |

## 3. Alternatives

- **Rename the urgent alert to "DM" and keep its shape.** Rejected: the one-reply, vanish-on-handling shape is what made
  it a fire alarm; a new name would not change that.
- **Keep the urgent alert beside the 휘발 메시지.** Rejected: two paths that skip the hours and leave an audit row would
  differ only in the reply count.
- **Put messages in the 🔔.** Rejected: the 🔔 is for what the system tells a person, and talk would bury it.
- **A timer the sender picks for a 휘발 메시지.** Not chosen: "open once" is simpler to explain and needs no number.
- **Store a 휘발 메시지's files in filebox.** Rejected for the urgent alert's reason (zpj5ky (14)).

## 4. Consequences

- **Person-to-person talk now exists in q-play**, against zpj5ky's "deliberately not a messenger". What keeps it from
  becoming the work channel is that nothing in it lasts more than 7 days.
- **Push hours have a second exception** — the 휘발 메시지 — and the urgent alert's exception lasts only as long as its
  last alerts do. A follow-up removes the urgent alert's module once its last alert is past 7 days.
- **No limit on sending**, as for the urgent alert; the 휘발 메시지's audit record is the check.
- **The 10-minute file window** means a recipient who opened a 휘발 메시지 with a file can still fetch that file by its
  address for 10 minutes, though the screen shows it only once.
