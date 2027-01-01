# gqbx5q. The composer's setup is one button of icon chips — Decision Record

> ⚠️ **Partially superseded by ADR [a1sr86](a1sr86-a-quvis-mcp-is-registered-like-any-other-mcp.md)** (2026-12-07) — the composer's chips for quvi links — there are none; a quvi's servers are among the MCP servers, drawn and warned for as any. The rest stands.

> ⚠️ **Partially superseded** (2026-12-06) — the warning for a quvi link waiting for an account id or a password: a quvi link warns when it waits for the person's consent or takes none. The rest stands.

> Date: 2026-11-08
> Affects: `../spec/console_chat.md` (I33, I40, I53, §4 the composer's box) · `../spec/ui_glossary.md` · `web/src/chat/composer.tsx` · `web/src/chat/chat.css` · `web/src/chat/texts.ts`
> Partly supersedes: [rthnqg](rthnqg-the-conversation-setup-is-one-dialog-with-sections-and-every-chip-opens-it.md) §2 (2)'s "the row wraps" and its TL;DR's 원격 디렉토리 shown always; [v6kq2p](v6kq2p-the-chat-is-three-panes-what-waits-first-the-work-beside-the-answer.md) §2 (9)'s chip per section, named.

## 0. Summary / TL;DR

- Under the composer, a conversation's setup is **one button** (named "대화 설정") made of chips. Pressed anywhere, it
  opens the whole setup dialog, at the section last shown.
- A section's fixed name is an **icon** (저장소, quvi, MCP, 원격 디렉토리, 메모리, 스킬, PC 경유). The chip shows only
  the value: the name when there is one, the count when there are several. A section that holds nothing has no chip, and
  with nothing picked the button is one "대화 설정" chip. A ⚙ closes the row.
- **Warnings come first**, as amber chips with a warning icon: a quvi link waiting for an account id or a password, an
  MCP server that did not connect or needs authentication. They never collapse. PC 경유 is a brand-coloured chip, only
  while it is on.
- Chips that do not fit **collapse from the end into +N**, measured again whenever the row's width changes.
- Hovering or focusing the button shows a tooltip with every section's icon, name and full values, plus "눌러서 대화
  설정 열기". A screen reader gets the same text as the button's description.
- The background work and the effort stay **apart, at the right**, as outlined chips; the background chip still opens
  its panel. A conversation without a setup keeps its chips one by one, as before, drawn in the same style.

Decided 2026-11-08, in conversation, from an HTML mock of the four cases (평소, 주의 있음, 많이 고름, 아무것도 없음)
at three widths.

## 1. Context

- Since [rthnqg](rthnqg-the-conversation-setup-is-one-dialog-with-sections-and-every-chip-opens-it.md), every setup
  chip opened the same thing, the whole dialog. They were separate buttons only in look.
- Each chip wrote its section's name ("저장소 q-play · quvi", "메모리 1 · 스킬 0", "원격 디렉토리 없음"). That name was
  the same on every turn of every conversation, and it took most of the chip's width.
- In a narrow composer (a narrow window, a phone), the row wrapped onto two or three lines above the text, and
  sections holding nothing ("없음") took as much room as sections holding something.

## 2. Decision

1. One button for the whole setup. Its accessible name is "대화 설정"; the tooltip's text is its description.
2. Icons replace the fixed names. The chip carries the value only: one name, or a count.
3. Order: the warnings, then 저장소 · quvi · MCP · 원격 디렉토리 · 메모리 · 스킬, then PC 경유 when on. A section with
   nothing in it is left out.
4. No wrapping. The row is measured, and chips are hidden from the end behind +N. A warning is never hidden, and neither
   is the first chip.
5. The tooltip names each section in full (the remote directories with server and directory, the skills grouped by
   where they came from) and says that pressing opens the setup.
6. Background work and effort are outside the button, at the right, outlined. On a screen too narrow for both, they move
   to a line of their own rather than cover the button.
7. A conversation without a setup keeps one chip per item, each going where it went before (memory to 내 컨텍스트
   관리, skills to the `/` list, the rest to the setup), drawn as the same chips and still wrapping.

## 3. Alternatives

- **One text summary** ("저장소 1 · MCP 2 · 원격 1 …" in a single button). Not taken: it still writes every name, it is
  long before it is useful, and a warning inside the sentence does not stand out.
- **Keep a separate chip per section, named.** Not taken: they already opened one thing, so separate buttons were extra
  targets to aim at, and the names were what crowded the row.

## 4. Consequences

- The icons have to be learnt. The tooltip names each one, and a hover or focus is enough to read the whole setup.
- What collapses into +N is visible only in the tooltip or the dialog. Warnings are kept outside the collapse so that
  nothing that needs action is hidden.
- On a very narrow row, a long warning is cut at the row's edge rather than collapsed. Its full text is in the tooltip.
