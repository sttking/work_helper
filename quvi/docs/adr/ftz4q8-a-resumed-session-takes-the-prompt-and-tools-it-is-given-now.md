# ftz4q8. A resumed session takes the system prompt and tools it is given now — Decision Record

> ⚠️ **Partially superseded by ADR [hg9g10](hg9g10-taking-the-frozen-lines-out-keeps-the-transcripts-chain-whole.md)** (2026-11-04) — §2.1's "Other lines are kept as they are": an entry that named a taken-out line as its parent is now pointed at that line's own parent, so the conversation's chain stays whole. Taking the records out before every resume, the reopen on a changed tool list (§2.2) and the rest stand.

> Date: 2026-10-07
> Affects: `../spec/claude_agent_harness.md` (§5, the agent session) · `sandbox/agent-session/frozen-tools.mjs` · `sandbox/agent-session/session-core.mjs` · `sandbox/agent-session/daemon.mjs` · ADR [qp0154](qp0154-the-conversation-is-a-live-session-in-the-sandbox.md)

## 0. Summary / TL;DR

The CLI writes the system prompt and the tools it sent into the session's transcript and sends that record for the
rest of the session, through a reconnect and through a `resume` in a new process. A conversation therefore kept a quvi
server's old tools after quvi was redeployed (#1158), and kept its first system prompt although the session reopened
whenever the prompt changed.

Now the session takes those records out of the transcript before every resume, and reopens between turns when an HTTP
MCP server's tool list differs from the one the open session took.

## 1. Context

- **What happened (2026-10-07, #1158).** quvi was redeployed with new `EditTable`·`EditColumn` arguments. quvi served
  the new definitions and its log showed a new MCP session for every turn of the conversation, but the conversation
  kept the old schema through every later turn. A new conversation got the new one.
- **Measured (2026-10-07, SDK 0.3.284 / CLI 2.1.284, a local MCP server and a local stand-in for the Messages API).**
  After the server's tools changed, the tools in the request stayed the first ones after each of: `setMcpServers`
  with another token, `reconnectMcpServer`, `setMcpServers({})` and the server again, the model calling
  `RefreshMcpTools` (`CLAUDE_CODE_ENABLE_REFRESH_MCP_TOOLS`, which answered `refreshed`, nothing added or removed),
  closing and `resume` in a new process, and `resume` with `forkSession`. Tool search on or off made no difference. A
  new session got the new tools.
- **Where they are kept.** The transcript holds `attachment` lines of type `prompt_snapshot` (the system prompt and
  tools sent) and `deferred_tools_record` (the deferred tools' schemas). With both taken out, a `resume` sent the new
  tools and the conversation so far, and kept them on the next resume.
- **The system prompt too.** A session opened with one appended prompt and resumed with another sent the first. With
  the two kinds of lines taken out it sent the second. So the reopen on a changed prompt (ADR qp0154) did not bring the
  new prompt to the model.

## 2. Decision

1. **Every resume takes the records out first.** When the session opens as `resume` it removes the `prompt_snapshot`
   and `deferred_tools_record` lines of its transcript (`<CLAUDE_CONFIG_DIR>/projects/*/<session>.jsonl`). Other lines
   are kept as they are. A new session has nothing to remove.
2. **A changed tool list reopens the session between turns.** At each request that would start a turn, with no turn
   and no background work, the session reads each HTTP server's `tools/list` itself (initialize, `tools/list` with
   every page, end of the MCP session) and hashes it. When a server read both when the session opened and now has
   another hash, the session closes and resumes, as for a changed prompt. A server that cannot be read within 3 s, or
   that was not there when the session opened, is not a change. The 3 s is the same wait as the turn's MCP status
   (arbitrary). The trigger — only when the tools changed — was decided 2026-10-07 (in the #1158
   conversation).

## 3. Alternatives

- **Reconnect or refresh the server in the live session.** Measured not to change the tools (§1).
- **Reopen with the records taken out every turn.** Simple, but every turn would pay a CLI start and every server's
  connect. Not chosen.
- **A person asks for the refresh** (a command or a button). It leaves the person to know a server was redeployed, and
  needs screen work. Not chosen.
- **A new claude session for the conversation.** The model would lose the conversation.

## 4. Consequences

- It depends on the transcript's line types, an internal format of the CLI. The SDK, and the CLI with it, is pinned by
  the lockfile (ADR qp0067); a version that renames or moves those records brings back the old behaviour, silently. The
  measurement is in §1 to repeat on an upgrade.
- Each turn that starts with no turn running reads every HTTP server's tool list once more through the relays — one
  more MCP session per server on the server's side (quvi logs one per surface).
- A reopen ends the CLI process; background work holds it off (ADR qp0182), and the next request checks again.
