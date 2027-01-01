# iq4g7r. People write issues and an agent manages them — phase 1: a quvi issue's conversation in the CTO's chat, its close the CTO's and measured, and a repository's conversations in its own group — Decision Record

⚠️ **Partially superseded** (2026-12-02) — (12): the agent is no longer kept from opening PRs, labelling or organising; it decides what the issue needs. Also **partially superseded** (2026-12-02) — §4's first consequence: an issue's conversation is no longer kept for good; it goes when the issue is closed and nothing is left in it. Also **partially superseded** (2026-12-02) — (10) and (11): the agent closes the issue itself with `gh`, there is no close card and no record of proposals, and the measure is a person's reopen, read from GitHub. Everything else here holds.

> Date: 2026-12-02
> Decision: Every issue of daquv-core/quvi has one conversation in the CTO's chat. Whatever happens to the issue — opened, edited, reopened, closed, a comment written or edited, a merged PR that names it — goes on there as a new turn, whose first words say what happened; the turn judges from evidence whether the issue is done, keeps one marked status comment on the issue, answers what it can check, and proposes a close on a card the CTO answers. Every proposal and answer is kept to measure agreement. Conversations about a repository go in that repository's chat-list group — QUVI, Q-Play — and the app's earlier ones move there.
> Rejected: Let the agent close by itself in phase 1 — nothing has measured whether it judges "done" as the CTO does; keep the state only in the conversation — a conversation ends with its sandbox, and the next one would start blind; a screen for the proposals — the work tools' card already is the place a person answers an agent's write; the card's own row as the record — it is deleted after 30 days and holds no reason; one conversation per event, or a headless run — scattered or unseen; a data migration for the groups — the mapping would be copied into SQL, and a draining slot keeps placing the old way after it ran.
> Affects: `../spec/issue_agent.md` · `../spec/triggered_conversations.md` (I8 · I19 · I19a · I22) · `../spec/console_chat.md` (I49) · `../spec/pr_gateway.md` (I56) · `../spec/ui_review.md` (I5) · `../spec/work_tools.md` (I3 · I19 · §4) · `../spec/app_prompt.md` (§2) · `../spec/issue_tasks.md` (§6) · `prompts/issue.agent.user.md` · `server/src/modules/trigger/{IssueAgent,IssueConversationService,RepoGroups,RepoGroupReconcileService,PipelineConversationService,ReviewConversationService}.ts` · `server/src/modules/work-tools/{IssueCloseTools,WorkTool,WorkToolWriteCard,WorkToolRegistry}.ts` · `server/src/modules/webchat/WebChatGroupService.ts` · `server/src/modules/gateway/{GatewayMainCiWatchService,UiReviewService,GatewayConflictFixService,GatewayGithubClient}.ts` · `server/src/controllers/github-webhook.controller.ts` · `server/src/db/schema/issue_close_proposal.ts` · `server/drizzle/0169_issue_close_proposal.sql`
> Relation: builds on [dhwnze](dhwnze-a-gate-step-never-runs-out-of-sight-a-busy-conversation-queues-it-and-a-broken-one-gives-way-to-a-new-one.md)'s queue.

## 0. Summary / TL;DR

- **People write issues; an agent manages them.** Phase 1 is quvi's issues only, each with one conversation in the
  CTO's chat, keyed on the issue, named `quvi#<n> <title>`, set up on the repository alone.
- **Every event is a turn.** An issue opened, edited, reopened or closed, a comment written or edited, a merged PR that
  names the issue: the conversation is told what happened and goes on. Bots, apps, the agent's own comments (marked) and
  the nightly review's run issues wake nothing.
- **Never out of sight.** A busy conversation queues the events and runs them together after its work; one that cannot
  be gone on in gives way to a new conversation, which reads the issue and its status comment; nobody to own it, nothing
  runs and the administrators are told.
- **The state lives on the issue**: one status comment the agent keeps and edits in place — the verdict, the line that
  says when it is done, the PRs, what waits on a person.
- **"Done" from evidence**: code, merged PRs, `main` and the release lines it needs, the shared test server's commit —
  never the issue's state or its sentences.
- **Closing is the CTO's in phase 1, and measured**: the agent proposes on a card; [실행] closes it, [취소] does not; every
  proposal, answer and the CTO's next words are kept.
- **A repository's conversations go in its group**: quvi's in QUVI, q-play's in Q-Play; the app's earlier ones in PR
  Review and Auto Pipeline move there; a repository with no group of its own keeps the old groups.

## 1. Context

- The CTO, 2026-12-02: "People should only write good issues; an agent manages the issues." Managing — is it done, what
  does this comment ask, what is left, who is it waiting on — was the CTO's own work in his conversations.
- Measured over the CTO's last 60 days of conversation (as handed in with the request, 2026-12-02): 870 messages were about
  an issue; 64% of them were work an agent could have done alone, 24% needed one confirmation from him, and 12% only he
  could do. Phase 1 is shaped by the first two: the agent does what it can alone, and the confirmation that closes an
  issue becomes one card.
- The webhook already received `issues` and `issue_comment` for every repository the App is installed on, and a merge
  arrives as `pull_request`. The gate's steps already run in the CTO's conversation about a PR, and #1975 (ADR dhwnze) gave
  them a queue for a busy conversation and a new conversation for a broken one.
- A conversation is held only as long as its sandbox, so a conversation per issue cannot be the issue's memory across
  weeks; the issue itself can.
- The CTO's chat list put every PR conversation in PR Review and every step's own in Auto Pipeline, whatever the
  repository. With issue conversations joining them, the CTO asked for the list by repository (decided 2026-12-02).

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Which issues | daquv-core/quvi's issues — not its PRs | decided 2026-12-02 ("daquv-core/quvi issues only") | Phase 1 |
| (2) Whose conversation | The configured CTO's, the PR gateway's owner; no CTO, or one with no chat or conversations off: nothing runs and the administrators get the error notice, as dhwnze (5) | decided 2026-12-02 | — |
| (3) One conversation per issue | Keyed `t:issue:<repo>#<n>`, named `quvi#<n> <title>` (as a PR conversation is), set up on the repository alone — none of the CTO's memory, skills or MCP, as a pipeline step. Its first words say what happened, then the standing instructions | decided 2026-12-02 | `triggered_conversations.md` I9 |
| (4) What wakes it | `issues` opened, edited, reopened, closed; `issue_comment` created, edited; a merged PR whose title, body or commits name the issue (`#n`, `owner/name#n`, its address), a closing keyword (close, fix, resolve) said apart | decided 2026-12-02 | (1) |
| (5) Numbers | Events wait for a working conversation up to 2 hours, then are shown there unhanded; a turn may run 30 minutes (Fix & Push's limit) before it is interrupted; one merge wakes at most 10 issues, closing references first; an issue closed within 10 minutes of the CTO's [실행] is the app's own close; a comment is handed up to 4,000 characters | implementer's choice — provisional, to be confirmed | The first is a bound so a stuck conversation cannot hold an issue's events forever; the third keeps a line-merge PR from opening dozens of conversations |
| (6) What wakes nothing | An event a bot or an app caused (GitHub's `Bot` type, a `[bot]` or `app/…` login; an issue opened or a comment written through an app); a comment carrying the agent's mark; an issue labelled `code-review` (the nightly review's run issue). A merge is told whoever merged it — the auto-merge queue merges as an app | decided 2026-12-02 | The agent's comments go out as the CTO, so only the mark tells them apart |
| (7) Never out of sight | A working conversation gets one row saying the issue's events run there next; events that arrive meanwhile join the same next turn. A conversation that has ended or lost its sandbox gives way to a new one (the old one told so), which re-reads the issue | decided 2026-12-02 ("never headless, never invisible") | [dhwnze](dhwnze-a-gate-step-never-runs-out-of-sight-a-busy-conversation-queues-it-and-a-broken-one-gives-way-to-a-new-one.md) (1), (4) |
| (8) State on the issue | One status comment, marked `<!-- qplay-issue-agent:status -->` and edited in place: the verdict, the "done when" line, the PRs, what waits on whom, the commit it was checked against. Every other comment of the agent's starts with `<!-- qplay-issue-agent -->` | decided 2026-12-02 | §1 |
| (9) What the turn does | Judges "done" from code, merged PRs, presence on `main` and the release lines it needs, and the test server's `/version` commit; summarises a new comment for the CTO and answers it on the issue when the answer is a fact it can check; follows the rules drawn from the CTO's history (read code and PRs first, do not ask what is settled, finish what you start, invent no rule, never commit to a merged PR, short plain words). The text is the app prompt `issue.agent.user` | decided 2026-12-02 | `app_prompt.md` — a sentence changes without a deploy |
| (10) Closing | The agent never closes; it calls the work tool `issue_close`, offered to the CTO alone, whose card he answers: [실행] posts the agent's closing comment (marked) and closes the issue as completed, as him; [취소] closes nothing. One card per issue at a time | decided 2026-12-02 ("closing needs the CTO's yes in phase 1") | `work_tools.md` I4 |
| (11) Measuring agreement | Every proposal is a row kept without end: the proposed comment and evidence, the answer (agree for [실행], disagree for [취소], none for a card never pressed), and the first words the CTO typed in that conversation after the card — what the answer was on. A work tool may now be told when its card is posted and when it is cancelled, to keep such a record | decided 2026-12-02 | The card's row is deleted after 30 days and keeps no reason |
| (12) Not in phase 1 | Opening PRs from issues, assigning people, labels, splitting or merging issues, editing the issue — the agent says in the conversation what it would do | decided 2026-12-02 | Phase 1 |
| (13) A repository's group | `daquv-core/quvi` → QUVI, `daquv-core/q-play` → Q-Play, in English whatever the screen language, kept in one map. Every conversation the app places about one repository — a review card's, a gate step's about a PR, a step's own, Main CI's, a UI proposal's, a conflict fix's, an issue's — goes in its repository's group; a repository the map does not name keeps PR Review or Auto Pipeline | decided 2026-12-02 | found by name, made if none stands |
| (14) The ones already there | The active slot, hourly from five minutes after boot, moves the app's placements in a standing PR Review or Auto Pipeline group into the group of the first repository of the conversation's setup; a placement the person or claude made stays; an emptied group goes. Nothing moves twice | decided 2026-12-02 ("should end up in QUVI"); the hour is implementer's choice | A draining slot places the old way until it stops |

## 3. Alternatives

- **The agent closes by itself.** The point of phase 1 is to find out whether it can; until the CTO's answers say so, a
  close is his.
- **Ask in words in the conversation.** An answer typed in a sentence cannot be counted; the card's two buttons can, and
  the words he types after it say why.
- **A screen of proposals.** Not asked for; the card already is where a person answers an agent's write.
- **The card's write row as the record.** Deleted after 30 days (`work_tools.md` I12) and with no reason in it.
- **State only in the conversation.** It goes with its sandbox, and a new conversation would ask again what the last one
  knew; the issue is read by everyone.
- **A conversation per event, or a headless run.** The first scatters one issue over many threads; the second is the work
  the CTO cannot see.
- **All repositories at once.** quvi is where the history was measured; the list of managed repositories is one constant.
- **A data migration for the groups.** It would copy the map into SQL and run once while the old slot still places the
  old way.

## 4. Consequences

- The CTO's chat has a conversation for every quvi issue that has had an event since, all in QUVI. Each event costs a turn
  on his claude accounts.
- A deploy that stops the slot while events wait loses that turn — the queue is the slot's memory. The next event re-reads
  the issue.
- The "remark" is the first thing the CTO typed after the card, whatever it was about; measuring reads it with that in mind.
- The agent's comments are the CTO's on GitHub; the mark is an HTML comment, invisible on the page.
- quvi PR conversations already in PR Review move to QUVI on the first hourly run after the deploy, and steps' own quvi
  conversations from Auto Pipeline with them. A group the person renamed is not found by name, as before.
- The map names q-play now; q-play's PRs are not reviewed by the gateway today, so Q-Play fills only when its
  conversations exist.
- The numbers in (5) are provisional and are the CTO's to confirm.
