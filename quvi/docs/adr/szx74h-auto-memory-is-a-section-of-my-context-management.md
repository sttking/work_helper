# szx74h. 자동 메모리 is a section of 내 컨텍스트 관리 — `/memory` lands there, 더보기 loses its row — Decision Record

> Date: 2026-10-02
> Affects: `../spec/console_chat.md` (I45a) · ADR [qp0178](qp0178-a-persons-memory-outlives-the-conversation.md) (2) · `web/src/memory/Memory.tsx` · `web/src/context/Context.tsx` · `web/src/home/More.tsx` · `web/src/chat/setup.tsx` · `server/src/controllers/memory.controller.ts` · `server/src/console/island-pages.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · issue #1024 (남은 것)

## 0. Summary / TL;DR

자동 메모리's files — what Claude keeps about a person across conversations (ADR qp0178) — are read, edited, added and
deleted in a section of **내 컨텍스트 관리** (`/context#memory`), not on a screen of their own under 더보기. The old
address `/memory` redirects there, and 더보기 no longer has a 자동 메모리 row.

## 1. Context

- #1024 gathered what a conversation carries — memory, MCP, skills — onto 내 컨텍스트 관리 (ADR 7dji64, 6tq0mz). Its
  "남은 것" named the place of 자동 메모리's screen as open; the PR that closed #1024 did not take it up, so the screen
  stayed a 더보기 row while its on/off switch was already on 내 컨텍스트 관리, one link away.
- The screen was a self-contained component reading its own endpoints, as the skills and MCP sections already
  embedded in `/context` are.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) Where the files are edited | A section of 내 컨텍스트 관리 | decided 2026-10-02 | Everything a conversation carries in one place (#1024) |
| (2) The old address `/memory` | Redirects to `/context#memory`; the data endpoints (`/memory/data`, `save`, `delete`) are unchanged | decided 2026-10-02 | Old links and bookmarks keep working |
| (3) 더보기's 자동 메모리 row | Removed (phone and PC) | decided 2026-10-02 | 내 컨텍스트 관리 is already a 더보기 row on the phone and a rail row on the PC |
| (4) The section's place and name | After 내 메모리, named 자동 메모리 파일; the switch row's link jumps to it (`#memory`) | arbitrary | Next to the other memory; "파일" keeps it apart from the switch section named 자동 메모리 |
| (5) The jump on arrival | The section scrolls itself into view once its files are drawn, when the address carries `#memory` | arbitrary | The section draws after its own read, so the browser's jump to the hash has already passed |

## 3. Alternatives

- **Keep the 더보기 row, pointing at `/context#memory`** — one tap on the phone, but two rows reach one screen.
- **Drop `/memory` outright** — old links (the chat setup panel, notices, bookmarks) would answer 404.

## 4. Consequences

- 내 컨텍스트 관리 grows longer; reaching the files from elsewhere depends on the `#memory` jump.
- The conversation's system prompt names the new place, so Claude points a person to 내 컨텍스트 관리, not 더보기.
