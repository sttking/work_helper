# pvj837. 컨텍스트 관리 edits the new conversation's default — MCP, skills, memory and auto memory in one place — Decision Record

> Partly superseded 2026-10-02 by [rwa2s8](rwa2s8-context-management-is-at-context-and-draws-its-default-as-console-rows.md): (1) "the pickers are the chat's own" and its `setup.css` — the page draws the default as console switch rows, and the pickers' styles are back inside the chat's stylesheet; the screen's address is `/context`. The rest stands.
> Partly superseded 2026-10-02 by [m7tq2d](m7tq2d-picking-is-where-a-conversation-starts-context-management-makes-what-it-carries.md): (2), (4) — 내 컨텍스트 관리 no longer edits what a new conversation carries; that is picked, and saved as presets, where a conversation starts. The rest stands.
> Date: 2026-10-01
> Affects: `../spec/console_chat.md`(I45) · `web/src/docs/Docs.tsx` · `web/src/chat/setup.tsx`·`setup.css` · `web/src/home/More.tsx`

## 0. Summary / TL;DR

컨텍스트 관리 (`/docs`) was named for everything a conversation carries (#961) but still managed only the memory
documents. It now opens with **the new conversation's default**: the same pickers as [새 대화] — repositories, MCP
(internal quvi, quvi links with their account ids, a quvi of one's own, filebox), memory, auto memory and skills — over
the person's saved default, saved with [저장]. The memory documents follow under their own heading, and auto memory gets
a row to its screen.

## 1. Context

- #961 renamed the 더보기 screen to 컨텍스트 관리 and left its restructure as "Next": 메모리 · 자동 메모리 · MCP (사내
  quvi, quvi 연결) · 스킬. No issue tracked it.
- The default a new conversation starts from (`user_context.setup_default`, [qp0162](qp0162-a-conversation-picks-what-it-works-with.md))
  could be saved only from inside a conversation — [새 대화] or the setup sheet — so the place named for context had no
  say in it.
- filebox ([vjcn49](vjcn49-filebox-reaches-a-conversation-through-the-apps-relay-when-it-is-picked.md)) is picked, not
  attached by default; a person who wants it in every conversation needs a place to say so. Its address stays deploy
  configuration — there is nothing per person to set.

## 2. Decision

1. **The pickers are the chat's own** (`SetupPanel`), with the endpoints the chat uses (`/webchat/setup-options`,
   `/webchat/setup-default`, the quvi account and registration endpoints). One component and one endpoint per act, so
   the two screens cannot disagree about what a default is. Its styles move from the chat's stylesheet to `setup.css`,
   which the component brings wherever it is drawn.
2. **The page edits the saved default only.** It does not change a running conversation; that stays the setup sheet's.
3. **The memory documents keep their screen as it was** — the pick for sessions without a setup, the shared documents
   (read only), a person's own documents with their history — under a 메모리 heading.
4. **Auto memory is a row to `/memory`**; whether a new conversation uses it is the default's toggle above.

## 3. Alternatives

- **Separate sections per kind (MCP · 스킬 · …), each saved on its own.** The default is one record; separate saves over
  it would race and would need a second form of every picker.
- **Move the shared-memory editor out of the admin quvi 연결 screen** (also in #961's Next). It is an admin screen's
  change and its permission question, not this page's; left for its own change.

## 4. Consequences

- Saving here replaces the whole default, repositories included — the panel shows them, so nothing is overwritten
  unseen.
- A quvi account id saved here is the same one [새 대화] uses; a passcode entered here is bound by the same rule as there
  (`../spec/quvi_link.md` I4).
