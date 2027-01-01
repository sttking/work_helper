# 7dji64. Context management is on the rail — 내 컨텍스트 관리 for everyone, 공용 컨텍스트 관리 for admins — Decision Record

> ⚠️ **Partially superseded by ADR [ladkbz](ladkbz-a-registered-mcp-server-is-always-a-persons-own.md)** (2026-12-07) — the shared layer's growth into "other MCP": 공용 컨텍스트 관리 holds no registered MCP server (it keeps the shared memory, the shared skills, the app prompts and the quvi UI 점검 registrations); a person's own MCP are on 내 컨텍스트 관리.

> Partly superseded 2026-10-02: (4) — the icon is a notebook; a stack of layers is not used. The rest stands.
> Date: 2026-10-02
> Affects: `../spec/ui_ux.md` (context management, quvi 연결) · `../spec/ui_glossary.md` (screen names, quvi 연결) · `../spec/web_auth.md` (the shared screen) · `../spec/quvi_link.md` (§5 the screens) · `server/src/console/{frame,island-pages}.ts` · `server/resources/templates/console/icons.html` · `web/src/home/More.tsx` · `web/src/context/Context.tsx` · issue #1024 (step 1)

## 0. Summary / TL;DR

What a conversation carries is memory, MCP and skills, in two layers: shared (an admin registers) and personal (the
person registers) (#1024, in chat 2026-10-02). The two screens that hold them now say so and sit on the rail:
**내 컨텍스트 관리** (`/context`, formerly 컨텍스트 관리 under 더보기) for everyone, and **공용 컨텍스트 관리**
(`/admin/gateway/quvi-link`, formerly quvi 연결) for admins. Addresses and contents are unchanged.

## 1. Context

- `/context` was a 더보기 row (ADR rwa2s8), though it is where the new conversation's default and a person's own memory
  and quvi live — things picked at the start of every conversation.
- The admin screen was named after one kind of thing (quvi links) while it also held the shared memory, and the
  shared layer is to grow skills and other MCP (#1024).

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) Where 내 컨텍스트 관리 goes | The rail's work group, first; on the phone a 더보기 row as before | decided 2026-10-02 (the rail) / arbitrary (first in the group) | "더보기에 있지 않고 사이드바로 와야 하고". First, as the screen the chat starts from |
| (2) The names | 내 컨텍스트 관리 · 공용 컨텍스트 관리 | decided 2026-10-02 | Their words |
| (3) The admin screen's address | Kept (`/admin/gateway/quvi-link`) | arbitrary | Renaming is presentation; moving the address breaks bookmarks for no gain in this step |
| (4) The rail icon | A stack of layers, new | arbitrary | No existing icon meant "what is carried" |

## 3. Alternatives

- **Keep 컨텍스트 관리 in 더보기** — the complaint itself.
- **One screen with an admin section** — the shared layer is an admin's board; mixing it into everyone's screen makes
  the hidden-row rule (web_auth I10) carry more than presentation.

## 4. Consequences

- The admin screen's name says more than it holds until #1024's later steps add shared skills and other MCP.
- The address `/admin/gateway/quvi-link` no longer matches its name.
