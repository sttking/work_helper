# qjs61b. A PR branch is overwritten only on a lease; a conflict is resolved by code driving git and undone only by an abort; a closed PR is cleaned up from the webhook — Decision Record

> Date: 2026-04-29
> Affects: `../spec/github_pr.md` (I7 · I8 · I10 · I11 · I12 · I13 · I17) · `../spec/claude_agent_harness.md` (`pr.sh resolve`) · `CLAUDE.md` ("No destructive git") · `server/src/common/GithubPrService.ts` (`pushBranch`, `createPr`, `findOpenPr`, `updatePr`) · `server/src/modules/gateway/{GatewayConflictFixService,GatewayRetestService,GatewayBackportExecutor}` · `server/src/modules/pr/CherryPickConflictResolver.ts` · `pr.sh` (`resolve`, git-guard) · `server/src/controllers/github-webhook.controller.ts` · `server/src/modules/webhook/GithubWebhookService.ts` · `server/src/modules/liquibase/LiquibaseTestService.ts`
> Written 2026-10-01 from the spec §2 that #606 deleted (#608); the decision is older than this record.

## 0. Summary / TL;DR

Three rules for how q-play writes to a PR branch and cleans up after one. All three were made for the person's PR
workspace, which was retired on 2026-09-29. This record also says
what each came to govern after that.

- **Overwriting a pushed branch takes a lease.** Before the push, `ls-remote` reads the remote's current sha, and the
  push is `--force-with-lease` on that sha. A push that slipped in meanwhile is refused. If a PR on the same head is
  already open, its title and body are PATCHed instead of a new PR being created.
- **In a conflict, code drives git and claude edits only file content.** Both sides' intents are evidence, and
  neither side is preferred by default. What cannot be reconciled keeps its markers.
  - Recovery is an abort and nothing else: no `reset --hard`, no `checkout -- <file>`, no `stash drop`.
  - An undo for a completed rebase was **left out on purpose**, because it is essentially a reset.
  - This was built for the person's rebase in `/pull-request pull`, retired on 2026-09-29. The principle moved to the
    gateway's conflict fix.
- **A closed PR is cleaned up from the webhook, at workspace granularity.** The controller verifies the HMAC and
  answers 200 at once. The cleanup runs asynchronously. The workspace is found by its PR link, and an active one is
  aborted.

How backport branches are cleaned on close, and the one deletion gate (`deleteRemoteBranch*`, github_pr I14a),
are recorded elsewhere and not repeated here.

## 1. Context

**The webhook (2026-04-29).** One App-level webhook receives every installed repository's events (079667d0).
- A PR closed or merged on GitHub left its workspace and preview running.
- The commit verified HMAC-SHA256, handled only `pull_request` `closed`, matched `pr_workspace.github_pr_url` and
  aborted with a GitHub reason.
- The work went async on `prExecutor` because of a "5-second ack" policy. The controller's comment adds that a
  non-2xx answer would bring a storm of retries from GitHub.

**Submodule PRs (2026-06-05 to 2026-07-17).** Option 2 opened a second PR on the langqv submodule (39271565). When only
the submodule PR closed and the meta (quvi) PR was still open, only that link was cleaned and the workspace kept.
Aborting would have deleted the open meta PR's head branch and so closed that PR. langqv was removed on 2026-07-17
(f06d49dc). Since then an active workspace has one link, and the branch was unneeded.

**Re-opening (2026-04-30 to 2026-06-24).**

- **2026-04-30 (f2ba9c5a).** A 422 from `POST /pulls` was always read as "the PR already exists". That hid the real
  cause, a body over GitHub's length limit. The 422 now returns the existing PR only when one is open, and otherwise
  shows GitHub's text.
- **2026-06-22 (4fad80e7).** Opening again on a PR that was already open renamed the chat anchor only. The GitHub
  title and body stayed as they were at the first open, because the 422 path returned the existing PR without updating
  it.
- **2026-06-24 (22c560fa).** `/pull-request pull` rebased the branch onto its base, so the local history no longer
  matched what had been pushed. The plain `git push branch:branch` was then refused as non-fast-forward, every time.

**Conflict resolution (2026-06-18 to 2026-06-26).**

- **2026-06-18 (52b17029).** A rebase conflict in `/pull-request pull` used to abort and point the person at SSH. It
  became automatic:
  - a mechanical first pass over self-evident hunks (whitespace, imports);
  - a claude resolve turn with Edit/Write only;
  - a check that no markers are left;
  - Java's `git add` and `rebase --continue`.

  When it still failed, `rebase --abort` returned to the state before the pull, and a natural-language reply was fed
  back as a hint. `pr.sh resolve` blocked `reset`, `checkout`, `stash` and the rebase writes. The commit states "no
  destructive command such as `reset --hard`".
- **2026-06-25 (eb620f61).** Only the person's own side had a "why": the resumed session's conversation. The base
  side showed only code between markers, so resolutions leaned towards the person's change. The base side's commit
  messages (`git log ORIG_HEAD..origin/<ref> -- <conflict files>`) were added, and the system prompt was made neutral.
- **2026-06-26 (283cb78a).** The spec recorded the rule: no destructive git on any path, and recovery is `rebase
  --abort`. It also recorded that "an undo feature that rewinds a completed rebase is essentially a reset, so it was
  left out altogether". The reason given is "the user's core principle of extreme wariness about work being destroyed
  by a dangerous command — upheld by removing a feature rather than adding one".
  - No commit records an undo being built or removed.
  - Who the user was, and the day of the call, are not recorded beyond that sentence.
  - On 2026-07-17 the rule moved from auto-memory into `CLAUDE.md` (0e99ff0e), as "on any path (Java automation or the
    user's explicit instruction)".

**Where "abort only" ran out (2026-08-05 to 2026-09-29).**

- **2026-08-05, measured (ac9a25af).** A resolution finished a rebase while silently dropping work. In `wonow-c1ee79`,
  2 of 30 feature files survived. Later commits had become empty, and `--skip` threw them away. A file-set check after
  the rebase was added, which marks such a result UNRESOLVED.
- **2026-09-22 (c9f31d31).** That check fires after the rebase has finished, so the caller's `rebase --abort` had
  nothing to abort. The branch stayed rebased while the card said "reverted". The fix used `reset --hard ORIG_HEAD` in
  that one case: the undo the rule had left out, built for the loss case only.
- **2026-09-29 (f16745ea).** The person PR workspace was retired, and with it `/pull-request pull`, its conflict
  resolution and that reset. `pr.sh` kept one mode, `resolve`, as the gateway's edit turn, with its prompt rewritten
  not to assume a rebase.

## 2. Decision

What holds now:

- **Push** (`GithubPrService.pushBranch`).
  - If the branch is not on the remote, a creating push. Otherwise `--force-with-lease=<branch>:<sha read by
    ls-remote>`.
  - A failed `ls-remote` is logged and falls back to a plain push.
- **PR creation** (`createPr`). On a 422, `findOpenPr` looks for an open PR on the same head. If there is one, its
  title and body are PATCHed and it is returned. If not, GitHub's 422 text is the error.
- **Conflicts** (`GatewayConflictFixService`, the board's [🤖 충돌 자동 수정]). The base is merged back into the PR head
  in a gateway-owned workspace on a borrowed branch.
  - **The mechanical pass** (`CherryPickConflictResolver`'s whitelist) goes first. The remaining files go to a claude
    turn in `pr.sh resolve`.
  - **git is blocked in that turn.** Outside the sandbox `--disallowed-tools` stops add, commit, reset, checkout,
    switch, restore, stash, rebase, merge, cherry-pick, revert, clean and push. Inside it the git-guard hook does.
  - **The system prompt** says: do not judge sides by the ours/theirs labels, which flip between a merge and a rebase.
    Weigh both intents, prefer neither, and leave an irreconcilable conflict's markers in place.
  - **The gateway's own prompt** asks it to preserve both sides, and gives the verdict's porting condition as
    direction. When the code cannot decide, the turn leaves that file conflicted and answers `QUESTION:`, and the
    question goes to a person.
  - **The code stages** only files that are actually resolved. If anything is still unmerged it runs
    `git merge --abort` and reports to the owner.
  - **Push** happens only after zero unresolved files, a preview that comes up, and an admin's [적용].
- **Recovery from a conflict is an abort.** That is `merge --abort` (here and in `GatewayRetestService`), or
  `rebase --abort` for a rebase. No undo exists for a completed merge or rebase. `github_pr.md` I12 states this
  as a rule for conflict recovery.
- **The close webhook** (`github-webhook.controller.ts`, `GithubWebhookService`).
  - **The controller** answers 401 when the HMAC fails, 503 when no secret is set, and 200 for everything else. The
    `pull_request` handling is fanned out on `prExecutor`.
  - **The gateway** gets every PR event first, isolated, so a failure there does not stop cleanup.
  - **Only `closed` cleans up.** The workspace is matched by `pr_link.github_pr_url`, then the legacy
    `pr_workspace.github_pr_url`.
  - **With no match**, the PR may be a baseline PR, which gets a notice, or a backport branch. Otherwise it
    is ignored.
  - **With a match:** a workspace already `CLOSED` with its branch not yet cleaned is cleaned now, and one already
    cleaned is skipped. An active one is aborted with `GITHUB_MERGED` or `GITHUB_CLOSED`.

| Number | Value | Evidence | Note |
|---|---|---|---|
| Webhook ack window | 5 seconds | not recorded | The figure is in 079667d0 and the controller comment as GitHub's. Where it came from is not recorded, and it was not checked against GitHub's documentation here |
| Lost files in `wonow-c1ee79` | 28 of 30 | measured (2026-08-05, ac9a25af) | Why "finished" is not "resolved" |

## 3. Alternatives

- **A plain push** (until 2026-06-24). Rejected: after a rebase it is refused as non-fast-forward forever.
- **`--force` without a lease.** Not taken: it would overwrite a push that slipped in after the sha was read.
- **Return the existing PR on a 422 without updating it** (until 2026-06-22). Rejected: the GitHub title froze at the
  first open.
- **Treat every 422 as "already exists"** (until 2026-04-30). Rejected: it hid the real cause.
- **Abort and send the person to SSH** (until 2026-06-18). Rejected: the conflict went back to the person with no help.
- **Give only the person's own side a "why"** (until 2026-06-25). Rejected: resolutions leaned towards that side
  (eb620f61).
- **Let claude run git** in the resolve turn. Rejected: the state transitions have to sit with one actor for the base,
  the author and the rebuild to be deterministic.
- **Force the markers away.** Rejected: a guess that compiles hides a lost intent. Markers left in place are caught.
- **Recover with `reset --hard`, `checkout -- <file>` or `stash drop`.** Rejected: an abort restores the same state
  with the commits kept.
- **An undo for a completed rebase.** Left out: it is essentially a reset. It existed for seven days only, as the loss
  case's `reset --hard ORIG_HEAD` (2026-09-22 to 2026-09-29).
- **Link-level cleanup when only a submodule PR closes** (2026-06-05 to 2026-07-17). Dropped: langqv was removed on
  2026-07-17 (f06d49dc), and no submodule PR was opened after that.
- **Clean up inside the controller before answering.** Rejected: an abort (containers down, branch cleanup) does not
  fit the ack window (079667d0).

## 4. Consequences

- **The reason for the lease went with `/pull-request pull` on 2026-09-29 (f16745ea); the lease was kept as a
  guard.**
- **The conflict principle survives in a different shape.** In the gateway there is no person behind the change.
  - The intents weighed are the two sides' code and the verdict's porting condition. No base-side commit messages are
    injected on this path.
  - An irreconcilable conflict becomes one question to a person, not a retry on a hint.
- **In the gateway a finished-but-lossy result is caught before any push.** Nothing is pushed until a preview comes up
  and an admin applies it. The case that needed a reset in the person path would end as a rejected fix instead.
- **An unmatched close passes quietly.** One webhook carries every installed repository, q-play's own included.
- **Answering 200 first means a lost cleanup is not redelivered.** A deploy that drops the async work after the ack
  loses the close for good, the same gap the gateway's hourly reconcile covers for reviews. For
  workspaces the time-based reclamation of `preview_lifecycle.md` is that net.
