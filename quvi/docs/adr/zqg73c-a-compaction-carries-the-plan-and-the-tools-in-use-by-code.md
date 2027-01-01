# zqg73c. A compaction carries the plan and the tools in use by code — Decision Record

> Date: 2026-12-27
> Decision: What a compaction would make the self-run loop forget and code already knows — the work plan as it stands, the tools the conversation was using — is written by code beside the summary, in the message that replaces the folded conversation.
> Rejected: leaving it to the summarizing model — it writes prose, not a tool list the loop can read back, and can state an old status; keeping it in session state — a reopened session, a retracted turn and a cancel would each have to reconcile it with the conversation; carrying every expanded tool — a long conversation's tool definitions would never shrink.
> 영향 도메인: orchestrator_adapter

## 1. Context

The self-run loop reads two things from its conversation: which deferred tools are expanded, from `LoadTools` results,
and the work plan, from the last `UpdatePlan` call. A compaction folds both into a summary. On `main`, with a scripted
model, three things followed:

- Every expanded tool was offered by name only again, also one the kept exchanges had just used.
- After a fold inside a turn, the plan put before the conversation was the one the turn had opened with, so finished steps
  stood there as pending under the sentence "do not redo finished steps".
- A session reopened after the fold had no plan.

A made-up ledger job of 16 branches with a plan, in a 32k window, showed the price with real models. Every fold cost one or
two refused tool calls and as many `LoadTools` calls. Neither model redid finished work.

## 2. Decision

The message that replaces the folded conversation has a section between the summary and the person's words. Code writes it at
the fold: one line naming the tools that were expanded **and** called, and the plan as it stands, unless a kept message sets
the plan. The loop reads both back from there. The section is taken out of what the next summary reads, and code writes it
anew at each fold.

## 3. Why

- The section is conversation text, so what already keeps a conversation right — the store's replay, reopening, retraction —
  keeps it right too. AGH-I27's reason for holding no separate state stands.
- A tool that was only expanded is likely not needed again; one that was called likely is.
- Claude Code does the same after its compaction: the plan is read again from disk, running background work is named again,
  and it is told which tools it had loaded (`code.claude.com/docs/en/context-window`, "What survives compaction", and its
  changelog).

| Ledger job, 32k window | before | after |
|---|---|---|
| Refused calls after a fold, 35B (3 runs, 3 folds) | 3 | 0 |
| Refused calls after a fold, 27B (2 runs, 4 folds) | 5 | 0 |
| Model calls a run, 35B / 27B | 42.3 / 45 | 39.3 / 40 |

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-I27: a tool is also expanded while the summary a compaction left names it, and after a
  fold inside a turn the plan shown is the one at the fold.

## Appendix

### Changelog
- **2026-12-27** — Written.
