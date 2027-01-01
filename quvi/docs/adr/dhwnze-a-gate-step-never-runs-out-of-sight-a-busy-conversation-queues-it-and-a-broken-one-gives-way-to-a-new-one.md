# dhwnze. A gate step never runs out of sight — a busy conversation queues it, a broken one gives way to a new one — Decision Record

> Date: 2026-12-02
> Decision: A pipeline step whose conversation is working waits for that work to end and then runs in the same conversation, after it, with a row there saying so; the wait and the turn together stay within the step's existing time limit. A step whose conversation cannot be used runs in a new conversation of its own, in the same group. A step goes without a conversation only when there is nobody whose conversation it could be (no owner, the owner has no chat, conversations off), and that is told to the administrators by the error notice; with someone but no conversation that opens, the step fails.
> Rejected: Keep running headless when the conversation is busy — the CTO cannot see background work, which is the reason the steps became conversations; wait without a bound — a turn of any length would hold the gate, and the steps already carry a time limit; send the step's words into the running turn — they would become part of that turn; retry the broken conversation — what broke it is usually still there, and the step would fail where a new conversation runs; keep a headless fallback when no conversation opens at all — a second, invisible way to run a step that has an owner.
> Affects: `../spec/triggered_conversations.md` (I8 · I10 · I19a · §4 · §5) · `../spec/pr_gateway.md` (I4 · I60 · the review execution contract) · `../spec/claude_agent_harness.md` (§6) · `../spec/pr_of_month.md` (I12) · `server/src/modules/trigger/{PipelineConversationService,TriggeredConversationService,WorkspaceConversationService,texts}.ts` · `server/src/modules/webchat/ThreadActivityService.ts` · `server/src/modules/gateway/{PrGatewayService,GatewayDriftReviewService,VersionDiffUpdateService,PrOfMonthJudgeService,GatewayFixPushService,GatewayReviewRetryService}.ts` · `server/src/modules/inbound/InboundMailService.ts`

## 0. Summary / TL;DR

- **Busy → queued.** A step about a PR that finds the CTO's conversation about it working (a turn, or background work a
  turn left) no longer runs headless. A row in the conversation says the step runs there next; the step waits until the
  work ends and then runs there, as the next turn. Steps about the same PR keep their order.
- **Bounded by the step's own limit.** The wait and the turn share the time limit the step already had (review 600 s,
  ledger update, 이달의 PR, Fix & Push 30 min). A conversation still working at the limit leaves the step unrun, with a
  row saying so, and the step fails as a timeout through its own failure path (the review's retry included).
- **Broken → a new conversation.** A conversation that cannot be opened, or cannot take what the turn needs (its setup,
  its files), gives way to a new conversation of the step's own — the same group, a key apart from the one it gave up,
  named for the PR when it is about one — and the one it gave up says so when there is one.
- **Nobody → the one exception.** With nobody whose conversation it could be, a step that can run headless still does,
  and the administrators get an error notice for it. With someone, and no conversation opening at all, the step fails.

## 1. Context

- The gate's steps run in the CTO's conversation about the PR so the CTO can watch whether the gate works as intended.
  Until now a step whose
  conversation was working would post a row ("ran outside") and run headless, on the ground that the gate must not wait on a
  chat turn. A conversation that could not be opened fell back to headless the same way (the delta review, the ledger
  update, the 이달의 PR judging, the backport port); the review, which has no headless way, failed and was retried; Fix & Push told
  the presser it did not start.
- A headless run has no conversation and no progress: the CTO sees a row saying it happened elsewhere, or nothing at
  all. That is the work the CTO set out to see. Decided 2026-12-02: work must always be visible — a busy conversation
  waits and runs the step after its turn, and a broken one gets a new conversation instead of a headless run.
- The app already knows when a conversation's work ends: the activity record each turn and each piece of background work
  beats (ADR qp0166, ra4w2k), and the end of a turn on the slot that ran it. The steps already run one at a time per owner
  and PR, so a queued step holds the ones behind it in order.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) A step whose conversation is working | Waits for the work to end, then runs in the same conversation, after it. One row in the conversation says it runs there next. The conversation is read again after each wait — it may have ended, or another become the latest | decided 2026-12-02 | §1 |
| (2) How the end is seen | Woken at once by a turn ending on this slot; otherwise at the activity record's beat (30 s, ADR qp0166), which is as often as that record can tell work on another slot or background work has ended | implementer's choice — no new number | A poll faster than the record beats reads the same state |
| (3) How long it may wait | The step's existing time limit bounds the wait and the turn together, from when the step gets its turn among the steps about the PR. Still working at the limit: the step does not run, a row says so, and the step's answer is a timeout | decided 2026-12-02 | No new number; the gate still never waits unbounded |
| (4) A conversation that cannot be used | Opening it, or putting what the turn needs into it, fails: the step runs in a new conversation of its own — the same group (PR Review for a PR, Auto Pipeline otherwise), a key apart from the one it gave up (`t:<kind>:<ref>:instead`), named for the PR when about one, its first row saying why. The one it gave up gets a row saying so when there is one | decided 2026-12-02 | §1 |
| (5) Nobody whose conversation it could be | No owner (no CTO configured, the 이달의 PR card muted), the owner has no chat, conversations off: the one case a step goes without a conversation. A step with a headless way runs it; the review fails as before. Each such case is told the administrators by the error notice, its window keeping it to one per step kind and reason | implementer's choice | A configuration, not a passing failure; tr1g8k (10) — the pipeline does not stop for want of a person — still holds, but no longer out of sight |
| (6) Someone's step with no conversation at all | The conversation meant for it and the new one both fail to open: the step fails through its own failure path (the review retries as `review/no-conversation`; the delta review sends its unclear card; the ledger update fails; the 이달의 PR judging keeps the error; Fix & Push tells the presser; a mail waits for the next run) — never headless | decided 2026-12-02 | (1)'s purpose |
| (7) Fix & Push | Queues as any step does. The presser is told it did not start only when no conversation took it — none could be opened, nobody's, or the one at work outlasted the turn's limit | decided 2026-12-02 | (1) |
| (8) What does not change | The backport executor's edit-sandbox headless run stays its own design; it is reached only when its workspace conversation returns nothing (nobody, or a workspace head that cannot be read). The security review's judging stays headless (`security_review.md`) | — | Scope of the request |

## 3. Alternatives

- **Keep the headless run for a busy conversation.** The gate never waits, but the CTO sees a row and not the
  work, and the work is what the conversation is for.
- **Wait with no bound.** Nothing would run out of sight, but a CTO's long turn would hold every step about the PR, and
  the steps behind it, for as long as it ran.
- **A new conversation for a busy one too.** Visible, but a second thread about the PR is what the one-conversation rule removed, and
  the step would not see what the busy turn just settled.
- **Send the step into the running turn.** Words sent into a running turn become part of it (`triggered_conversations.md`
  I17's reason), and the step's answer would be mixed into the person's.
- **A headless fallback when no conversation opens at all.** Rare, and visible only in the log: a second way to run a
  step that has an owner, which was already refused for the review.

## 4. Consequences

- A step whose conversation stays busy past its limit now fails where it used to run headless. The review retries; the
  delta review's approver gets an unclear card; the 이달의 PR judging keeps its error and is not judged again; a ledger
  update fails as any ledger failure does. A CTO who talks in the PR's conversation for longer than a step's limit after
  a push or a merge will see those failures.
- A queued step holds the steps behind it about the same PR, as a running one did.
- A broken conversation leaves a second conversation for the PR in PR Review; a later step goes back to the standing one
  and gives way again only if it is still broken.
- The administrators hear of a configuration that leaves steps without a conversation; a muted 이달의 PR card is one, so
  it is told once a window while it stays muted.
- The error-notice destination and its window are the existing ones; they are a provisional choice for this trace.
