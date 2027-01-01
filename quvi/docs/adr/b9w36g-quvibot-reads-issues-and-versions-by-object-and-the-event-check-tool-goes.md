# b9w36g. QuviBot reads Issues and Versions with one tool per object, and the event check tool goes — Decision Record

> Date: 2026-11-13
> Decision: QuviBot's `ReadApi`, which took a raw quvi REST path, is split into `ReadIssues` (views list, issue,
> assignees) and `ReadVersions` (views main, history, branches, pullRequests, reviewStatus, conflicts, diffMain, diff),
> each taking named, enumerated arguments; Versions are always read in the conversation person's Universe. The data
> surface's `CheckEventCondition` is removed.
> Rejected: keep `ReadApi` with a cleaner path list — the tool's contract would still be internal REST paths, and its
> name says how it reads, not what; keep the event check renamed and split as `ListEvents` / `GetEventStatus` — both
> duplicate `events/list` and `events/poll`, and a client that cannot subscribe is already served by an operator's
> recipient subscription (MEV-I11).
> 관계: partially supersedes ADR [r6ad5s](r6ad5s-quvibot-opens-its-own-named-branch-and-reads-pull-requests.md) §2 item 4
> ("one read op over quvi's own REST").
> 영향 도메인: quvibot (BOT-I2) · issue (ISS-C3) · mcp_event (MEV-I1, MEV-T5, MEV-C2, §1, §7) · mcp_server_forward (MSF-DC2)

## 1. Context

**ReadApi.** ADR r6ad5s gave QuviBot one read tool over an allow-list of the GET paths the screens use, "the way `gh api`
reads GitHub": `/issues`, `/issues/{id}`, `/issues/assignees` and eight `/semantic-layer/versions/...` paths. The reason
for one tool was sound: two tools that both fit "show me Issue #14" leave the agent to pick between them. In use, two
things showed:

- **The name says how, not what.** `ReadApi` tells the agent it reads an API. Whether it reads Issues or Pull Requests is
  only in the description, and a Deferred tool shows only its name and its group's sentence until it is opened.
- **Internal REST paths became the tool's contract.** The agent had to write `/semantic-layer/versions/42/diff-main` or
  `/issues?assignee=me&state=OPEN` as one string. Every path, query parameter and spelling lived in prose, nothing could be
  an `enum`, and a later rename of a screen's path would silently change the tool. The Semantic Layer paths also accepted a
  `universeId` override the agent had no reason to use.

**CheckEventCondition.** The data surface (`quvi-data`) carried a tool that, called without `event`, listed the caller's
event conditions and, called with one, ran it once as the caller. It was meant for clients that cannot receive MCP Events.
It was a second entry to what `events/list` and `events/poll` already serve; one tool did two unrelated things (list and
run); and in the MCP Event spec's vocabulary "check" means run-and-judge-whether-to-notify, which this tool did not do.
MCP Event is an experiment, off by default, so the tool had no outside users to protect.

## 2. Decision

1. **Split ReadApi by the object read.** `ReadIssues` reads this Universe's Issues: `view` list (default), issue (needs
   `issueId`) or assignees; the list filters (`state`, `kind`, `form`, `assignee`, `createdBy`, `due`, `q`, `sort`, `turn`,
   `page`, `size`) are named arguments with `enum`s where the values are closed. `ReadVersions` reads the Semantic Layer's
   Versions: `view` main, history, branches (`status`), pullRequests, reviewStatus / conflicts / diffMain (`versionId`), diff
   (`fromVersionId`, `toVersionId`). A field the view does not take is rejected, and an unknown filter value is rejected
   instead of being read as "no filter".
2. **The Universe is never an argument.** `ReadVersions` reads the conversation person's Universe; the `universeId`
   override ReadApi accepted is gone. `ReadIssues` stays in the conversation's Universe for System Admin too (ISS-I1).
3. **Everything else about reading stays.** Same permission checks as the screens, as the conversation's person; the same
   12000-character window read on by `offset`; nothing written. Opening, approving, declining and merging a Pull Request
   stay a person's (BOT-I2).
4. **Remove CheckEventCondition.** It leaves the data surface's `tools/list`, its Audit Log rule and the connection screen's
   tool list. A client that cannot subscribe has an operator subscribe a Notification recipient for it (mail or a Webhook,
   MEV-I11), or asks its question with the data surface's other tools.

## 3. Why

**One tool per object keeps r6ad5s's reason and drops its cost.** r6ad5s merged the Issue reads into ReadApi so that no two
tools fit "show me Issue #14". Splitting by object keeps that: an Issue question fits only `ReadIssues`, a Pull Request
question only `ReadVersions`. What changes is the form of the call. A `view` enum and named arguments are what a model
reads most and gets wrong least; a path string is free text the model composes from prose. The tool-authoring rule is to
pick the form that makes the wrong call impossible, and an `enum` does that where a path cannot.

**Why not a tool per view.** Eleven tools for eleven reads would put several tools on the node that fit "is #14's Pull
Request ready?" — the failure r6ad5s merged them to avoid. A read tool may bundle what is read together.

**Why the event check goes rather than being renamed.** Renaming and splitting it (`ListEvents`, `GetEventStatus`) fixes
the vocabulary but keeps a second door to the same concept: `events/list` already lists, `events/poll` is already the pull
form. The client it was for — one that cannot subscribe — is covered without it by an operator's recipient subscription,
which also goes through Notification's gate. Removing an experiment's tool now costs nothing; removing it after clients
depend on it would.

## 4. Consequences

- **`quvibot.md`** — BOT-I2's links name `ReadVersionsHandler`. Rule text is unchanged: QuviBot still reads Pull Requests.
- **`issue.md`** — ISS-C3's links name `ReadIssuesHandler`.
- **`mcp_event.md`** — MEV-T5 is removed (its ID stays empty). §1 no longer offers a data-surface tool; MEV-I1 no longer
  names a check tool; MEV-C2 says clients only subscribe themselves; §7 lists an on-demand list-or-run tool as out of scope.
- **`mcp_server_forward.md`** — MSF-DC2 no longer lists `CheckEventCondition`.
- **Seed tools** — `ReadApi` is removed from the manifest and the name contract. The next boot deactivates its row and
  detaches it from every node; `ReadIssues` and `ReadVersions` are seeded into new QuviBot nodes, and existing deployments
  link them on the Pipeline screen (BOT-C29). The other Issue tools, the Survey skill and the Issue screen's "continue in
  QuviBot" prompt name `ReadIssues`.
- **Tool Policy** — a policy written for `quvi-data:CheckEventCondition` or for `ReadApi` stays as a row naming a tool that
  no longer exists; it matches nothing.
- **ADR r6ad5s** — partially superseded: §2 item 4's "one read op over quvi's own REST" and its allow-list of paths. Reading
  Pull Requests, the reasons Issue reads were merged, and every other decision in it stay in force.

## Appendix

### Changelog
- **2026-11-13** — Written.
