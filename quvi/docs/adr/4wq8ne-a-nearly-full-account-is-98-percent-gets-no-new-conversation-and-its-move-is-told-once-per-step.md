# 4wq8ne. A nearly full account is 98%, gets no new conversation, and its move is told once per step — Decision Record

> Date: 2026-11-05
> Affects: `../spec/claude_agent_harness.md` (I18, I21) · `server/src/modules/claude/ClaudeSlotService.ts` · `server/src/modules/orchestrator/ClaudeSlotAutoMoveService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts`

## 0. Summary / TL;DR

The automatic move of [5kd7vh](5kd7vh-sessions-move-off-a-nearly-full-claude-account-on-their-own-in-three-steps.md)
told the CTO at every pass that moved a session, and a pass runs every minute: an account at 95% sent one notice for
the first batch and another for each straggler moved later. The conversation's slot selection also kept putting new
conversations on that account, since it ranks by the nearest 7-day reset and leaves out only an exhausted account, so
the move took them off again a minute later and told again. Now the first step and the floor for a target are 98%, a
new conversation is not put on an account at 98% or more while another is below it, and the "moved" notice goes out
once per account and step, as the "nowhere to go" notice already did.

## 1. Context

- On 2026-11-05 the CTO had notices for one account at 95% at 17:40 (660 sessions moved, 5 left) and 17:51 (2 moved,
  4 left), and called the stream noise.
- The "moved" notice had no memory: any pass with a session moved sent one. A session left at the first pass (a turn
  running, background work) is moved at a later pass, and each such pass sent another.
- The conversation's slot comes from the one-off selection (`claude_agent_harness.md` I18), whose first key is the
  nearest 7-day reset. An account at 95–99% with the nearest reset was still the first choice, and the move took the
  new conversation off it at the next pass, once its turn was over.

## 2. Decision

| # | Item | Decision | Evidence |
|---|---|---|---|
| (1) | The "moved" notice | Once per account and step: the first pass at a step that moved any session tells; later passes at the same step are in the log only. The memory clears when the account drops below the first step, and a higher step tells again | decided 2026-11-05 |
| (2) | A new conversation | The conversation's slot selection takes, among the accounts it ranks, only those below 98% while there is one; with none it falls back to the usual order. One-off calls keep the usual order | decided 2026-11-05 |
| (3) | The line | 98%, one line for both: the automatic move's first step and the floor for its target (5kd7vh (2), (5)) move from 95% to 98%, so the steps are 98 / 99 / 100 | decided 2026-11-05 — kept one line so a conversation is not put where the move would take it off |

## 3. Alternatives

- **Gather the moves of a span into one notice.** Fewer notices without losing any count, but it needs a span to
  choose and a held state to flush. Not chosen.
- **Keep the move at 95% and keep new conversations off from 98%.** A conversation put on an account at 95–98% would
  be moved off right after its turn — one notice by (1), but a sandbox replaced for nothing. Not chosen: one line.
- **Leave the selection as it is and fix the notice only.** The notices stop, the round trip of new conversations
  does not. Not chosen.

## 4. Consequences

- The CTO no longer hears of the stragglers of a step; the first notice still says how many were left, and the log
  has every pass.
- The "moved" memory is in the process like the "nowhere to go" one: a restart can repeat a notice once.
- Between 95% and 98% sessions stay where they are — 3 points of the week less margin before the forced step at 99%.
- An account at 98% or more with the nearest reset gets no new conversation while another is below 98%; the end of
  its week is spent by one-off calls and the sessions already on it until the move.
