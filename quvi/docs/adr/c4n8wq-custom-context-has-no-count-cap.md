# c4n8wq. Custom context has no count cap — Decision Record

> Date: 2026-11-24
> Decision: the number of custom contexts an owner can hold is not capped — universe or personal, memory or skill.
>   The length caps on a body and on an application condition stay.
> Rejected: capping a Universe's skills per node among those that are on — it kept a number that no measurement
>   backs, and which skill loaded is already read from the trace; raising the number — it is still a figure with no
>   ground.
> 영향 도메인: agent_custom_context

## 1. Context

The count caps (10 personal, 20 universe, per kind) came with the owner/kind redesign (ADR 0113) as part of a bundle
of values per ownership, not from an incident. They were said to defend understandability and, for personal context,
the prompt from one user pushing it out. The figures have no measurement behind them, and turning an item off kept
its slot (ACC-C12) only to make the count bind.

What loaded in a conversation is recorded: a skill whose `Skill` call succeeded is the evidence of loading
(ACC-I5d), and the trace shows it. Whoever writes a long list of items carries what it costs; the length of each
body and condition is still capped, so one text cannot push the prompt out by itself.

## 2. Decision

- Registering, turning on, widening and import do not check a count, for any owner or kind.
- Body and application-condition length caps are unchanged (ACC-I10).
- Turning off no longer "holds a slot" — there is none (ACC-C12).

## 3. Consequences

- **What is given up**: a memory's body loads on every question and every skill that is on lists its condition in the
  prompt of the node it loads at, so the prompt grows with the number of items, with no ceiling. If prompt size,
  cost or selection quality is seen to degrade, a cap can come back with a measured figure.
- **`agent_custom_context.md`** — ACC-I10 drops the count rule; ACC-C12 drops the slot; the state table and the caps
  row of ACC-I20 follow.
- **Screens** — the "up to N of each kind" hint on the personal context screens is removed with the cap.

## Appendix

### Changelog
- **2026-11-24** — Written.
