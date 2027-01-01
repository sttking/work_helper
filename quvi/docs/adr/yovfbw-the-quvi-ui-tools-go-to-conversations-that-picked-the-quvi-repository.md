# yovfbw. The quvi UI tools go to conversations that picked the quvi repository — Decision Record

> Date: 2026-12-07
> Affects: `../spec/quvi_link.md` (I37, §6) · `../spec/ui_browser.md` (I8) · `server/src/modules/quvi/QuviUiSessionTurnService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts`

## 0. Summary / TL;DR

The quvi UI tools — `quvi_ui_session`, `quvi_ui_accounts` and the `ui-browser` tools — attach to a conversation whose setup
picked the quvi repository (`daquv-core/quvi`), or that has no setup, while a quvi UI 점검 registration has a UI check key.
A conversation whose setup did not pick the quvi repository does not carry them.

## 1. Context

- ADR [6z758r](6z758r-anyones-agent-takes-a-quvi-browser-session-as-any-account-with-a-key-only-the-app-holds.md) §2 (4) put
  the tool on every turn of every person while a quvi link they may see has a key — set up or not, triggered conversations
  included — so every conversation carried a browser tool that signs in as any quvi account, whatever it worked on.
- The tool is for trying quvi's screens, which is work on the quvi repository. A conversation that picks it already says so;
  a registration says nothing about what the conversation is for.

## 2. Decision

| # | Decision | Value | Evidence | Basis |
|---|---|---|---|---|
| 1 | Where the quvi UI tools attach | A conversation whose setup picked the quvi repository, or has no setup — as every tool the setup picks (`ChatSetups.picksRepo`) | decided 2026-12-07 ("give the tool wherever the quvi repository is connected") | the tool belongs with the work it is for |
| 2 | The other conditions | Unchanged: a quvi UI 점검 registration has a UI check key (what was a shared quvi link before [a1sr86](a1sr86-a-quvis-mcp-is-registered-like-any-other-mcp.md)); anyone may use it, any account the door lets in (6z758r §2 (4), rjvhrm) | decided 2026-11-27 | no change to who may |
| 3 | The key, the door and the cookies | Unchanged | 6z758r §2 (1)–(3) | |

## 3. Alternatives

- **Keep it on every turn of every person.** A browser that signs in as any account was in conversations about anything.
  Not taken.
- **A pick of its own in the setup, as docmill or Flow have.** Another thing to find and tick for a tool that has one
  purpose; the repository the person already picked says the same. Not taken.

## 4. Consequences

- A conversation about another repository no longer carries the tools. A triggered conversation whose setup does not pick
  the quvi repository loses them too: a trigger that needs a quvi screen picks the quvi repository.
- A conversation with no setup carries them as before.
