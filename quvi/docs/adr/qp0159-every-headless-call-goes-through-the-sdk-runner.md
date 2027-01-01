# qp0159. Every headless claude call goes through one runner on the Agent SDK — `claude -p` is gone from the app — Decision Record

> Date: 2026-09-30
> Affects: `../spec/claude_agent_harness.md` (§1 · §3 entry script, direct invocations · §5) · `server/src/bin/claude-p.ts` (new) · `server/src/common/{ClaudeRunner,Proc}.ts` · `server/package.json` (`@anthropic-ai/claude-agent-sdk`) · the one-shot calls (`WebChatTitleService`, `SessionCompactService`, `IssueExplainActionService`, `ReviewAssistService`, `DeployInfoService`) · the entry scripts (`pr.sh`, `analyze-error.sh`, `gateway-review.sh`, `gateway-merge-fix.sh`, `docmill.sh`, `docmill-chat.sh`, `docmill/lib/claude-agent.sh`) · `server/src/modules/pr/{EditSandboxService,SandboxContainerService}` · ADR [qp0067](qp0067-headless-means-p-or-the-agent-sdk.md), [qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md)

## 0. Summary / TL;DR

**One runner, `server/src/bin/claude-p.ts`, takes `claude -p`'s flags and runs them through the Agent SDK.** It reads
the prompt from stdin and answers in the same shape: the result text by default, or the stream-json lines. Every
call the app made to the host's `claude -p` now runs it instead:
- the five one-shot calls, as `node <runner> -p …`;
- the seven entry scripts, as `node "$QPLAY_CLAUDE_P" -p …`.

The scripts keep their policy (tool lists, prompts, sessions, hooks) word for word. `Proc` puts `QPLAY_CLAUDE_P` in
every child's environment. A script inside a sandbox (the edit turn) gets a copy of the runner in its workspace, with
the image's SDK.

The conversation went to a live SDK session in qp0154. With this, nothing the app runs calls the host binary headless.

## 1. Context

- **The host binary updates itself** (measured 2026-09-29: a box moved 2.1.283 → 2.1.284 with no deploy). Control-plane
  pinned it (`93e1534`), but a pin only makes the next release a decision.
- **`-p`'s announced future is `--bare`**, which reads no OAuth login. Every slot is an OAuth login.
- **The SDK brings its own CLI, fixed by the lockfile** (qp0067), and states as options what the CLI would otherwise
  take from its defaults.
- **Where the calls run:** the one-shot calls and most scripts run in the app's container. The server is
  there as `/tree/server/dist` with its `node_modules`, and the server's source is not. `pr.sh`'s edit turn runs in the
  edit sandbox, whose image carries the SDK at `/opt/agent-session`.
- **Measured on 2026-09-30** on the control-plane host, model `haiku`, the host `claude -p` 2.1.285 against the runner
  (the SDK's CLI 2.1.284), with the same flags. They matched on:
  - the read-only envelope: Bash neither offered nor run, with the same answer, and Edit/Write refused;
  - `--append-system-prompt` after Claude Code's prompt;
  - `--add-dir` reads;
  - `--mcp-config` with `--strict-mcp-config`;
  - a `Bash(git status*)` deny rule;
  - `--session-id` then `--resume`, including a session the host CLI began, resumed by the runner;
  - stream-json's message sequence;
  - the tool list the model is offered (identical);
  - an unknown model: the same text, exit 1.

  `analyze-error.sh` ran end to end through the runner. A copy of the runner outside the server's package, with
  `QPLAY_AGENT_SDK` pointing at a separate install, ran as it will in a sandbox.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Shape | A drop-in runner for `claude -p`'s flags, not a rewrite of each script | decided 2026-09-30 | The scripts' policy is the part that was hard to get right; the transport is what changes |
| (2) Flags | `-p`, `--model`, `--permission-mode`, `--effort`, `--add-dir`, `--allowed-tools`, `--disallowed-tools`, `--append-system-prompt`, `--mcp-config`, `--strict-mcp-config`, `--output-format text\|stream-json`, `--verbose`, `--session-id`, `--resume`, `--dangerously-skip-permissions`, `--settings`, `--include-partial-messages` — what the app passes. **Anything else fails the run (exit 2)** | measured (the set is read off the call sites) | A flag dropped silently changes a turn's permissions or prompt with nothing in a log |
| (3) Defaults | Claude Code's system prompt with the append (`systemPrompt: preset`); settings sources left unset, so all load as `claude -p` loads them | measured (parity) | The SDK's own defaults differ: no Claude Code prompt |
| (4) Output and exit | Text: the result's text (else its errors). Stream-json: every message. Exit 1 on an error result; the SDK's throw after an error result it already yielded adds nothing | measured | The callers read stdout for the outage check (I16) and some read the exit code |
| (5) Where scripts find it | `Proc` sets `QPLAY_CLAUDE_P` for every child. A script with none fails (`${QPLAY_CLAUDE_P:?}`), with no fallback to the host binary | decided 2026-09-30 | A fallback would keep `claude -p` alive silently |
| (6) In a sandbox | The app copies the runner into the workspace as `.claude-p.mjs` and passes `QPLAY_CLAUDE_P` and `QPLAY_AGENT_SDK` (the image's SDK) on `docker exec`. An edit sandbox of another image is replaced, keeping its volume. A missing SDK is reported as such | decided 2026-09-30 | The edit sandbox's image, not the host, carries the runtime |
| (7) The server's dependency | `@anthropic-ai/claude-agent-sdk` `0.3.284`, exact — the version the sandbox image pins | decided 2026-09-30 | `server/PORTING.md` allows no new dependency without saying why: this is the runtime the calls move onto, and both places run one CLI version |

## 3. Alternatives

- **Rewrite each script and call in TypeScript on the SDK.** Many call sites carry policy that was measured into shape.
  Moving it and the transport at once makes a regression impossible to place.
- **Keep the host binary, pinned.** It stays `-p`: `--bare` becomes the default the day a pinned version is raised.
- **Fall back to `claude` when the runner is missing.** The failure would be invisible, and so would the `-p` it keeps.

## 4. Consequences

- **The CLI version that answers every headless call is the lockfile's.** Raising it is a dependency bump in
  `server/package.json` and in `sandbox/agent-session`. Keep the two equal.
- **Running a script by hand needs `QPLAY_CLAUDE_P`**: `server/dist/bin/claude-p.js` after `npm run build`, or
  `/tree/server/dist/bin/claude-p.js` in the app's container. Without it the script stops at once.
- **Still `claude`, and not headless inference:**
  - `claude auth status` and `claude auth login`, the slot login on a pty (I14's exception);
  - the Java tree, which is not deployed;
  - `script/code_review/intent.sh`, a developer's tool run by people.
- **The first edit turn after this deploy replaces each gateway workspace's edit sandbox container** when its image
  is older. The workspace and its Claude state stay.
