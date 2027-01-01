# m7tq2d. Picking is where a conversation starts; 내 컨텍스트 관리 makes what a conversation can carry — Decision Record

> Partly superseded 2026-10-06 by [s1z9fy](s1z9fy-the-presets-are-one-card-with-a-saved-or-changed-state.md): §2 (3) — renaming, ★ and removal are the active preset tab's ⋯ menu, not a 관리 list under the chips. (2) and the rest stand.
> Date: 2026-10-02
> Affects: partly supersedes [k3p8vw](k3p8vw-a-new-conversation-starts-from-a-named-preset.md) (7) and [pvj837](pvj837-context-management-edits-the-new-conversations-default.md) (2), (4) · `../spec/console_chat.md` (I45) · `web/src/chat/setup.tsx`·`App.tsx`·`api.ts`·`chat.css` · `web/src/context/Context.tsx`·`Context.css` · `web/src/home/More.tsx`

## 0. Summary / TL;DR

[새 대화] and 내 컨텍스트 관리 both edited what a new conversation carries: the pickers and "프리셋으로 저장" on one,
the presets' switch sheets and the quvi accounts on the other ([k3p8vw](k3p8vw-a-new-conversation-starts-from-a-named-preset.md) (7)).
The roles are now split. **[새 대화] and the setup sheet pick** — what a conversation carries, and the presets that save
it, including renaming a preset, making it ★ and removing it (관리, beside the chips). **내 컨텍스트 관리 makes and keeps
what can be carried** — the memory documents, auto memory's files, my skills, my MCP servers and my quvis — and picks
none of it.

## 1. Context

- 2026-10-02, in chat: the two screens' roles overlap, and that is why 내 컨텍스트 관리 holds too much. After k3p8vw it
  had eight sections; three of them (the presets, the quvi accounts, and registering a quvi) repeated what [새 대화]
  already does.
- A preset still needs a place to be renamed, made ★ and removed; asked where, [새 대화]'s side was chosen.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) The split | **Picking** (what a conversation carries, presets) is [새 대화] and the setup sheet; **making** (the things picked) is 내 컨텍스트 관리 | decided 2026-10-02 | "역할이 겹치지? 그래서 '내 컨텍스트 관리'의 내용이 너무 많은 거고" |
| (2) Where a preset is renamed, made ★, removed | **[새 대화] and the setup sheet**, behind 관리 at the end of the chip row | decided 2026-10-02 | Asked with "a thin list on 내 컨텍스트 관리" and "leave k3p8vw as it is" as the alternatives |
| (3) How 관리 opens | **In place, under the chips** — a row per preset: its name typed over, ★, 지우기 | arbitrary | The setup sheet is a sheet already; a sheet over it would stack |
| (4) quvi | **내 컨텍스트 관리 keeps 내 quvi** (my own quvis, removable, and registering one); **account ids are entered only where a quvi is picked** | follows from (1) | Registering is making; the account a conversation goes in as is part of picking |
| (5) The memory for conversations without a setup | **Unchanged**, on 내 컨텍스트 관리 | arbitrary | Not a new conversation's pick (main and PR threads); left for its own change |

## 3. Alternatives

- **A thin preset list on 내 컨텍스트 관리** (name, ★, remove; no switches). Two places would still list the presets.
- **Keeping k3p8vw (7).** The overlap pointed at stays.

## 4. Consequences

- **A preset's content is changed by loading it, changing the pickers and saving under its name** (asked before it
  replaces). There is no screen that edits a preset without opening [새 대화] or a conversation's setup.
- **The server is unchanged**: the preset endpoints are the same, and `/webchat/setup-default` stays for a page left open.
