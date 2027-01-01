# h8ct2w. The gateway does not read CI: no merge gate on checks, no CI auto-fix — Decision Record

> Date: 2026-11-13
> Affects: `../spec/pr_gateway.md` (I1 · I10 · I19 · I50 · I53 · I54 · I55 · I56 · I57 · §5 After confirmation · §7) · `../spec/github_pr.md` (I2 · I18 · §5) · `../spec/triggered_conversations.md` · `../spec/claude_agent_harness.md` · `../spec/app_prompt.md` · `../spec/pr_workspace_lifecycle.md` · `../spec/console_chat.md` (I46) · `../spec/chat_delivery.md` · `../spec/deploy_runtime.md` · `../cp_share/deployment.md` (`QPLAY_GATEWAY_AUTO_MERGE_VERIFY_EVERY`) · `prompts/gateway.main-ci.user.md` · `prompts/gateway.ci-fix.user.md` (removed) · `server/src/modules/gateway/{GatewayMergeService,GatewayMainCiWatchService,ReviewMergeDecisionService,ReviewPipelineService,gateway.module}.ts` · `server/src/modules/gateway/{GatewayCiFixService,GatewayBaseRedService}.ts` (removed) · `server/src/config/{env,GatewayProperties}.ts` · supersedes parts of [qp0166](qp0166-a-conversation-row-says-what-its-agent-is-doing.md), [tr1g8k](tr1g8k-a-trigger-starts-a-conversation-session.md), [pj4w8c](pj4w8c-an-app-prompt-is-a-jobs-system-or-user-and-holds-only-what-the-model-cannot-know-and-the-code-depends-on.md)

## 0. Summary / TL;DR

The PR gateway no longer reacts to CI results. A merge does not read the PR's checks: it neither waits for running checks,
nor refuses on failed ones, nor holds when the lookup fails, and no one is told that a merge was stopped by CI. The CI
auto-fix is gone — no scan for red PRs, no fix turns, no push to a PR branch, no "CI 실패" notice in the author's
conversation. The base-red comparison and its CTO notice are gone with the two things it served. The auto-merge queue
merges whatever the line tip's checks say: no wait after K merges, no stop on a red tip, no stop while `main` is red.
A failure that lands is fixed on the line after the merge.

## 1. Context

Measured 2026-11-13:

- quvi `main` carried a test-compile error: `BreakdownConstantsAllOrNothingTest` against the `Nl2sqlWorkflowExecutor`
  constructor as a q-play back-merge's conflict resolution had changed it (01:48 UTC). Every PR to `main` then failed
  `check-quvi` for a reason that was not its own.
- `main`'s own deploy build never compiles the tests (`deploy.yml` builds without unit tests), and 51 of its last 60 runs
  had been cancelled by `cancel-in-progress`. `main` never runs `check-quvi` at all, so the
  base comparison never saw that check red on the base and judged every failure to be the PR's own.
- About 20 open quvi PRs were each given up to three CI auto-fix turns. A deploy interrupted the running attempts, and at
  20:34 KST about 30 started within 30 seconds. With the PR-trigger conversations they filled all sixteen conversation-turn
  slots, and people's own conversations waited
  4 to 8.5 minutes for a turn.
- The merge gate refused the same PRs as failed, and the auto-merge queue would not merge them either.
- 2026-11-13: CI auto-fix on a PR's branch is not needed, and a CI failure is not a reason to hold a merge — failures are
  fixed on `main` after the merge.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The merge and CI | A merge — by click, batch, final approval or the queue — does not read the PR's checks: no wait while they run, no refusal when they fail, no hold when they cannot be read, and no "CI 체크 실패로 머지 안 됨" notice to the approver or the author | decided 2026-11-13 | §1: the gate refused PRs for a base failure it could not see |
| (2) The CI auto-fix | Removed: no scan, no edit turn, no push to a PR branch, no notice in the author's conversation, no `ciFixEnabled`/attempt cap/grace settings, no `gateway.ci-fix.user` prompt | decided 2026-11-13 | §1: the fan-out filled the turn pool |
| (3) The base-red comparison | Removed with the gate and the fix it served, and with it the CTO's "base 브랜치의 CI 가 빨개요" notice and the hold-and-resume of a merge held for the base | decided 2026-11-13 | It existed only for (1) and (2) |
| (4) The auto-merge queue | One PR per line per tick, the oldest ready one, whatever the line tip's checks say; no wait after K merges, no stop on a red tip, no stop while `main` is red. `QPLAY_GATEWAY_AUTO_MERGE_VERIFY_EVERY` is not read; a value still placed is ignored | decided 2026-11-13 | (1) for the queue |
| (5) A red `main` | Still opens the CTO's main CI conversation that explains it; it no longer holds the queue, and its prompt no longer tells the agent that every merged PR was green | implementation | Not part of the decision; it changes nothing and blocks nothing |
| (6) What stays | Review, the conflict fix and its resume, backports, the delta review, approvals and drift locks, mergeability and conflict handling | decided 2026-11-13 | |
| (7) Old conversations | A CI fix's conversation (`gw-ci-<cycle id>`) already in a list keeps its label "CI 수정 #N"; none is opened any more | implementation | Removing the label would show a raw thread key |

## 3. Alternatives

- **Fix the base comparison** — match a PR's failure to the base's by its signature, or run `check-quvi` on the base tip.
  Both keep a gate and a fan-out that one wrong comparison turns into a pile-up, and the base's checks are not ours to run.
- **Turn `ciFixEnabled` off and keep the rest.** Removes the turn pile-up but keeps the merge gate refusing PRs for a red
  line.
- **Keep the wait for running checks.** Still reads CI on every merge and holds a click until a build ends; the decision
  is that a merge does not depend on CI.
- **Keep the queue's stop on a red tip.** The same dependency on CI, for the queue.

## 4. Consequences

- A PR whose checks are red, or still running, can land on `main` or a release line.
- Nothing in q-play fixes it, and nothing tells a PR's author or approver that CI was red when it merged. `main` can go
  red and stays red until someone fixes it on `main`; the main CI conversation explains a red `main` to the CTO
  and changes nothing.
- The queue drains at one PR per line per minute with no CI check between merges, so a break between two PRs is found by
  the line's own build, if at all.
- The GitHub App's `Checks: Read` is used by the main CI watch and by the release-tag flow, not by the merge.
- No schema changes: the CI fix and the base-red comparison kept their state in memory only. The branch-push record
  (`conversation_branch_push`) stays, for the closing notice a closed PR sends to the conversation that pushed its branch.
