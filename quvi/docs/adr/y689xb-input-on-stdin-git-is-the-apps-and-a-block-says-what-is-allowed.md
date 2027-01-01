# y689xb. A headless claude call takes its input on stdin, leaves git and the build to the app, and is told what is allowed when it is blocked — Decision Record

> Partly superseded 2026-11-10 by [pj4w8c](pj4w8c-an-app-prompt-is-a-jobs-system-or-user-and-holds-only-what-the-model-cannot-know-and-the-code-depends-on.md): the second channel — the system prompt no longer restates that git and the build are the app's, nor says in advance what is allowed where a block has no body; the mechanical block (the deny list, the git guard, the wall) is the one channel. Input on stdin, the app owning git and the build, and effort stand.

> Date: 2026-04-22
> Affects: `../spec/claude_agent_harness.md` (I1 · I4 · I5 · I10 · I15 · §3 direct one-shot invocation · §5 · §6) · `pr.sh` (`git-guard`, `resolve`) · `analyze-error.sh` · `server/src/bin/claude-p.ts` · `server/src/modules/claude/ClaudeStreamJson.ts` · `server/src/modules/pr/PrEditService.ts` (`effortFor`, `parseStream`) · `sandbox/agent-session/turn-options.mjs` (`effort`) · the one-shot callers (`WebChatTitleService`, `IssueExplainActionService`, `ReviewAssistService`, `PrOfMonthJudgeService`, `SessionCompactService`) · ADR [qp0028](qp0028-conversation-sandbox-orchestrator.md) §3
> Written 2026-10-01 from the spec §2 that #606 deleted (#608); the decision is older than this record.

## 0. Summary / TL;DR

These rules apply to every entry point that runs claude headless. They were learned one incident at a time:

- **Input goes on stdin, never on argv.** A query that started with `-` was parsed as an option (2026-05-07). A
  query with accumulated prior context exceeded the kernel's single-argument limit and died with `execve E2BIG`
  (2026-05-11).
- **The app owns every git state transition and the build. claude only edits the working tree.** This is enforced on
  two channels: a mechanical block (a deny list, or inside the sandbox a `PreToolUse` hook) and the system prompt.
- **A block that can carry a body says what is allowed instead.** A block that has no body channel gets its "what is
  allowed" from the system prompt, written in advance.
- **Effort is set per session and defaults to `high`**. `ultra` turns on ultracode and opens
  `Agent`/`ToolSearch`.
- **The output is stream-json, parsed in the process.** The exceptions are error analysis and the direct one-shot
  call, which return plain text. One-shot generation that needs no tools runs the runner directly, with no shell
  wrapper. It keeps the same discipline, and when it fails the caller falls back.

How a claude outage is read from that output is [tas61n](tas61n-a-claude-outage-is-read-at-one-exit-after-the-run.md).
The runner every call goes through is [qp0159](qp0159-every-headless-call-goes-through-the-sdk-runner.md).

## 1. Context

- **2026-04-22 (`a32b1358`).** `explore.sh` switched to `--output-format stream-json`. This let Java parse claude's
  Read/Grep/Glob calls and save them as the turn's tool history.
- **2026-05-07 (`db27fc93`): a query read as an option.** A person's query started with `---|---|` (a markdown table).
  It was passed as `claude -p "$QUERY"`, so the CLI took it as an unknown option and exited at once. The person got
  the "(plan 텍스트 없음)" fallback. Also, the script's last `echo` overwrote claude's exit code, so Java never saw
  the failure. The fix fed the prompt as `<<< "$QUERY"` and propagated the exit code.
- **2026-05-08 (`b0a2d5db`): the model opened PRs itself.** On 5/7 quvi's `CLAUDE.md` gained a PR rule ("feature/fix
  → dev only"). claude read it from the workspace. In plan it wrote "PR target: dev", and in apply it ran
  `gh pr create` itself. That bypassed q-play's path (`GithubPrService`, the App token, a base from `computeRef`):
  a v3.0 PR went to dev, and its author was the box owner's PAT. The fix added two things to apply:
  - a `--disallowed-tools` block on `git push`, `gh` and `hub`;
  - an `--append-system-prompt` rule saying q-play does commits, pushes and PRs. The rule is stated in the system
    prompt so that it outranks the workspace `CLAUDE.md`.

  The deny list later grew to cover every git write and the build commands.
- **2026-05-11 (`0d1add2f`): E2BIG.** The plan call of a refined PR died in `execve` with error=7 (Argument list too
  long). The query, with its prepended prior context, was `pr.sh`'s fourth argument. The limit is `MAX_ARG_STRLEN`,
  128KB for a single argument (measured: a kernel constant, and the error was observed). As a side effect the DB kept
  a phantom `claudeSessionId`, which trapped the next plan in a dead resume. The script's own input moved to stdin.
- **2026-06-02 (`afc8d4a6`).** The claude-md overlay has no length bound, so it went to `explore.sh` as a file path
  (`QPLAY_OVERLAY_FILE`), not as an argument.
- **2026-06-04 (`3182c2fc`): effort.** The `/effort` slash (later `/config effort`) added a session effort level,
  `high` when a session opens. The server injects it as `QPLAY_EFFORT`, and the shell translates it:
  - `low`…`max` → `--effort <level>`;
  - `ultra` → `--settings '{"ultracode":true}'`, with `Agent`/`ToolSearch` opened.

  The commit and `pr.sh` record that a subagent inherits the parent's `--disallowed-tools` (measured: "검증됨").
- **2026-06-10 (`6661057c`): the first block that taught.** The background-Bash hook denied a `run_in_background`
  call with "taken over, do not re-run, end the turn". It did not just refuse.
- **2026-07-08 (`ea37363a`): one-shot generation moved to claude.** Commit messages and PR titles had been generated
  through LangQv (Gemini), which had two problems:
  - its bean needed an LLM credential at boot, so discarding the Gemini service-account file broke context loading
    and blocked redeploys;
  - the new key for the qap gateway failed against `generativelanguage` with 400 `API_KEY_INVALID` (measured: a
    functional probe).

  The two calls were moved to the host's `claude -p`, already authenticated, in the shape the session summary
  already used: prompt on stdin, plain text on stdout.
- **2026-09-17 (`1258ef5b`, PR #363 partly accepted).** "A block does not end at a refusal" was written down as a
  principle. The hook already did it, but someone adding a new block could stop at the deny.
- **2026-09-28 (`22ff31b3`, #622): the sandbox lost its deny list.** The edit sandbox runs claude with
  `--dangerously-skip-permissions`, so it has no deny list. Since then the git rule had been a prompt alone.
  `pr.sh` became its own `PreToolUse` hook (`git-guard`). It was verified with `--dangerously-skip-permissions`:
  `git reset --hard` was denied and the working tree was left untouched.

## 2. Decision

What holds now:

1. **Input on stdin.**
   - `pr.sh` reads `QUERY="$(cat)"` and `analyze-error.sh` reads `CONTEXT="$(cat)"`. Each feeds the runner with
     `<<<`.
   - The runner (`claude-p.ts`) reads the prompt from stdin (qp0159).
   - Every one-shot call hands the prompt to `Proc` with `.stdin(prompt)`.
   - The agent session takes the person's words on the attach client's stdin (ADR
     [qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md)).
   - Only constant system prompts of bounded length ride on argv. Nothing of unbounded length does.
2. **Git and the build are the app's.** `pr.sh resolve` enforces this on two channels.
   - **Mechanical, outside the sandbox:** a deny list covering git commit/add/reset/checkout/switch/restore/stash/
     rebase/merge/cherry-pick/revert/clean/push, `gh`, `hub`, `mvn`/`gradle`, `./build.sh`, `make`, `npm`/`yarn
     build`, and the docker deny list.
   - **Mechanical, in the sandbox:** the `git-guard` hook, passed with `--settings`. It denies the same git
     subcommands and fails closed on input it cannot read. The wall stops `push`, `gh` and `hub` as well, because
     no write credential is inside.
   - **The system prompt:** "call no git command … no build or test … these rules outrank the workspace
     `CLAUDE.md`'s git instructions".
   - Read-only git (`status`, `diff`, `log`, `show`) stays open, so both sides of a conflict can be compared.
3. **A block says what is allowed.**
   - Where a block can carry a body, it states why and what to do instead. The `git-guard` reason ends with "Edit
     files only; git status/diff/log/show are fine."
   - A deny list or a whitelist auto-refusal has no body. For those, the system prompt says in advance what is
     allowed: for example `docker exec` for inspection, or listing the options in markdown instead of calling
     `AskUserQuestion` (spec I11).
4. **Effort per session, default `high`.**
   - `chat_session.effort_level` defaults to `high`.
   - `PrEditService.effortFor` passes it as `QPLAY_EFFORT` and `pr.sh` translates it. The agent session maps the
     same env the same way (`turn-options.mjs`, `effort`).
5. **Output.**
   - `pr.sh` and the agent session emit `stream-json --verbose`. One line is one JSON: `result` is the final body,
     the `tool_use`/`tool_result` pairs are the tool history, and lines that do not parse are skipped.
   - `analyze-error.sh` and the direct one-shot call return plain text.
6. **The direct one-shot call.**
   - It is `Proc.cmd(node, <runner>, -p, --permission-mode default, --output-format text)` with the prompt on stdin
     and stderr drained to the log. `Proc`'s timeout kills the child.
   - It has no tool envelope, no overlay and no session.
   - Each caller sets its own timeout: the chat title (90 s), issue explanation (3 min), review reason reinforcement
     (180 s), the PR-of-the-month first-stage judge, and the session summary (5 min). Those timeouts are not recorded
     as decided anywhere.

## 3. Alternatives

- **The query on argv.** This was the design before 2026-05-07, and it failed in both of the ways described above.
- **Deny alone.** What set off 2026-05-08 was an instruction the model had read, the workspace `CLAUDE.md`. A deny
  list blocks only the commands it names. A system prompt that outranks the instruction answers it. The spec's reason
  for keeping both channels is that deny alone had left gaps.
- **The prompt alone.** A prohibition written in a prompt is forgotten as the context grows, and different models
  follow it to different degrees. This is the reason ADR qp0028 §3 used to reject a write token inside the wall. The
  sandbox ran on the prompt alone for its git rule until 2026-09-28, and that gap is what `git-guard` closed. No
  measurement of forgetting is recorded. The claim is the reasoning as written on 2026-09-17.
- **A refusal with no body.** The model retries the same goal with another command. The retry eats the turn budget,
  and sometimes it finds a path that was not blocked. A tool error is the last prompt the model reads before it acts,
  so it is the most reliable place to say what to do instead.
- **LangQv/Gemini for one-shot text.** It needed a boot-time credential and did not fit the qap gateway (2026-07-08).
- **A shell wrapper for one-shot text.** That generation needs no tool envelope, no stream-json and no overlay.
  Running the runner directly keeps the same traps handled (stdin, drain, timeout) with nothing reinvented.

## 4. Consequences

- **Reasons that belonged to the Java era.** Java wrote the prompt to `ProcessBuilder`'s stdin and drained
  stdout/stderr on dedicated threads; that code was deleted by #753, and the TypeScript `Proc` that replaced it reads
  both streams as they arrive. The reason itself (a child blocks on a full 64KB pipe) is about the pipe, not the
  language, so it carried over.
- **`git-guard` guards against forgetting, not evasion.** A script file or an alias gets past it. In the sandbox,
  builds rest on the prompt alone (spec I4). That gap is accepted, and nothing records it as planned work.
- **The effort setting lost its surface.**
  - `/config` was removed on 2026-09-17 (on the grounds
    "nobody uses them"), and its handler left the code with `afce8c93` (2026-09-28). From then on a session ran at
    its default `high`, and `ultra` could be reached only by editing the row.
  - The subagent inheritance of `--disallowed-tools` was measured on the host path (`3182c2fc`). The sandbox has had
    no deny list since 2026-09-28 (#622).
- **Exploration, where stream-json began, was removed on 2026-09-29** (`5da80a08`, #646). The overlay file
  (`QPLAY_OVERLAY_FILE`) went with `explore.sh`.
- **Commit message and PR title generation, the reason one-shot text moved to claude on 2026-07-08, left with the PR
  open flow in the TypeScript port** (`53908038`, 2026-09-29).
- **Every one-shot call carries the outage line** (tas61n). A new call site copies the shape in §2.6,
  including the slot and `checkClaudeOutage`.
