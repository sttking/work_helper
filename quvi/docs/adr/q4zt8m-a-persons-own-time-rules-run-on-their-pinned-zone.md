# q4zt8m. A person's own time rules run on the zone they pinned: 받을 시간대 and the morning summary — Decision Record

> Date: 2026-10-24
> Affects: partly supersedes [u26hzw](u26hzw-a-time-zone-of-ones-own-on-the-settings-screen.md) §2 (what does not follow: the 받을 시간대) and §2-5 of the earlier quiet-hours decision (the reference time zone) · `../spec/console_push.md` (I22 · I23) · `../spec/issue_tasks.md` (I12) · `../spec/ui_ux.md` (I7c) · `../spec/ui_glossary.md` · `server/src/modules/push/PushGate.ts` · `server/src/modules/issue/IssueNotifyService.ts` · `server/src/modules/console/ConsolePrefService.ts` · `server/src/db/repositories/ConsoleUserPrefRepository.ts` · `web/src/islands/notifications.tsx`

## 0. Summary / TL;DR

The two time rules that belong to one person — **받을 시간대** (when pushes may ring) and **the morning summary** (when
that person's deadline message goes out) — run on the zone the person pinned on the 설정 screen. A person who pinned
none keeps Seoul, the business-hours zone, exactly as before. The rules that belong to the team — the gateway's
business hours and review deadlines, trigger schedules, the daily jobs — stay on Seoul time.

## 1. Context

- `u26hzw` let a person pin a zone for how times are *shown*, and left every rule on Seoul time on purpose: a display
  setting must not move when something happens.
- That left a member abroad with rules that read their setting wrong: "notify me 9–18" was Seoul's 9–18, the middle of
  their night, and the morning deadline summary arrived at 08:30 Seoul time, in their evening, with "today" meaning
  Seoul's today.
- The clock these two rules run on is the person's own choice about their own day, not a team schedule (decided
  2026-10-24). The gateway's business hours are a shared clock for the reviewers and the merge batch, and stay Seoul
  (decided 2026-10-24).
- The server knows a pinned zone but not the browser's. A person who pinned none has no zone the server can read.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| Which rules follow the person | 받을 시간대 (the gate's open hours and the hour the held pushes are called) and the morning summary (its hour and its "today") | decided 2026-10-24 |
| Which zone | The zone pinned on the 설정 screen; none pinned → the business-hours zone (Asia/Seoul) | decided 2026-10-24 — "the person's zone, else Seoul"; the browser's zone is not saved for them (u26hzw §3 B stays rejected) |
| What stays Seoul | The gateway's business hours and review deadlines, trigger schedules, the daily jobs | decided 2026-10-24 — review deadlines are one clock for the team |
| The morning summary's schedule | The business-hours cron is unchanged, for everyone not pinned elsewhere. Each minute, every pinned zone whose clock reads the start of business hours sends the people pinned to it their summary, dated that zone's today, on a business day by the same holiday calendar | a pinned zone with a half- or quarter-hour offset needs a minute's look, not an hour's |
| The per-issue ledger | Claimed by the business-hours morning only. A pinned zone's morning reads the day's items without claiming them; the per-person ledger still allows one summary a day | claiming on several dates would let the first zone's morning keep the item from the next |
| What the screen says | The 받을 시간대 note names the zone the hours are read on — the pinned one, or "한국 시간" with the way to change it | a person must not guess whose 9–18 it is |

## 3. Alternatives

- **Save the browser's zone when the person sets 받을 시간대.** Right for a person who never pins. Rejected: it writes a
  zone the person did not choose, the alternative `u26hzw` already rejected; the note on the screen tells them to pin
  instead.
- **One summary pass per minute for every zone, the business-hours zone included.** One mechanism instead of two.
  Rejected: it would replace the cron that `issue_tasks.md` I12 rests on for everyone, to serve the few who pinned
  another zone.
- **Claim the per-issue ledger per recipient.** Exact, but a schema change of the ledger's key for what the per-person
  ledger already guarantees (one summary a day).
- **Seoul for everyone, labeled KST.** Honest, but leaves "9–18" in the middle of the night for a member abroad.

## 4. Consequences

- A person who pinned nothing sees no change. A person pinned to Asia/Seoul is the same as one who pinned nothing.
- A person pinned elsewhere gets pushes in their own 9–18 and their morning summary at 08:30 their time, with "due today"
  meaning their today. The holiday calendar is still Korea's: a Korean holiday is a day without a summary for them too.
- The per-issue ledger records an item as of the business-hours morning even when its assignee's summary goes out later,
  on another zone's morning.
- A person abroad who never pins keeps Seoul's hours; the 받을 시간대 note says so.
