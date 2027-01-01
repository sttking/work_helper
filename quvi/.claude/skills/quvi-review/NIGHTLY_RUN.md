# Nightly Run — running the daily review

Asked to *run* the nightly review — by a schedule or by a person — drive `nightly.py` from a clone of `daquv-core/quvi` with `main` checked out. Working through the findings it leaves is this skill's interactive half (`SKILL.md`), a different request.

A night's review is proportional to that day's changes: rule cards hit by changed code or specs, and one broad review of every product area and of the whole tree's structure, those that failed last night and those that hold a changed file first. Then it fixes, the most severe first, whether found tonight or carried over: every finding it reaches becomes its own pull request, and stale fix PRs are re-judged. A finding whose own lines did not change while its file did is rechecked once a week, not every night. One run ends with one fresh run issue, the previous run issues closed, and a batch of fix PRs for people to review. The review part takes about three hours; the fix part has no time limit and runs until the candidates run out, so a run can take much longer than one night.

## Before

`gh` (authenticated), `git` and `python3` on the machine. `nightly.py start` stops at P0 with a reason when something is missing.

The ledger (what has been verified) lives on the `nightly-review-state` branch; the script pulls it at start and force-pushes it as it records. Nothing to set up for this.

## During

There is no long-running process. Each step is a short command; the review work between steps is yours to hand to subagents.

1. `python3 .claude/skills/quvi-review/nightly.py start` — opens the run issue and prints the first jobs.
   Pass the speaker as the fix commits' author: `--author "<name> <email>"` (the roster in the working directory has both). Without it, commits go under the git config, or the gh account's noreply address.
   **UI/UX stage.** Three ways, chosen by the request. All target the shared staging server (typically `https://test.daquv.com`),
   where quvi changes are tried after CI and merge; the data is test data, and people use the server too.

   **On quring (`--ui-screens <target>:<account>`) — in a conversation that has the `screens` server's tools.** The request names
   both (for example `--ui-screens test:qv_demo`). Do not call `screens` yourself: the subagents do, and one that
   finds the account not listed, or not `READ_ONLY`, writes nothing and says what was listed; put that in the answer. Never ask for an account's mode or roles to be
   raised, and never take another account instead. There are groups that look for defects (`S`, and one `C…` for every twelve changes on screens), with tasks an account that only looks can do: every menu entry, the admin app, finding a row in a long list, a form up to its button, narrow windows; and groups that only propose improvements (`P1`–`P3`).
   Give each `ux` job to its own subagent, two at a time — a person has two screens, so no more — and start the next as one ends.
   When a subagent has got no answer to its first `screens` or `screen_open` for 5 minutes, stop it and give the job to a new
   one, once; after a second time leave the job and go on with the others. What this way does not have:
   - **No observer.** The server keeps no record of console, network or DOM, so there are no `uiobs` jobs and no comparison of a
     screen's structure with the last review; the summary says so. A failed request shows only as what the screen shows.
   - **Nothing that needs a write**: a save that is refused, a chat answer, a setting followed to its effect.
   - **No build number** while the server's shell has no `/version`: a finding may be about a build older than `main`.
   Every UI suggestion the run draws is opened; there is no cap. `--ui-only` and `--dry-run`
   work as in the task way.

   **By tasks (`--ui-link`) — in a conversation that has the `ui-browser` and `quvi-session` tools.** The request names a quvi
   link (for example "run the nightly review, UI/UX on the `다큐브_개발망_테스트서버` link"): start with `nightly.py start --ui-link <link>`.
   Nothing else is passed: no account, no cookies. The stage writes a standing group `S` (chat answer drawn, every sidebar entry
   opened, one edit to the end) and one group `C…` for every twelve merges that touched screens (`UI_PATHS` in `ui_track.py`) since the
   last UI review. A `ux` job is a person using the screen: the subagent loads the tools, picks an account from
   `quvi_ui_accounts` by its `purpose`, and does the tasks, writing what blocked or misled it. A `FULL` session writes for real
   on the shared server — the prompt says to name what it makes `ui-review` and to leave what was there. Then each group that
   wrote its result gets a `uiobs` job: a **different** subagent that reads the record the run left (console, network, DOM) and
   reports where the screen and the facts differ. Give the two kinds to different subagents, and the `ux` jobs one at a time —
   the browser tool's behaviour under parallel sessions is not measured yet. A subagent that is not given `ui-browser` (cron,
   CI, `claude -p`) cannot run this; `nightly.py run --ui-link` refuses.

   To run only this stage (a manual look, or after a fix to the tools), add `--ui-only`: `nightly.py start --ui-only --ui-link <link>`
   skips recheck, review, validation, dedup and fixing, and goes straight to the `ux` jobs. It ends at `done (UI/UX only)` with
   `ui-summary.json`, and it does not close earlier run issues; the next full run takes its findings over like any earlier run's.
   Add `--dry-run` to write nothing to GitHub (the agents still use the test server for real). Because dedup is skipped, the
   same defect found by two groups stays two findings in that run.

   The stage reads the server's build from `<server>/version` (the address the actors report, kept in the ledger). When the
   server runs an older `main`, the changed-screen groups take only the merges up to its build — the rest wait for the night
   the server has them — and a new bug whose cause is a file changed after the server's build is carried unjudged instead of
   published. The standing group's observer also gets the screens whose structure (the class vocabulary of the first settled
   DOM) changed since the last UI review, with the merges in between, and reports a change no merge explains.

   A group's run record `runs/<group>.json` also carries `gone`: the ids of earlier findings the actor looked at and found no
   longer there. Only those count as gone. An earlier finding the run did not look at is carried to the next night unjudged,
   however often — a task run does not pass every screen, so not seeing a finding is not a fix. A change the record does not
   name, a task it says it `stopped`, and a suggestion whose drawing could not be opened go to the next night too.

   **By screens (`--ui-url`, `--ui-user`, `--ui-cookies`) — the older way, for a place without those tools.** It reads the routes
   from web_quvi's controllers, which `main` no longer has, so on `main` it stops with that message; use one of the two ways above.
   (a) Call `quvi_ui_session(link, user)`. It answers `{link, baseUrl, user, landingPath, landingUrl, cookies}` or a refusal sentence.
   (b) Write the `cookies` array as JSON to `<NIGHTLY_ROOT>/ui/session.json` with mode 0600 (`umask 077` first, or `chmod 600` right
      after). It stays on this machine, outside the repository: never commit it, never post it to GitHub or the run issue, never
      paste it into a subagent's prompt or an answer.
   (c) Start with the three flags: `nightly.py start --ui-url <baseUrl> --ui-user <user> --ui-cookies <NIGHTLY_ROOT>/ui/session.json`
      (all three or none). The track reaches the server directly, signs in with those cookies and only reads: every browser drops
      non-GET requests at the network layer. A navigation that lands on `/login` means the session was refused or has expired; the
      stage stops and the summary says `UI/UX stage did not run: session refused or expired`. Each quvi account has its own
      Universe, roles and LLM, so a stage covers one (link, user). The account must have **UI check** allowed on the Users screen
      — Read only is enough, since this way only reads. To pick the account by purpose, call `quvi_ui_accounts(link)`.

   **Missed.** With the review jobs comes one `missed` job: the pull requests people merged since the last run that touched
   the screens and were not this review's own. It judges each — defect, taste, an adopted suggestion, or a change — and
   whether an open finding had it first; for what was missed, who should have found it (the screen tasks or the code review)
   and a one-line lesson. The lessons go into the next screen tasks (tonight's included) and area reviews. Taste — why
   people reshaped a screen — is written into the `frontend-component` skill's casebook (`taste.md`), which every agent that
   builds or fixes a screen reads; `nightly.py` opens or updates one pull request for it (branch `taste-casebook`, label
   `taste-casebook`). `--ui-only` skips this job.

   When the request names no link and no screen, or the tools are absent (no key set on the link yet) or refuse, start without any UI flag; the
   summary says the UI/UX stage did not run, and your answer says why (nothing named, tool absent, or the refusal sentence).
2. Every printed job line is `<kind>\t<id>\t<prompt>` under a header naming the repository root (a worktree). Give each job to a subagent with this prompt, filled in:
   > Repository root: `<root>`. Read `<prompt>` (paths in it are relative to the repository root) and do exactly what it says. Work only under that root. Never edit source files, commit, push or call `gh`. Reply with the single line the prompt asks for.

   `fix` and `refresh` jobs carry a fourth column: their own repository root (a fresh worktree per finding or PR). Give each one subagent with this prompt instead:
   > Repository root: `<root>`. Read `<prompt>` and do exactly what it says. Work only under that root. You may edit files there and build and test through the `build.py` the prompt names; never commit, push, switch branches or call `gh`. Reply with the single line the prompt asks for.

   A `fix` subagent may also get the `ui-browser` and `quvi-session` tools: a fix that changes a screen's JS or CSS is then
   looked at on the test server with the worktree's static files before it replies (`fixing.md`).

   `review`, `missed`, `ux` and `uiobs` jobs get one subagent each. `recheck`, `validate` and `dedup` jobs may go up to four per subagent, done one after another. Run about eight subagents at a time (in the `fix` step as many as it prints), in the background, and wait for their notifications. A subagent held in a tool call that does not come back sends no notification: when one has written nothing to its transcript for 15 minutes, stop it and go on. Its job counts as failed, and what it was given is asked again the next night. Never make such a call yourself: a call
of your own cannot be stopped, and a `screens` call held a whole run for an hour on 2026-12-30.
3. When every job of the step has come back, run `nightly.py next`. It reads what the subagents wrote, records it, and prints the next step's jobs. Before that, give a job whose subagent wrote nothing to a new subagent, once (`nightly.py jobs` lists them); a job still without a result counts as failed, and its cards or area go to the next night.
   **The `fix` step does not wait for all.** As soon as a `fix` or `refresh` subagent ends, run `nightly.py next <id>` with its
   id (several ids when several have ended meanwhile). That records it — commit, push, PR — and prints only the new jobs that take
   the free places: start those at once and leave the running ones alone. Name an id only when its subagent has ended; naming a
   running one takes its worktree away. A subagent that ended without a result gets one new subagent with the same prompt first;
   name the id after the second. `next` without an id records only the jobs whose result file is there. `next` takes a minute or two:
   run it in the background or with a long timeout, and collect the ids that end meanwhile for the next call. After a restart of the
   sandbox the subagents are gone: `nightly.py jobs` lists what has no result — give those out again.
4. Repeat 2–3 until `next` prints `done`. `nightly.py jobs` reprints the jobs still missing a result.

The steps are `recheck → review → validate → ux → dedup → fix → done` (`ux` only with a UI flag; in the task way it is two rounds, actors then observers, and on quring the actors alone); a step with nothing to do is passed straight through. `fix` keeps a fixed number of jobs running: each `next` records what ended and fills the free places from the queue. That number is four per build place of `build.py`, and there is one build place per 2 CPUs and 3 GiB of the sandbox's own limits; `--fix-wave N` on `start` or `next` sets another number, and the environment variable `NIGHTLY_BUILD_SLOTS` another number of build places. Do not start more than it prints. While 20 or more fix PRs wait for their CI checks, `next` gives out nothing new and prints `held:`: more PRs would only make that queue, which other people's PRs stand in too, longer. The stage goes on: with jobs still running, call `next <id>` as they end; with none running, call `next` again after 10 minutes (a timer or a wait, not a held call), and as often as it says `held:`. `--fix-checks N` on `start` or `next` sets another number, 0 none. A candidate that names a file an open fix PR or a running fix changes waits for that one. It goes on until the candidates run out, or until the hour `--fix-until HH:MM` (KST) gives: after it `next` gives out nothing new, and once the running ones are recorded writes the summary and ends. It ends the same way when a newer run has closed this run's issue: that run has carried the findings over and goes on with them, and leaves alone what this one still has claimed. Expect many rounds. There is no cap on the number of PRs, and none is to be added without the person's own word (10 a night against 130–220 new ones took the open findings from 51 to 1,550 in five nights); `--no-fix` skips the stage. The `next` that leaves `validate` first takes the screenshots and measurements for `ux` itself — about 10–15 minutes, so give that call a long timeout or run it in the background. Report the `P0`–`P6` lines and failures, nothing else.

`nightly.py` does every GitHub write: it opens the night's run issue, comments as units are recorded, carries the open findings over, closes the previous run issues, pushes the fix branches, opens, updates and closes fix PRs, opens UI mock PRs (label `ui-mock`, one per suggestion — it never closes or touches them after), opens or updates the
casebook PR, and pushes the state branch. Being asked to run it is being asked for those writes. Do not edit code, commit or write to GitHub yourself; fix subagents edit only their own worktree, and no subagent commits, pushes or calls `gh`. Never merge a fix PR.

Do not end the turn before `done`.

## After

If this run used the older UI way (`--ui-cookies`), delete `<NIGHTLY_ROOT>/ui/session.json` once the run is `done` (it is a signed-in session). The task way leaves no such file. Then read `<NIGHTLY_ROOT>/<date>-<sha8>/summary.json` and answer in a few lines:

- the run issue and the `main` sha it reviewed
- units done/failed, new findings, reconfirmed
- recheck verdicts (valid/resolved/changed), how many were carried without a recheck because their files did not change, and how many got no verdict (`recheck.not_decided`)
- duplicates merged (`dedup` in the summary)
- the previous run issues closed, or why closing was blocked
- what was found and not posted, by reason (`not_posted`), and the open questions (`questions`)
- how many agent jobs ran and how long it took (`agent_jobs`, `minutes`)
- fix PRs (`fix` in the summary): opened, spun off, found already resolved, failed; stale PRs fixed again, closed, rebased, left alone; and why the stage stopped
- the missed line: people's screen pull requests judged, how many of their defects and taste this review had found first,
  what it missed by side, and the casebook pull request if one was opened or updated
- the UI/UX line (the server and the account it ran as; bugs by severity, new / still there / gone; intents, the mock PRs opened and why the others were held), or that it did not run and why. In the older way, attach `<NIGHTLY_ROOT>/<date>-<sha8>/ux-review.html` to the answer if this environment has a place for files meant for the person (it holds screenshots of test-server data — never post it to GitHub); the task way has no such file

If the session ended before `done`, run `start` again (with the UI flag, if this run had one; in the older way call `quvi_ui_session` again if the cookies file is gone or the stage reports an expired session). The new run supersedes the partial issue the same way it supersedes any previous one, and reuses the recheck verdicts already reached at the same `main` sha.

Without subagents (cron, CI) `nightly.sh` runs the same steps through `claude -p` (`nightly.py run`). The UI/UX stage runs when `--ui-url`, `--ui-user` and `--ui-cookies` are given, between `validate` and `dedup`; without them the summary says it did not run. A headless run has no `quvi_ui_session`, so it starts without them.
