# h8dnnq. Claude Code's own scheduling is off, because a time it keeps is lost with its process — Decision Record

> Date: 2026-12-26
> Decision: a conversation on Claude Code is not offered `CronCreate`, `CronList`, `CronDelete` and `ScheduleWakeup`, nor the
>   `/loop` skill built on them. A time to go on at is `WaitFor`'s; work that repeats is a Conversation Trigger's.
> Rejected: leave them on, as AGH-I31 does for work an own tool already does — they do not do the same work: the promise ends with
>   the process; take away the four tools alone — measured on Claude Code 2.1.354, `/loop` stays offered and tells the model to call
>   tools it does not have; the switch `CLAUDE_CODE_DISABLE_CRON` alone — measured, `ScheduleWakeup` stays.
> 영향 도메인: orchestrator_adapter

## 1. Context

AGH-I31 lets an orchestrator use its own tool wherever it has one for the work. Claude Code brings a scheduler, and a model asked to
"look again at three" could take either that or quring's `WaitFor` (#12470).

Claude Code's scheduler rings only while its process runs. On a resume its repeating jobs come back unless they expired, but a single
time that passed meanwhile does not ring (https://code.claude.com/docs/en/scheduled-tasks). In quring the process ends with a deploy,
with a sandbox put to rest and with a session reopened for new instructions, so this is an everyday case.

## 2. Decision

- The four tools are in the sidecar's list of tools that are off, and `CLAUDE_CODE_DISABLE_CRON=1` takes away `/loop` and the scheduler
  itself. Both are needed. With the scheduler off, a job an earlier session recorded does not ring either; nobody could have ended it
  once `CronDelete` is gone.
- `Monitor` and a command left in the background stay. What they watch lives in the same process, and quring tells when one is lost.

## 3. Why

`WaitFor` is kept by the server: it survives a restart, stands in the list of conversations and is seen by the default chat that handed
the work over. Two tools for one promise, one of which forgets it silently, leave the choice to wording.

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-I31 names the exception and AGH-I30 lists it among what is off.
- A person who types `/loop` is told by Claude Code that no such command is available, and the model answers with quring's tools.
