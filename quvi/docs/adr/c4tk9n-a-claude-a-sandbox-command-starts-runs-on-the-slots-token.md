# c4tk9n. A `claude` that a sandbox command starts runs on the slot's token — Decision Record

> Date: 2026-12-11
> Affects: `../spec/claude_agent_harness.md` (I18) · `sandbox/claude-shim/claude` · `sandbox/Dockerfile` · `.github/workflows/ci.yml`
> Builds on [t8yk3w](t8yk3w-a-slot-can-run-on-a-long-lived-token-issued-on-the-claude-page.md) and [wq5t8h](wq5t8h-a-slots-long-lived-token-is-its-default-checked-when-issued-and-taken-off-when-refused.md).

## 0. Summary / TL;DR

The sandbox now has its own `claude` on PATH, in front of the host launcher. When the slot has a long-lived token, this
`claude` hands it over as `CLAUDE_CODE_OAUTH_TOKEN` before it runs the real CLI. As a result, a `claude` that a command
starts — a script's `claude -p`, or a Claude SDK that finds `claude` on PATH — runs on the same credential as the
conversation, not on the slot's login file.

## 1. Context

A slot's long-lived token is its default credential (wq5t8h). The session daemon hands the token to the conversation's
CLI. A slot that runs on its token is not signed in again, so its login file lapses within 28 days of the last sign-in.

On 2026-12-11 at 01:00 KST, knowledge-storage's nightly `daily_check.sh` started agents through a Claude SDK runner.
That runner read the slot's login file, which had lapsed around 12-05. It failed with `OAuth session expired and could not
be refreshed` (knowledge-storage #79). The conversation itself and its subagents ran normally on the token.

Measured on 2026-12-11 with CLI 2.1.332:

- The CLI keeps `CLAUDE_CODE_OAUTH_TOKEN` out of the env of every command it runs. A token given to the CLI's own process
  reaches Bash as 0.
- The same holds for a token put into its settings `env`. Another variable in that same settings `env` does reach Bash.

So no env the app controls can carry the token to a command under that name.

## 2. Decision

| Decision | Value | Basis |
|---|---|---|
| (1) Where | A `claude` script at `/opt/claude-shim`, first on the image's PATH. It reads `$CLAUDE_CONFIG_DIR/.long-lived-token.json`, exports its token, and execs the host launcher | The token file is already readable by the sandbox user. The script hands it over only the way the daemon does, so nothing new is exposed |
| (2) What wins | A token the caller already set. A slot with no token, or an unreadable file, runs on its login as before | The same order as the daemon (t8yk3w) |
| (3) Not covered | A runner that starts its own bundled CLI by path rather than `claude` on PATH | Such a runner must take the token itself. The knowledge-storage nightly no longer starts one (its #80 moved the work into the conversation) |

## 3. Alternatives

- **Put the token in the turn's env or settings env.** Measured not to reach commands (§1).
- **Keep the login file fresh.** A slot on its token is deliberately not signed in again (wq5t8h). Refreshing does not move
  the login's 28-day expiry (t8yk3w §1).
