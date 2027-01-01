# qp0051. The conversation sandbox shares the slot's login and nothing else of it — the session's Claude state is its own — Decision Record

> Partly superseded 2026-10-13 by [t8yk3w](t8yk3w-a-slot-can-run-on-a-long-lived-token-issued-on-the-claude-page.md): §3's first rejected alternative — a slot may now run on a long-lived token handed to the CLI as `CLAUDE_CODE_OAUTH_TOKEN`, read from the slot's own directory when the session opens, because the login lapses every 28 days. The slot stays mounted as decided here; the per-session config directory is still not taken.

> Date: 2026-09-28
> Affects: [qp0048](qp0048-a-sandbox-per-session.md) (its "still open": the slot's session files) · [qp0003](qp0003-claude-account-slots.md) decision 6 (one slot per sandbox — it stands) · `../spec/claude_agent_harness.md`(I18 · I19 · §5 `chat.sh`) · `service/orchestrator/OrchestratorSandboxService`·`OrchestratorTurnService`

## 0. Summary / TL;DR

The conversation sandbox still mounts its assigned Claude slot, because that is how the login is shared: several people
use one account, and the token refresh has to reach everyone. It now mounts **only the login's part of it**:

- Claude's own state directories (`projects/`, `sessions/`, `skills/`, …) come from the session's volume, mounted over
  the slot's.
- The files and directories Claude loads into every session (`settings.json`, `CLAUDE.md`, `agents/`, `commands/`, …)
  are mounted read-only.

One session can no longer read another's transcripts, and it can no longer plant something that Claude loads into
another session.

## 1. Context

- **The slot directory is more than a login.** `CLAUDE_CONFIG_DIR` is also where Claude writes every session's
  transcript (`projects/<cwd>/<id>.jsonl`), and where it loads user-level skills, settings, memory (`CLAUDE.md`), agents
  and commands from. Measured 2026-09-28 on the `kjw` slot: 316 project directories, among them the conversation
  transcripts of 11 people.
- **Every sandbox on a slot had all of it, read-write.** Resuming someone else's session was never possible (the app
  picks the session id). But Claude in any sandbox runs Bash and Read without a permission check, so a person could ask
  their own conversation to read another's transcript. Writing was worse: a skill, `settings.json` (hooks, env such as
  `ANTHROPIC_BASE_URL`) or `CLAUDE.md` put at the slot's top would be loaded into every other session on it.
- **The login cannot be split out as one file.** Claude opens `.credentials.json` with `O_NOFOLLOW` (it refuses a
  symlink, from the 2.1.283 binary), and replaces it on refresh (a new inode each time: its birth time equals its
  mtime). So a symlink is refused, and a bind-mounted file breaks the refresh. The refresh also coordinates through
  `.oauth_refresh.lock` beside it. The login has to stay in the slot directory, shared.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What is shared | The slot directory stays mounted read-write, for `.credentials.json` and its refresh lock at the top | measured (the credentials store's `O_NOFOLLOW`; refresh replaces the file) | The login is the one thing sharing a slot is for |
| (2) The session's own | Over the slot, from the session volume's `claude/<dir>`: `projects`, `sessions`, `session-env`, `shell-snapshots`, `plans`, `backups`, `todos`, `file-history`, `skills`, `state`, `cache`, `debug`. The volume's `work/` is the working directory (volume layout 2). A container of another layout is removed with its volume | decided 2026-09-28; the list is measured (what the slots hold) plus Claude's known state directories | A transcript belongs to its session and goes with it (qp0048) |
| (3) Read-only load points | `settings.json`, `settings.local.json`, `CLAUDE.md`, `agents/`, `commands/`, `output-styles/`, `plugins/`, `hooks/`, `rules/` at the slot's top, each mounted read-only onto itself. An absent one is created empty first (`{}` for the JSON files) | decided 2026-09-28 | What Claude loads into every session must not be writable by one of them |
| (4) The orchestrator skills | Put into the session's own `skills/` every turn, instead of synced into the slot's | follows from (2) | |
| (5) Sessions begun before | A session's transcript still in the slot is copied into its sandbox on its next turn and then removed from the slot | decided 2026-09-28 | The conversation continues, and the copy that others could read goes |

Measured before the change, on the prod host, with the real image, runtime, network and a real slot:

- Claude answered with the shared login.
- The new session's transcript was in the sandbox only; the slot's 255 project directories were unchanged.
- The sandbox saw only its own project directory.
- The read-only load points refused a write and a rename.
- A rename at the slot's top — the refresh path — still worked.
- Laying out the volume costs 0.37 s at creation.

## 3. Alternatives

- **The login as a token in env** (`CLAUDE_CODE_OAUTH_TOKEN`, a long-lived token from `claude setup-token`), and a
  config directory wholly per session. It needs a person to mint a token per account, and it replaces a login that
  works. Rejected as unnecessary once (1)–(3) keep everything but the login out.
- **Copy the credentials in and back per turn.** Two sessions refreshing the same account in parallel would race
  outside Claude's own refresh lock. The loser fails its turn and marks a healthy slot as expired.
- **Overlay the state directories only**, without read-only load points. It leaves the slot's top writable for
  `settings.json` and `CLAUDE.md`, which Claude loads into every session.

## 4. Consequences

- **Gained:** a conversation's transcript, plans and skills live and die with its session. No session can plant what
  Claude loads into another.
- **A list, not a boundary:** (2) and (3) name directories. If a later Claude version adds another state directory or
  load point at the config top, it is shared again until it is added here. Revisit on a Claude upgrade.
- **Still shared, read-write:** `.claude.json` at the slot's top holds Claude's global config — project paths, flags and
  user-scope MCP servers; turns run with `--strict-mcp-config`, so those servers are not attached. It is a file, so it
  cannot be overlaid.
- **Not this decision:** the PR sandbox mounts the slot the old way (#612).
- **Left in the slots:** transcripts of conversation sessions that never have another turn. They are deleted from the
  slots by the operator.
