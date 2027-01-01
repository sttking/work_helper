# q4s8nv. Expired sessions are deleted once a day, early morning — Decision Record

> Date: 2026-10-09
> Affects: `../spec/web_auth.md` (I13) · `server/src/auth/ExpiredSessionCleanup.ts` · `server/src/auth/session.ts`

## 0. Summary / TL;DR

Spring Session deleted expired `spring_session` rows every minute. Since the Node slot took the session over, nothing
deleted them, so every ended login stayed in the table. Now the slot whose scheduler is on deletes every row whose
`expiry_time` has passed once a day at 04:30 KST; the attributes cascade.

## 1. Context

- A row's expiry slides with use and ends 12 hours after the last request (I13, ADR wn3k7p). A read already refuses an
  expired row (`SpringSessionRepository.findById`), so deleting it changes no login: what it changes is how long an
  ended session's row, which holds the Google ID token in plaintext (I13), stays in the database.
- Spring Session's JDBC repository ran its own cleanup, `DELETE … WHERE EXPIRY_TIME < ?`, every minute. That job went
  with the Java; I13 still said "expired rows are deleted by the app every minute" (#1178).
- `expiry_time` is already indexed (`spring_session_ix2`), and `spring_session_attributes_fk` is `ON DELETE CASCADE`,
  so the delete needs no migration.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| (1) How often | Once a day, early morning | decided 2026-10-09 (#1178) |
| (2) The minute | 04:30 KST — between the chat retention (04:20, console_chat I26) and the access-tools retention (04:40) | arbitrary |
| (3) What goes | Every `spring_session` row with `expiry_time` before the run's time; its attributes cascade | follows from (1) |
| (4) Where it runs | Only the slot whose scheduler is on (`isSchedulerActive`), as the retention jobs | follows from the retention jobs |
| (5) A failed run | Logged as a warning; the next day's run deletes what it left | follows from (1) |

## 3. Alternatives

- **Every minute, as Spring Session did.** Not chosen: a read already refuses an expired row, so the minute bought
  nothing a person sees, and a daily run keeps the delete with the other daily cleanups.
- **Never delete.** Rejected: the table grows by every login, and each ended session keeps its ID token in the
  database for good.

## 4. Consequences

- An expired row stays in the table for up to a day after its expiry. It is never read as a login in that time.
- A `delete from spring_session where principal_name = …` (I13) still ends a person's session at once; the daily run
  does not change that.
