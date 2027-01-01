# tr1g8k. A trigger starts a conversation session — people register triggers, and the app's own claude steps run as conversations — Decision Record

> Partly superseded 2026-10-27: (6)'s "a failure before that sends nothing" — the first failure of a streak is told; the switch-off notice and the one-time case stand.
> Partly superseded 2026-11-05: (9) — the PR review, the delta review and every ledger update are the CTO's, who watches the gate; those about a PR run in CTO's one conversation about it, and read GitHub read-only. The rest stands.
> ⚠️ **Partially superseded** (2026-11-10) — (10)'s headless run of "a step with nobody", for the PR review only: the review runs only in the CTO's conversation about the PR and fails (retried) when there is none to be had. The other steps stand as written.

> Partly superseded 2026-11-13 by [h8ct2w](h8ct2w-the-gateway-does-not-read-ci-no-merge-gate-on-checks-no-ci-auto-fix.md): the CI auto-fix is no longer among the app's steps in (8), (9) and (15) — it is removed. The rest stands.
> Partly superseded 2026-12-03: (11) — a step's conversation carries nothing of its person's unless the CTO's `pr` app trigger gives it a setup, which applies whoever owns the conversation. The rest stands.

> Date: 2026-10-05
> Affects: `../spec/triggered_conversations.md` (new) · `../spec/pr_gateway.md` (I1, I24) · `../spec/claude_agent_harness.md` (§6) · `server/src/modules/trigger/` (new) · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/common/GithubActor.ts` · `server/src/modules/gateway/{PrGatewayService,GatewayDriftReviewService,VersionDiffUpdateService,GatewayCiFixService,GatewayBackportExecutor,GatewayPreviewVerifier}.ts` · `server/src/controllers/{triggers,github-webhook}.controller.ts` · `server/src/db/schema/conversation_trigger.ts` · `server/drizzle/0047_conversation_trigger.sql` · `server/src/config/{env,GatewayProperties}.ts` · `../cp_share/deployment.md` · `web/src/triggers/` · #867, #592

## 0. Summary / TL;DR

**One primitive: a trigger starts a conversation session.** The conversation is an ordinary one of the person it
belongs to — a new thread, its first row saying what started it and the words it was given, the turn's tool lines and
answer below. The person can open it, join the turn, stop it and go on after it.

Two things sit on the primitive:

- **Triggers a person registers** on `/triggers`: once at a set time, on a cron schedule (Asia/Seoul), or when
  something happens on a GitHub repository (a PR merged or opened, a push, an issue opened). Each fire starts a
  conversation of that person's, running as that person.
- **The app's own claude steps** — the gateway's PR review, the delta review after an approval, the version ledger
  update, CI auto-fix, and the backport port with its self-fix. Each now runs as a conversation of the person it
  concerns. The pipeline reads the turn's answer where it read the headless call's output.

This answers #592 (subscriptions): a subscription is the cron case of the primitive.

## 1. Context

- Six kinds of claude run started without anyone typing, all headless one-shots through the SDK runner (ADR qp0159).
  None left a transcript a person could open. What a person saw was the verdict comment, a card, or a `gw-ci-<cycle>`
  row nobody could reply into (ADR qp0166). Error analysis, the sixth, was removed on 2026-10-01.
- Why they move onto conversations, as put on 2026-10-05: every run's process should be open to see,
  supervised by a person and recorded in one consistent way; people here understand agents well and have reason to
  study how each step works.
- An earlier decision (2026-10-01) said a result comes as a notice and a conversation starts when a person opens one.
  It already named the direction for the remaining runs: "the work runs and leaves a session". This decision goes one step further for
  those runs — the work **is** the session.
- A conversation turn's tokens are issued for an email and a session, and the relays resolve a token to its person. So a turn can run as a person who is not logged in at that moment.
- Other agents ship person-registered triggers: Devin Scheduled Sessions, Cursor Automations, Claude Code Routines,
  ChatGPT and Gemini scheduled tasks.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The primitive | A trigger opens a new conversation of its owner's and sends its first words as a turn nobody typed. `chat_session.seed_from` says what started it (`t:…`) | #867 | One mechanism for cron, one-time, events and the app's own steps |
| (2) No kind of its own | A triggered conversation is not marked or listed apart from the person's other conversations, and is not shared. What others need from it reaches them as its result — the verdict comment, the card, the PR | decided 2026-10-05 ("자동 실행 대화라는 걸 따로 구분할 이유가 없다 … 대화 자체가 아니라 결과물을 공유") | A conversation is its person's; what is shared is what it produced |
| (3) Identity of a registered trigger | It runs as the person who registered it: their conversation, their GitHub access, their saved setup | decided 2026-10-05 | Running as the App would let anyone make the App act for them |
| (4) Who may register | Everyone signed in, each seeing only their own | decided 2026-10-05 | — |
| (5) Numbers | 20 triggers per person · a cron schedule fires at most once in 15 minutes | decided 2026-10-05 | Triggered runs share sandboxes and claude accounts with interactive conversations |
| (6) Failure | A run that could not start or did not answer is a failure. 5 in a row switch the trigger off, with one notice. A failure before that sends nothing — except a one-time trigger's, which is told at once. A run that answers sends one notice | decided 2026-10-05 (the 5); follows #867 for the rest; the one-time case from the review of #1118 | A trigger that keeps failing must not become a daily failure notice. A one-time trigger is switched off by its fire, so it has no fifth failure: without its own notice a reminder that could not run would vanish unsaid |
| (7) What an event tells the conversation | Identifiers only: repository, number, address, branch, commit, who did it. No title, no body | implementer's choice | The conversation reads the rest itself as its person, so a trigger shows its owner nothing GitHub would not |
| (8) The app's own steps | PR review, delta review, version ledger update, CI auto-fix, backport port and its preview self-fix run as conversations | decided 2026-10-05 | §1's second bullet |
| (9) Whose conversation each step is | Review, delta review, CI auto-fix: the PR's author. Backport: the backport's owner (the final approver, as before). Ledger update: the reviewer who decided, or the merged PR's author | implementer's choice, following (2) | The person the work is about; others get its result as before |
| (10) A step with nobody | It runs headless, as before: an author outside the roster, a bot's PR, a direct push, a merge with no cycle, the conversation switched off | implementer's choice | The pipeline must not stop for want of a conversation |
| (11) What a step's conversation carries | No memory, no skills, no MCP, no docs of its person; only the repository | implementer's choice | The same step must not come out differently for whose conversation it is |
| (12) Where a step works | In the conversation's sandbox, on a clone it fetches as its person. An editing step's changes come out as a patch that the app applies to its own workspace, where it builds, commits and pushes as before | implementer's choice | The conversation sandbox mounts no host tree (ADR qp0048); the app still makes every commit (pr_gateway I24) |
| (13) Time limits | A step keeps the limit its headless call had (review 600 s, ledger 420 s, backport 60 min; none for an edit turn). Past it the turn is interrupted | follows the existing values | — |
| (14) Sizes and cadence | Trigger name 200 characters, words 20,000; the first row quotes up to 20,000; due triggers are looked for every minute, 20 per look | arbitrary | — |
| (15) Every kind of step | PR review, delta review, ledger update, CI auto-fix and the backport port (with its self-fix) all run as conversations. No setting puts a kind back to headless: a step is headless only for want of a person (8) | decided 2026-10-05 | The direction is that the app's own work is open to the person it concerns, and a step run out of sight is the riskier one. A per-box list (`QPLAY_PIPELINE_CONVERSATION_STEPS`, which left CI auto-fix and backport headless unless named) was added in review of #1118 without being asked for; it made the direction a box's option, and is removed |
| (16) A GitHub trigger's repository | One its owner can read on GitHub, asked as the owner (`GET /repos/{owner}/{name}`) when the trigger is registered and before each run. No login, a 404 or 403, or no answer: nothing is registered, no conversation starts, and the run is a failure | review of #1118, 2026-10-05 | The webhook reaches the app for every repository its App is on, whoever may read it. (7) holds only if the identifiers obey the rule it gives for the rest: a branch name, a commit and who pushed are things GitHub would not show a person who cannot read the repository |
| (17) A trigger's setup | Picked per trigger with the pickers a new conversation has, when it is registered or after; none picked, the owner's saved setup as it is when the trigger fires. A GitHub trigger's repository comes first in whatever was picked | decided 2026-10-05 | A scheduled job works on something particular. With only the saved setup, a job's repository either rides in every conversation its owner opens or is left for the job to clone, without the repository's CLAUDE.md and skills that picking it places |

## 3. Alternatives

- **Keep the steps headless and record their prompt and result for [대화하기].** Proposed first. It keeps the
  verdict path untouched, but the process — which files were read, which commands ran — stays invisible, and nobody
  can stop a run. Rejected for the reason in §1.
- **A screen where everyone reads every automatic run.** Offered as a way to make the runs public. Rejected (2): it
  makes automatic runs a kind of their own and shares conversations instead of results.
- **A registered trigger runs as the App.** Rejected (3).
- **Mount the pipeline's tree into the conversation sandbox**, so a step works on the very tree the app made. The
  tree is deleted when the step ends while the conversation lives on, and the conversation sandbox is built on having
  no host path. Not chosen (12).
- **Let an editing step's conversation commit and push itself, as its person.** The commit would be the person's
  rather than the app's, and pr_gateway I24 would end. Not chosen (12).
- **"Deploy finished" as an event.** Not built: nothing tells the app that a deploy completed — control-plane calls
  drain and promote on it and reports nothing back (`docs/cp_share/deployment.md`). It needs a signal from
  control-plane first.

## 4. Consequences

- **The review is no longer held read-only by its tool list.** As a conversation it runs inside the sandbox wall
  with its author's GitHub access, and "read only, no comment, no push" is an instruction in its first words. A PR's
  content can therefore ask the reviewing agent to do what its author could already do themselves; it gains nothing
  beyond that. The headless path keeps the read-only envelope.
- **A step's verdict depends on a conversation turn.** A person who stops the turn fails that run: the review is
  retried by its retry rule, the delta review reads as unclear, a CI fix reports nothing changed.
- **A build in the conversation sandbox is unmeasured.** The edit sandbox a headless CI fix or backport builds in has a
  10 GB ceiling and, where a box has one, the host's shared Maven store mounted read-only; the conversation sandbox has
  6 GB (ADR qp0173) and fetches through the package cache instead. On 2026-10-02 a `java` process in a conversation sandbox was killed at its ceiling with 5.9 GB resident
  (control-plane's reading of `q-play-sandbox`'s kernel log). Those two steps build there all the same (15): a build
  that does not fit fails where its person can see it, and the answer to that is the sandbox's ceiling, not a run out of
  sight.
- **A trigger keeps a copy of its setup.** It does not follow the preset it was filled from; changing what a trigger
  works with is done on the trigger.
- **A GitHub trigger costs one GitHub call per run**, as its owner, before the conversation starts (16). An owner who
  loses access to the repository sees the trigger fail and, after five runs, switch itself off.
- **A step costs a sandbox**, where a headless call cost a process. What the frequent ones (a review on every new
  head, the CI-fix sweep) add to the box was not measured before this change. #867 asked for that measurement first;
  it is still owed.
- **An editing step can fail in a new way**: the conversation's clone is not on the commit the workspace is on, so
  its patch is refused and the step fails, saying so.
- A turn that a deploy hands to the new slot is answered there; the waiting step reads that answer from the record.
- `gw-ci-<cycle>` threads are no longer written when the fix runs as a conversation; its lines go to that conversation.
- `GithubActor` gains one place where the automation mark does not win: a triggered conversation's turn runs as its
  owner even when a scheduler tick or a webhook fired it.
- The sandbox paths in this change — placing files, taking a patch, a turn started by the app — were built without a
  sandbox to run them in. They are covered by unit tests over fakes only.
