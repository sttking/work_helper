# 5kd7vh. Sessions move off a nearly full Claude account on their own, in three steps — Decision Record

> Date: 2026-11-02
> Affects: `../spec/claude_agent_harness.md` (I21) · `../spec/conversation_model.md` (I17a) · `server/src/modules/orchestrator/ClaudeSlotAutoMoveService.ts` · `server/src/modules/chat/BotMessageKind.ts`
> Partly superseded 2026-11-05 by [4wq8ne](4wq8ne-a-nearly-full-account-is-98-percent-gets-no-new-conversation-and-its-move-is-told-once-per-step.md): §2 (2) and (5)'s 95% is 98% — the first step and the floor for a target; (7)'s notice of sessions moved goes out once per account and step, not at every pass that moved one. The rest stands.

## 0. Summary / TL;DR

An admin moved conversation sessions off an account that was about to run out by hand, on the Claude 사용량 page,
account by account. The app now does the same by itself, from the 7-day utilization its own usage poll reads every
minute: at 95% the sessions that are idle move; at 99% also the ones the forced move ends (background work, a held
turn, a sandbox that does not answer); at 100% also the ones whose turn is running, which is interrupted first. The
target is the first assignable account below 95% in the slot selection's order. The CTO is told when sessions moved,
and once per step when there is nowhere to move them.

## 1. Context

- **The manual move exists** (`conversation_model.md` I17a): it pins the session to another slot, copies the slot's old
  record, and the sandbox is made again on the new account at the next turn. It refuses a session with a running turn
  and, without force, one with background work or a sandbox that does not answer; with force it ends that work and
  moves it (ADR b7tq4k). A turn that is running is never moved by it — a turn is cut with stop.
- **The 5-hour window is gone**, so the 7-day utilization is the only figure to step on.
- **Fleet alerts already say "99%"** (ADR xes1wp) but only tell a person who opted in; nothing acted on it.
- **A session on a full account is stuck.** The next turn re-picks a slot when its own is excluded (`conversation_model.md`
  I17), but a session that is mid-turn, holds background work or has an unresponsive sandbox stays tied to the full
  account until someone moves it.

## 2. Decision

| # | Item | Decision | Evidence |
|---|---|---|---|
| (1) | The figure | The account's 7-day utilization as the usage poll reads it; an account whose usage is unknown or stale is neither moved off nor moved onto | decided 2026-11-02 |
| (2) | 95% | Idle sessions move, as the manual move does without force. Nothing is interrupted or ended | decided 2026-11-02 |
| (3) | 99% | Also what the manual move does with force: sessions with background work, a held turn or an unresponsive sandbox move and that work ends | decided 2026-11-02 |
| (4) | 100% | Also a session whose turn is running: its turn is interrupted, then it is moved with force. One that is still busy afterwards is left for the next pass | decided 2026-11-02 |
| (5) | The target | The first assignable account (not limited, not signed out, not paused) whose utilization is below 95%, in the slot selection's order (nearest 7-day reset, then lower utilization). With none, nothing moves | decided 2026-11-02 (the order is ADR qp0003 §5, the 95% floor keeps a move from being undone by the next pass) |
| (6) | The check | Every minute on the active slot, after the usage the poll holds; a session that could not be moved is tried again at the next pass | decided 2026-11-02 |
| (7) | The notice | To the configured CTO, in a kind of its own that the CTO can mute: when sessions moved (how many, from where to where, how many had their turn stopped, how many are left), and once per step when there is no account to move to | decided 2026-11-02 |
| (8) | Scope | Conversation sessions only. A gateway workspace keeps its pinned slot and its own rule (`claude_agent_harness.md` I18) | minimal reading of the request |

## 3. Alternatives

- **Treat 99% as "also interrupt a turn".** Simpler, but a running answer is cut a whole step earlier than it needs to
  be; the 99% step stays within what the manual force already does.
- **Move on the first sight of 95% whatever the target.** A move onto an account at 96% would be undone by the next
  pass, and two accounts would pass sessions between them. Not chosen: (5) requires a target below 95%.
- **Notice every pass.** One notice a minute while nothing can be moved. Not chosen: it is sent when something moved,
  and for "nowhere to go" once per step until the account drops below 95% or a target appears.
- **Notify whoever opted in, as fleet alerts do.** It is the CTO's to know; a role-scoped kind, shown on the CTO's own
  settings sheet, does that without a person named in the code.
- **Include gateway workspaces.** Their slot is pinned for the `--resume` of an edit turn and they have an idle
  rebalance of their own (ADR qp0003 §8). Out of this change.

## 4. Consequences

- A turn running at 100% is cut. The account is at its weekly limit then, and the turn would be refused at its next
  call; the interrupt trades that for an answer on a different account at the user's next message.
- A session an admin put on an account at 95% or more by hand is moved off at the next pass — the manual choice no
  longer outranks the steps once the account is that full.
- The "nowhere to go" memory is in the process: a restart can repeat that notice once.
- The steps are numbers set here (95, 99, 100), not configuration, like the fleet alerts' (ADR xes1wp).
