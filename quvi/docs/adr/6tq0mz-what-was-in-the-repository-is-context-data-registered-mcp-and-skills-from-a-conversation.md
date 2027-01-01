# 6tq0mz. What was in the repository is context data; any MCP can be registered, keyed ones through the relay; a conversation's skill is saved from under its answer — Decision Record

> ⚠️ **Partially superseded by ADR [ladkbz](ladkbz-a-registered-mcp-server-is-always-a-persons-own.md)** (2026-12-07) — §0's "An admin registers shared MCP servers, a person their own" and §2 (7), "one namespace across shared and personal": a registered MCP server is always a person's own; the admin registers, edits and lists none, and a name is unique per person (the app's own names stay reserved). The shared skills and memory, and keyed servers reached through the relay, stand.

> Date: 2026-10-02
> Affects: `../spec/skill_store.md` · `../spec/mcp_server.md` (new) · `../spec/quvi_link.md` (memory) · `../spec/console_chat.md` (I45) · `orchestrator/CLAUDE.md` · `orchestrator/skills/` (removed) · `server/drizzle/0034_seed_shared_skills_and_common_memory.sql` · `server/drizzle/0035_mcp_server.sql` · `server/drizzle/0036_skill_draft.sql` · `server/src/modules/mcp/` · `server/src/controllers/{mcp-relay,context,quvi-link-console,web-chat}.controller` · `server/src/modules/command/{SkillStoreService,SkillCatalog}` · `server/src/modules/orchestrator/OrchestratorTurnService` · `web/src/mcp/` · `web/src/chat/{composer,App}.tsx` · issue #1024 (steps 3 and 4, and saving from a conversation)

## 0. Summary / TL;DR

The rest of #1024 in one change (in chat, 2026-10-02: "남은 건 한번에"):

- **Out of the repository.** The app's skills (`my-work`, `spec`) became shared skills, and the general rules of `orchestrator/CLAUDE.md` (how to answer, the quvi tool rules) became the shared memory **`common`**, carried first in **every** turn. What stays in `orchestrator/CLAUDE.md` is what the app's code must agree with (the working directory's files, the relays, the chips).
- **Any MCP.** An admin registers shared MCP servers, a person their own: name, address, and optionally one header key. **A keyed server is reached through the app's relay; a keyless one the sandbox calls itself.**
- **Skills from a conversation.** A skill claude writes or changes in the sandbox is offered under the answer; it is saved only when the person presses [내 스킬로 저장] (or, an admin, [공용으로 저장]).

## 1. Context

- #1024 settled that context is memory, MCP and skills, kept as data in two layers; steps 1 and 2 moved the screens and the skill store.
- The quvi relay already forwards a sandbox's MCP calls with a turn token and adds the credential on the host; the GitHub relay does the same for git.
- References, read 2026-10-02: Anthropic keeps credentials out of Claude Code's sandbox and has a proxy add them to scoped calls ("sensitive credentials … are never inside the sandbox"); FastMCP's guide for sandboxed agents: "give the sandbox capabilities, not credentials"; Codex removes secrets from the environment while the agent runs. A model declining to read a key is not a control — the sandbox's claude can read its own MCP config.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) The app's skills | Moved to shared skills (a data migration, revision 1); the repository's copies removed | decided 2026-10-02 | "리포 안에 들어있는 컨텍스트는 … 관리 가능해야해" |
| (2) `orchestrator/CLAUDE.md` | Split: what the code must agree with stays; the general rules become a shared memory | decided 2026-10-02 | Context is memory, MCP and skills — the file is a memory |
| (3) That memory | **Carried first in every turn**, with or without a setup; not a pick | decided 2026-10-02 | Offered with "on by default, can be turned off" |
| (4) Its key | `common` | arbitrary | Passes the doc key rule, so the existing editor, history and revert serve it unchanged |
| (5) MCP authentication | None, or one header key | decided 2026-10-02 | Offered with "a key per person" |
| (6) How a server is reached | **Keyed: through the app's relay** (the key stays on the host); keyless: the sandbox directly | decided 2026-10-02, after the references in §1 | First chosen "sandbox directly", then changed: "'키가 있는 건' relay를 거치게 하자" |
| (7) MCP names | One namespace across shared and personal, never the app's own server names | arbitrary | The quvi links' rule; a name is a server in the turn's config |
| (8) The key in the admin audit | Sent as `apiKey`, a parameter the audit already masks | arbitrary | The masked list is held to the Java's |
| (9) Saving a conversation's skill | **Under the answer**, only when pressed; never automatically | decided 2026-10-02 | Offered with "a drafts list on 내 컨텍스트 관리". A document read in the conversation could steer claude into changing a skill |
| (10) What is offered | Every top-level directory of the sandbox's skills directory that is new or changed by the turn; one that breaks a skill's rules is shown with the reason | arbitrary | The directory is laid fresh at the turn's start, so a difference is the turn's |
| (11) Where a draft is kept | A table, until saved | arbitrary | The next turn rewrites the directory and the sandbox may be gone by the press |
| (12) Which turns offer drafts | The person's own turns; not a turn the session starts by itself, nor one handed over at a deploy | arbitrary | Kept to the common path |

## 3. Alternatives

- **The sandbox calls every MCP itself, key included** — what most single-user clients do; rejected for keyed servers (§1).
- **A relay for every server** — buys nothing for a keyless one.
- **The general rules stay in `orchestrator/CLAUDE.md`** — they would keep needing a deploy.

## 4. Consequences

- **Anyone can make the host call any address that answers MCP.** A keyed personal server is called from the host, so it reaches what the host reaches — as a personal quvi already does. A keyless one is called from the sandbox, which cannot reach internal addresses.
- The shared `common` takes room in the memory budget of every turn (one argument, 128KB); a setup's picks are measured with it.
- A skill offered under an answer can be saved after the conversation moved on; it is the tree as that turn left it.
- A deploy no longer changes skills or the general rules; a change to them is an edit on a screen.
