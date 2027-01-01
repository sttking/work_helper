# qp0154. The conversation is a live Agent SDK session in its sandbox; the app attaches per turn segment — Decision Record

> Partly superseded 2026-09-30 by [qp0182](qp0182-background-work-outlives-the-turn.md): §4's "a turn nobody streams is lost from the screen" — the session now keeps that turn and the app watches for it while background work runs; and §2 (13)'s pin, which now also holds while the session has background work. The rest stands.
> Partly superseded 2026-10-01 by [v7k2qd](v7k2qd-a-turn-has-no-length-limit-and-a-drain-hands-it-over.md): (10) the drain waits on the segments streaming on the slot for at most 10 minutes, then hands them to the new slot. The rest stands.
> Date: 2026-09-30
> Affects: `../spec/claude_agent_harness.md` (§1 in-wall entry point · I19 · §5 · §6) · `../spec/console_chat.md` (I42 · stop request) · `sandbox/agent-session/` (`daemon.mjs`, `attach.mjs`, `session-core.mjs`, `turn-options.mjs`; `session.mjs` removed) · `sandbox/Dockerfile` · `server/src/modules/orchestrator/{OrchestratorTurnService,OrchestratorSandboxService,OrchestratorAssetService}` · `server/src/modules/claude/ClaudeStreamJson` · `server/src/modules/chat/ConversationLogService` (`answerTurn`) · `server/src/modules/command/QPlayEventService` · `server/src/config/QPlayProperties` (`session-runtime` removed) · ADR [qp0058](qp0058-ask-user-question-by-deferral.md), [qp0067](qp0067-headless-means-p-or-the-agent-sdk.md) · #618, #622, #624

## 0. Summary / TL;DR

**One Agent SDK session per conversation, living in the conversation's sandbox.** `daemon.mjs` holds the session
(`query` over streaming input) and listens on a socket inside the sandbox. It lives as long as the container: an idle
stop, the session's end or a replaced container ends it. **The app's slots do not**: a blue-green switch leaves the
session running, and the next turn segment comes from the new slot.

**The app attaches per turn segment.** Each segment is one `docker exec -i … node attach.mjs <ws> <sid> <new|resume>
<op>`, with the identity and the turn's tokens as env, as `chat.sh` had them. The segment's `stream-json` flows back
on the same connection, and the session closes it at the segment's end: the turn's `result`, or a question.

What the person gets, the way Claude Code's terminal has it:
- **A message sent during a turn joins it** at the next tool boundary (`priority: 'next'`). The turn's one answer
  covers both. The message is no longer refused with "이전 답을 아직 만드는 중이에요".
- **A question waits inside the same run.** `canUseTool` holds AskUserQuestion until the answer comes, then allows it
  with the answers. The app still sees ADR qp0058's shape (`stop_reason: "tool_deferred"`), so the card, `pending_ask`,
  the typed "other" and the stale-card rule are unchanged. The hook, the permission host and the second run are gone.
- **Stop is an interrupt**, not a kill. The session stays and takes the next message.

`chat.sh` and the `session-runtime` switch are retired.

## 1. Context

- **Every turn was a one-shot `claude -p`** (`chat.sh`). A second message during a turn was refused. A question cost
  two runs, deferred by a hook and answered by `--resume` (qp0058). Stop killed the process tree. #618 asked for a live
  session per conversation; qp0067 settled that the Agent SDK is headless and allowed.
- **#734 put an SDK path beside `chat.sh`, off by default.** Reading it against the SDK (0.3.284) found that it could
  not have served a turn as `chat.sh` does:
  - `appendSystemPrompt` is not an SDK option, so q-play's rules were silently dropped. The SDK's default is no Claude
    Code prompt at all; the option is `systemPrompt: {type: 'preset', preset: 'claude_code', append}`.
  - A new session was not given its id (`sessionId`), so the next turn's `resume` would not have found it.
  - `settingSources: []` loads no `CLAUDE.md` ("Must include 'project' to load CLAUDE.md files") and no user-level
    skills, so the orchestrator's rules and skills were both missing.
  - The image copied only `package.json`, so `/opt/agent-session/session.mjs` was never in it.
- **Measured on 2026-09-30** with the SDK 0.3.284 (bundled CLI), on the control-plane host, model `haiku`:
  - `applyFlagSettings({env})` on a live session changes what the next Bash call sees (`t1` → `t2`).
  - `setMcpServers` on a live session under `strictMcpConfig` replaces a server; the next call reached the new one
    (`m1` → `m2`).
  - A user message pushed with `priority: 'next'` during a 12 s Bash call was taken into the same turn; one `result`
    answered both.
  - Under `permissionMode: 'bypassPermissions'` AskUserQuestion still reaches `canUseTool` (despite the SDK's
    `CAN_USE_TOOL_SHADOWED` warning), and a 3 s wait before `allow` with `answers` continues the run.
  - `interrupt()` ends the turn with `result` subtype `error_during_execution`; the next message starts a new turn in
    the same session.
  - The daemon and attach, run end to end outside a container: a new session, a second turn with new tokens, a
    message joining a running turn, a question answered over a second connection, an interrupt, and a close.
- **The app's slots switch on every merge**, several times a morning. A session tied to a slot would end with
  it: context survives in the transcript, but a waiting question, background tasks and open MCP connections do not.
- **Turn tokens now outlive a slot**: they are in the database, so a session that survives a switch keeps
  working until the token expires.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Where the session lives | A daemon inside the sandbox, one per sandbox (so one per conversation), on a socket in the container's `/tmp`. `attach.mjs` starts it when there is none | decided 2026-09-30 ("resuming because the app was redeployed is annoying") | A slot switch must not end the conversation; tokens already cross slots |
| (2) The unit the app streams | A **segment**: from the request to the turn's `result`, or to a question. One connection per segment; the session closes it | decided 2026-09-30 | Each segment belongs to the slot that opened it. A slot that stops ends nothing but its connection |
| (3) A message during a turn | Pushed with `priority: 'next'`; the connection gets `{type: "q-play", event: "injected"}` and closes. The turn's answer answers every open question of the session asked before it (`answerTurn`) | decided 2026-09-30; measured (one `result`) | What the terminal does |
| (4) A question | `canUseTool` holds AskUserQuestion and writes ADR qp0058's `tool_deferred` line, ending the segment. `answer` resolves it with `answers`. A plain message while it waits answers every question with its text. One question at a time; a second is denied | decided 2026-09-30 (native); measured | The app's card and `pending_ask` stay; only the transport changes |
| (5) How long a question waits | As long as the sandbox runs: its idle stop (`idle-ttl`, 2 h since the last segment) ends it. An answer that finds no waiting call — the sandbox was restarted or replaced — reaches the session as a message | decided 2026-09-30 | No new number; the same clock as the sandbox |
| (6) The turn's credentials | Each segment carries fresh turn tokens (the expiry is issue + turn timeout). They are put on the live session: `GH_*` and `GIT_*` with `applyFlagSettings({env})`, the MCP servers with `setMcpServers`. Tokens are still issued and revoked per segment | decided 2026-09-30; measured | The request-lifetime rule ("a request lives as long as the turn") holds unchanged |
| (7) What reopens the session | A change in the system prompt, the model or the effort. Checked at each request, applied only between turns, by closing and resuming | decided 2026-09-30 | Those are fixed when a session opens |
| (8) The speaker | Pinned from the env that started the daemon (`QPLAY_USER_EMAIL`, `…_GITHUB_LOGIN`, `…_DISPLAY_NAME`, `…_SESSION_ID`). A request cannot change it | decided 2026-09-30 | The socket is inside the wall, under the model's own account |
| (9) Stop | `interrupt`: a waiting question is withdrawn and the turn ends with its own `result`. If this slot streams nothing, the running sandbox of the session is asked anyway — a turn another slot started | decided 2026-09-30 | The session survives a stop |
| (10) Drain | Counts segments streaming on the slot. An idle session and a waiting question are not counted | decided 2026-09-30 | Both belong to the sandbox, not the slot |
| (11) A container of an older image | Replaced at the session's next segment, keeping its volume | decided 2026-09-30 | The session runtime is in the image (qp0067); an older container has no daemon |
| (12) Settings the session reads | `settingSources: ['user', 'project', 'local']` (what `claude -p` read), `strictMcpConfig: true` (its `--strict-mcp-config`) | measured (#734's `[]` drops CLAUDE.md) | Parity with the retired entry point |
| (13) A message that joins a turn and the slot | It does not move the session's Claude slot, even when the slot is limited. The next turn moves it | decided 2026-09-30 | A new slot replaces the sandbox, and the running turn with it |

## 3. Alternatives

- **The session as a child of the app's slot.** Simpler: no socket, no hand-over. Every deploy ends every
  conversation's session, and a waiting question, background tasks and MCP connections with it.
- **Keep ADR qp0058's deferral on the SDK path.** A small change, but each question costs a second run, and a message
  during a turn and a stop stay one-shot imitations.
- **Queue a message sent during a turn after it (`later`) or cut the turn for it (`now`).** The terminal takes it at the
  next tool boundary, and that is what people know.
- **Keep the `session-runtime` switch.** A merge is a deploy, and there is no dev server yet. The switch would guard a
  path nobody exercises until it is turned on in production anyway.

## 4. Consequences

- **Memory.** A conversation's `claude` process now stays up until its sandbox's idle stop (2 h), instead of only for
  the length of a turn. The sandbox host carries one resident session per conversation that spoke in the last two
  hours.
- **A turn nobody streams is lost from the screen.** A turn whose slot died mid-segment (a drain cut short) keeps
  running in the session. Its answer is shown only if a message arrives before it ends, which adopts the turn. So is a
  turn the session starts on its own after a turn ended, such as a background task's completion. The transcript keeps
  both.
- **A message that arrives exactly as a turn ends** may start a new turn with no connection. The next message adopts
  it; until then it is not shown.
- **The first turn after this deploy replaces each session's sandbox container** (a new image). The conversation
  continues from its transcript.
- **The sandbox's socket is reachable by the model.** Through it the model can do only what it already can: it holds
  the turn tokens, and the speaker is pinned.
- `orchestrator/chat.sh` stays in the tree only because the Java tree (not deployed) and its tests read it. Nothing runs
  it.
