# f7kq2d. A reused clone starts the turn on the current default branch — Decision Record

> Date: 2026-11-29
> Affects: `../spec/console_chat.md` (I45) · `../spec/triggered_conversations.md` (I14) · `server/src/modules/orchestrator/OrchestratorSandboxService.ts` (`CLONE_SCRIPT`)

## 0. Summary / TL;DR

Before every turn the app runs the clone step for each picked repository. A directory that is already a clone was left as
it was, so a conversation kept for days, and every run of a trigger that keeps its sandbox, worked on the commit of its first
turn. Now the step fetches the clone's default branch and moves the clone onto it when the turn before left it there. Anything
else is left as it is, and nothing in this step fails the turn.

## 1. Context

- `CLONE_SCRIPT` was `[ -d "$2/.git" ] || git clone …`: the clone is made once and reused for the sandbox's life (ADR qp0162).
  ADR ot0aob already noted the consequence for pushes ("the longer the conversation, the further behind main it is") and fixed
  the push; the work itself stayed on the old commit.
- A trigger that keeps its sandbox runs nobody-watched on that commit every night. Found 2026-11-29:
  - control-plane's `Security Watch` would have measured the commit of its first run, without #715 (merged after it);
  - quvi's `quvi-review` runs `nightly.py` from the clone, and its first words use `--ui-link`, which `nightly.py` gained the same day.
  Both were patched in their first words ("bring the clone to main first") until this lands, and control-plane's skill took
  the same step (control-plane #716).
- An agent in a conversation a person watches fetches when it needs to; a step every agent has to remember is the kind ADR
  ot0aob chose not to rely on.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Where | The clone step the app already runs before every turn, on its reuse path | the CTO, 2026-11-29 (go on the one-step change in the app over instructions in each trigger) | One place for every conversation and trigger; no instruction to remember |
| (2) What moves | Only a clone with no change to a tracked file, and only when it is on the default branch (`origin/HEAD`), by fast-forward, or detached exactly at the remote tip it held before the fetch | — | Those are the two states the app's clone and the security watch's checkout leave; any other state is someone's work |
| (3) What is left alone | A change to a tracked file; another branch; a default branch with a commit of its own (fast-forward refused); a detached HEAD anywhere else (a PR head, an older commit checked out on purpose) | — | Moving any of them would discard or hide work |
| (4) Failure | Nothing in this path fails the clone step: an unreachable remote, a refused merge, an untracked file in the way leave the clone as it was | — | The turn worked on the old clone before this change; it must not start failing because of it |

## 3. Alternatives

- **Each trigger's first words, or each skill, fetch first.** What was done on 2026-11-29 as a stop-gap. Every kept trigger needs
  it, and one forgotten runs on old code with nobody watching.
- **Detach every clean clone at the remote tip.** Simpler, but it would move a clone a person put on another commit on purpose.
- **Clone fresh every turn.** Loses what the kept sandbox is for (a run's work and state beside the clone) and costs the full
  clone each turn (ADR qp0048).

## 4. Consequences

- A reused clone pays one fetch per turn: small when it is current, larger the further behind it is. It counts against the
  clone step's limit per repository (ADR qp0162 (9)); a fetch the limit stops reports the repository as not cloned for that
  turn, while the clone stays as it was.
- The stop-gaps can go once this is deployed: the `Security Watch` and `quvi-review` first words, and control-plane #716's step
  (which then finds the clone already current).
- **Revisit when:** a kept trigger needs its clone pinned to a commit across runs; it would detach elsewhere, which this leaves alone.
