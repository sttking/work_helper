# k3p8vw. A new conversation starts from a named preset — several saved setups, one of them the default — Decision Record

> Partly superseded 2026-10-06 by [s1z9fy](s1z9fy-the-presets-are-one-card-with-a-saved-or-changed-state.md): §2 (6) — the presets are one card, a tab per preset over a status line that says saved or 수정됨, not chips with a separate save link. The rest stands.
> Partly superseded 2026-10-02 by [m7tq2d](m7tq2d-picking-is-where-a-conversation-starts-context-management-makes-what-it-carries.md): §2 (7) — presets are renamed, made ★ and removed on [새 대화] and the setup sheet; 내 컨텍스트 관리 lists no presets and enters no quvi account. The rest stands.
> Date: 2026-10-02
> Affects: partly supersedes [qp0162](qp0162-a-conversation-picks-what-it-works-with.md) (6) and [rwa2s8](rwa2s8-context-management-is-at-context-and-draws-its-default-as-console-rows.md) (1) · `../spec/console_chat.md` (I45) · `contracts/src/chat.ts` (`ChatPreset`) · `server/src/db/schema/user_context.ts` (`setup_presets`) · `server/drizzle/0038_setup_presets.sql` · `server/src/modules/webchat/ChatSetupService.ts` · `server/src/controllers/web-chat.controller.ts` · `web/src/chat/setup.tsx`·`App.tsx`·`chat.css` · `web/src/context/Context.tsx`·`Context.css`

## 0. Summary / TL;DR

A person had one saved default ([qp0162](qp0162-a-conversation-picks-what-it-works-with.md) (6)) and changed the pickers by
hand whenever a conversation needed another combination. Now they save **presets**: a setup under a name, as many as
they like, and **one of them is the default (★)** — the one a new conversation starts from, as a game lets one loadout
be the default. [새 대화] and the conversation's setup sheet show the presets as chips, ★ first and then the most
recently used, with a search by name; a chip fills the pickers. "기본값으로 저장" became "프리셋으로 저장", which asks
before it replaces a preset of the same name. 컨텍스트 관리 lists the presets as rows; a row's sheet holds the switches
that were on the page.

## 1. Context

- 2026-10-02, in chat: the combination of settings changes with the situation, so a single default meant re-picking
  most times.
- The default is one jsonb column (`user_context.setup_default`), read by the panel and by a conversation a notice opens
  (`NoticeConversationService`). During a deploy switch the old slot keeps serving on the migrated schema
  (`../spec/deploy_runtime.md` I12), so it reads and writes `setup_default` alone.
- 컨텍스트 관리 drew the default as switch rows that save at once ([rwa2s8](rwa2s8-context-management-is-at-context-and-draws-its-default-as-console-rows.md)).
  With several presets the page has to say which one a switch changes.

## 2. Decision

| Decision | Value | Evidence grade | Grounds |
|---|---|---|---|
| (1) Shape | **Named presets, one of them the default (★)** | decided 2026-10-02 | "게임에서 프리셋 … 어떤 프리셋을 기본으로 설정할 수 있잖아. 그런 거지" |
| (2) Names | **Every preset has one, unique per person**; presets are found by name | decided 2026-10-02 for names and the search; arbitrary for uniqueness (exact, after trimming) | "프리셋 많아지면 이름으로 찾아야" — a name that two presets share finds neither |
| (3) How many | **No limit** | decided 2026-10-02 | Asked with 20 and 10 as the alternatives; the search finds them |
| (4) Order after ★ | **Most recently used**, then the order they were saved | decided 2026-10-02 | Asked with name order and saved order as the alternatives |
| (5) What "used" is | **A conversation's setup was applied and equals the preset** (as the panel draws it) — the first message of a new conversation, or 적용 in the setup sheet | arbitrary | The server sees the setup, not the chip; a pick edited back into a preset is that preset |
| (6) Where presets are chosen | **Chips above the pickers** on [새 대화] and in the setup sheet; a search box once there are two or more | decided 2026-10-02 for chips; arbitrary for when the search shows | The console's one-line chip row (`/deploy`'s 보기) scrolls sideways, so no count is picked for it |
| (7) 컨텍스트 관리 | **A row per preset; its sheet holds the switches** (MCP, skills, memory, auto memory — still saving at once), its name, ★ and removal. quvi accounts and a quvi of one's own keep a section of their own | decided 2026-10-02 | Asked with "switches for ★ only, a list of the rest below" as the alternative |
| (8) The first preset | **Becomes ★** | arbitrary | There is always a default once anything is saved, as before |
| (9) Removing ★ | **Only when it is the last preset** (a new conversation then starts empty); otherwise another is made ★ first | arbitrary | Which preset takes over stays the person's choice |
| (10) Storage | **`user_context.setup_presets`** (jsonb, nullable) beside `setup_default`, which keeps ★'s setup and stays its source; a default saved before presets reads as a preset named **기본** | arbitrary | Expand-only (`deploy_runtime.md` I12): the old slot and the notice conversation keep reading `setup_default`, and a ★ the old slot changes during a switch is not lost |

## 3. Alternatives

- **A preset menu on the [새 대화] button.** One more control before the pickers, which already stand where the
  conversation starts; the chips are on the same screen.
- **A preset table.** One jsonb list per person is read and written whole, as the default was; nothing queries a preset
  on its own.
- **Remembering which preset a conversation came from.** The status line shows what a conversation picked, and a pick
  changes after it starts; a name there would be stale.

## 4. Consequences

- **`/webchat/setup-default` stays** and saves ★'s setup (making a preset named 기본 when there is none), for a page
  left open from before; the screens no longer call it.
- **A preset whose quvi link, memory or skill is gone** is drawn without it ([141iy6](141iy6-a-saved-setup-is-drawn-without-what-can-no-longer-be-picked.md)),
  so a chip can show as unmarked against a pick it filled until the preset is saved again.
- **Recency is per preset, not per screen.** Applying a setup that matches a preset in any conversation moves it forward.
