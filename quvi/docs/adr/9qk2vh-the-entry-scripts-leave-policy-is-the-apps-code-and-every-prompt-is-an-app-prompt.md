# 9qk2vh. The entry scripts leave — their policy is the app's code, and every prompt claude is handed is an app prompt edited on 공용 컨텍스트 관리 — Decision Record

> Partly superseded 2026-10-06 by [c8j8ua](c8j8ua-docmill-is-an-mcp-server-a-conversation-picks.md): docmill's calls and their app prompts — docmill calls no claude of its own; its procedures are shared skills. The rest stands.

> Partly superseded 2026-10-13 by [3kq8xw](3kq8xw-app-prompts-are-files-in-this-repository-and-a-save-is-a-commit.md): (2) and (6) — the texts are files in this repository (`prompts/<key>.md`), read from GitHub, and a save is a commit; the table and its revisions are gone. The rest stands.

> Partly superseded 2026-11-10 by [pj4w8c](pj4w8c-an-app-prompt-is-a-jobs-system-or-user-and-holds-only-what-the-model-cannot-know-and-the-code-depends-on.md): what an app prompt is — a job's system or user and nothing smaller, holding only what the model cannot know and what the code depends on; "every text claude is handed is an app prompt" no longer takes in the fragments and the restatements the instructions were assembled from. The rest stands.

> Date: 2026-10-04
> Affects: `../spec/app_prompt.md` (new) · `../spec/claude_agent_harness.md` · `../spec/deploy_runtime.md` (the script sync list, the script homes, I18) · `../spec/quvi_link.md` (§5 the screen) · `../spec/web_auth.md` · `../spec/docmill_integration.md` · `server/src/modules/claude/{AppPromptService,Headless,envelopes}.ts` · `server/src/modules/claude/prompts/` · `server/src/db/schema/app_prompt_revision.ts` · `server/drizzle/0044_app_prompt_revision.sql` · `server/drizzle/0045_seed_app_prompts.sql` · `server/src/bin/claude-p.ts` (`--git-guard`, `--pidfile`) · `server/src/modules/pr/{PrEditService,EditSandboxService,SandboxContainerService}.ts` · the gateway's and docmill's claude callers · `web/src/prompts/` · `scripts/install-host-assets.sh` · `pr.sh`, `gateway-review.sh`, `gateway-merge-fix.sh`, `docmill.sh`, `docmill-chat.sh`, `docmill/lib/claude-agent.sh` (deleted) · issue #956

## 0. Summary / TL;DR

The six entry scripts that were left are deleted. What they decided splits in two:

- **Policy is the app's code.** The tool envelope (what is allowed, what is denied, or the wall instead), the model and
  effort, the trees, the MCP servers, the session and the output format are stated by the caller in TypeScript and turned
  into the headless runner's flags. The runner is started by node directly, as the one-shot calls already were.
- **Every text claude is handed is an app prompt.** System prompts, and the instructions the gateway's code assembled
  around its materials, are kept as revisions in the DB and edited by admins in a new section of **공용 컨텍스트 관리**.
  A material the code sets in (a diff, a path, a list) is a `{{placeholder}}`. A save reaches the next call without a
  deploy.

The edit turn's git rule in the sandbox, which `pr.sh` enforced by being its own hook, becomes a hook inside the runner.

## 1. Context

- ADR qp0159 moved every headless call onto the Agent SDK runner and deliberately left the policy in the scripts, to change
  one layer at a time. #956 planned the next layer: port each script's policy into the server, one script per PR.
- While reading #956 on 2026-10-04, the rule #1024 had set for the conversation's context was restated
  ("컨텍스트는 … 리포 안에 두지 않는다", ADR 6tq0mz): prompts kept in shell scripts are not acceptable, and shared context
  is managed on the admin screen. #956 as written would only have moved the prompts from `.sh` into `.ts`.
- What the scripts held, read that day:
  - `pr.sh` ran one mode, `resolve`: the gateway's speaker-less edit turn (CI fix, conflict fix, backport edit, the
    preview verifier's fix) inside the workspace's edit sandbox. Its customer-variant decompile could not run there (the
    decompiler sat beside the host copy, not the workspace copy), and its two hint texts were never appended.
  - `gateway-merge-fix.sh`'s own system prompt was dead: all four callers replaced it.
  - The gateway's TypeScript held about as much prompt text as the scripts: each caller's system prompt, and the task
    instructions written around its materials.
  - Of docmill's report folders, the ones whose `generate.sh` hands a `system-prompt.md` to the agent are 1–4; the
    `system-prompt.md` of 5–7 are editing guides for people, read by no model.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) Scope | All six remaining scripts in one change | decided 2026-10-04 | Offered with "the gateway pair first" and "`pr.sh` first" |
| (2) Where the prompts are kept | **A new section of 공용 컨텍스트 관리, its own table** — not the shared memory list | decided 2026-10-04 | Offered with "as shared memories": that would have listed them among the memories a conversation picks |
| (3) What moves | **The system prompts and the task instructions** the gateway's code assembled | decided 2026-10-04 | Offered with "system prompts only" and "only what was in the scripts" |
| (4) docmill's report prompts | **Moved** (the ones a model receives) | decided 2026-10-04 | Offered with "leave for a follow-up"; the cost said then: `generate.sh` no longer runs by hand without the server |
| (5) The split | Tool policy, model, effort, MCP and sessions stay code; text is data | arbitrary | The split #1024 made for `orchestrator/CLAUDE.md` (6tq0mz (2)): what the code must agree with stays code |
| (6) A copy in code | **None** — the DB is the only copy; a key without a revision fails the call | arbitrary | Two copies diverge; the migration that adds a key seeds it, as 6tq0mz removed the repository's copies |
| (7) Placeholders | `{{name}}` (lowercase); every placeholder the code declares for a key must be in its text, no other may be | arbitrary | A text without its material would reach claude without it; an unknown one would never be filled |
| (8) Length | 30 000 characters | arbitrary | A system prompt is one argument of the runner's command line (128KB per argument), three bytes a character |
| (9) Who edits | Admins, on the shared screen; every save audited | arbitrary | The shared memory's rule |
| (10) The sandbox's git rule | A `PreToolUse` hook **inside the runner** (`--git-guard`), the same match and refusal as `pr.sh git-guard` | arbitrary | No script file is left to be the hook; an in-process hook needs no `jq` |
| (11) Cancel inside the wall | The runner leads its own session (`setsid -w`) and writes its pid (`--pidfile`); the cancel signals that group | arbitrary | What `pr.sh` did by re-running itself |
| (12) The model | The call's slot's model, stated as `--model` | arbitrary | What the scripts read from the slot's env (ADR 7sfp0w); docmill keeps its own setting |
| (13) `pr.sh`'s customer-variant decompile and its generated customer-variant output | Not ported | stated in chat (2026-10-04) | The decompile could not run in the edit sandbox and no text told the model about either output |
| (14) The gateway's effort | `high`, a setting | arbitrary | The scripts' default; their override variable was never set |

## 3. Alternatives

- **#956 as written: policy and prompts into TypeScript.** The prompts would still need a pull request and a deploy, and
  no one but a developer would see them.
- **Prompts as shared memories** — rejected in (2).
- **A copy in code as a fallback** — two sources; the screen would not be the truth.
- **Keep `pr.sh` as the sandbox's hook script** — a file the app has to place in every workspace, kept only for one
  regex.

## 4. Consequences

- A deploy no longer changes what claude is told on these calls; an admin's save does, from the next call. A save that
  breaks a prompt breaks the calls that use it until it is reverted — the history is the way back.
- A change to the code that adds or removes a placeholder needs a migration that lays a fitting revision on top.
- A revert to a revision whose placeholders no longer match the code is refused.
- Running a docmill report's `generate.sh` by hand needs the prompt passed in by its environment.
- The line ledger's decision vocabulary was one set of sentences shared by the prompts that write the ledger and the
  ones that read it. It is now written into each of those texts, so an edit to one does not reach the others.
- docmill's reports: the app renders a report's prompt into a file for that run and passes its path to the report's
  script by its environment (`DOCMILL_SYSTEM_PROMPT`, and `DOCMILL_SYSTEM_PROMPT_MANUAL` for 2); the script's claude
  branch runs the app's report agent (`QPLAY_DOCMILL_AGENT`), whose envelope is the app's. docmill's MCP server no
  longer offers the report procedures as prompts.
- The boxes keep the old script copies in the app's home until someone removes them; nothing runs them. The decompiler
  is still synced, with no caller left — its removal is for its own change.
