# r7kx2m. An idle slot is ranked on its last reading — Decision Record

> Date: 2026-11-03
> Affects: `../spec/claude_agent_harness.md` (I18) · `../spec/fleet_watch.md` (§5, an idle account) · `server/src/modules/claude/ClaudeUsageClient.ts` · `server/src/modules/claude/ClaudeSlotService.ts` · `server/src/db/repositories/ClaudeUsageHistoryRepository.ts` · `server/src/modules/orchestrator/ClaudeSlotAutoMoveService.ts`

## 0. Summary / TL;DR

The one-off slot selection ranked only the accounts the usage poll read fresh, and reached the others by round-robin
only when no assignable slot had a fresh reading. An idle slot's access token expires about 8 hours after its last
use, the poll never refreshes it, so its account reads stale — and a stale slot was never
picked, so never called, so its token was never refreshed. It dropped out of the rotation for good (#1519). Now an
account whose only problem is an expired access token, while its login is still alive, is ranked on its last reading
until that reading's 7-day reset passes.

## 1. Context

- **What happened (2026-11-03, #1519).** `daquv` reached 100% of its 7-day window. By the selection order (nearest
  7-day reset first, ADR qp0003 §5) the next account was `kjw` (12%, reset two days later), then `wonow`; the app picked
  `business` (1%, reset a week later), so `kjw`'s remaining weekly usage would be thrown away at its reset. Both
  `kjw` and `wonow` had healthy logins; their access tokens had expired at 10:03 UTC, eight hours after their last
  refresh, because nothing called those slots afterwards.
- **The loop.** A slot unused for 8 hours reads stale (`token_expired`); only a real CLI call refreshes the token, and
  the app never does it itself; a stale slot was not picked while any other slot had a fresh reading. Routing was
  correct only while every slot's token happened to be alive.
- **What the last reading still says.** While a slot is idle its 7-day reset does not move, and this app does not
  raise its utilization. So the last reading orders the slot as well as a fresh one would, until the reset it names.
- Not caused by the 5-hour window's removal: the rule that unknown slots go last predates it.

## 2. Decision

| # | Item | Decision | Evidence |
|---|---|---|---|
| (1) | Which stale account is ranked | One whose only problem is an expired access token (`token_expired`) and whose login expiry is known and in the future. A lapsed login, a long-lived token past its year, a refused token (`http_401`), missing or unreadable credentials, a network failure and a login whose expiry is unknown are not | decided 2026-11-03 (#1519) |
| (2) | What it is ranked on | Its last reading — the 7-day reset and utilization — in the same order as a fresh one; it is marked stale | decided 2026-11-03 (#1519) |
| (3) | The guard | A last reading whose 7-day reset has passed says nothing about the new window: the account is unknown again and goes to the round-robin after the known ones | decided 2026-11-03 (#1519) |
| (4) | Where it applies | The one-off selection, the exclusion of a full 7-day window that precedes it, and the idle workspace's move to a sooner reset (they share one read). The automatic move of conversation sessions off a nearly full account (`../spec/claude_agent_harness.md` I21) takes it as a **target** the same way, but never moves sessions **off** an account on its last reading. Not the page, nor the alerts — those keep reading the account stale | decided 2026-11-03; the target side added the same day (#1519 follow-up): the case #1519 reported was this move — `daquv`'s sessions went to `business` while idle `kjw` had the nearest reset, and the first two fixes left that path on fresh readings only |
| (5) | Where the last reading comes from | The process's own last reading; when the process has none for the account — it went idle before the process started, so its first poll already found the token expired — the account's latest bucket in the usage history (`claude_usage_history`), with the same guard (3). The page and the alerts still show that account with no value | decided 2026-11-03 (#1519 follow-up): the poll keeps its readings in memory only, and every deploy starts new processes, so without this an idle slot dropped out again at each deploy — the first fix was merged and deployed into exactly that state |

The poll is unchanged: it still never writes a login file or refreshes a token (`../spec/fleet_watch.md` I19). The
picked slot's first claude call refreshes its token through the CLI, and its next poll reads it fresh.

## 3. Alternatives

- **A periodic keepalive claude call on idle slots.** It would keep every access token alive as well, but it reopens
  the keepalive question ADR qp0003 closed (a call spent for nothing, per slot, on a schedule), and would
  need its own record. Not chosen.
- **Rank every stale account on its last reading.** A dead or refused login would then be picked first and fail; a
  value that went stale on a network failure is not known to be idle. Not chosen — (1) is the case that has a reason.
- **Leave it, with re-signing in as the remedy.** That is the workaround #1519 names; it puts a person in the loop
  every time a slot sits unused for eight hours.

## 4. Consequences

- An idle slot whose account is used from outside this app can be ranked on a utilization lower than its real one.
  If that sends a call into a full window, the after-the-fact detection excludes the slot until the reset the refusal
  names (ADR qp0003, unchanged) — one refused call.
- A slot signed in by a login file without a recorded login expiry stays out of the ranking when idle, as before.
- The selection reads the history once per idle account per process and keeps what it found; a failed read is no
  reading, and the account goes to the round-robin as before.
- The Claude 사용량 page still shows an idle account as stale with `token_expired`; how that row is worded is not part
  of this decision.
