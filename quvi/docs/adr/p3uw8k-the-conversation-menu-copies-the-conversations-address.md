# p3uw8k. The conversation menu copies the conversation's address, and the info sheet stops showing its id — Decision Record

> Date: 2026-11-09
> Affects: `../spec/console_chat.md` (I27) · `web/src/chat/App.tsx` · `web/src/chat/ThreadInfo.tsx` · `web/src/chat/threadUrl.ts`

## 0. Summary / TL;DR

The conversation menu (⋯ in the chat's header) gets a second row, **[대화 주소 복사]**: it copies the conversation's
whole address — `<server>/webchat?thread=<id>` — and says so in a toast. The 이름 바꾸기·정보 sheet no longer shows the
thread id, which is the only part of that address it showed.

## 1. Context

- Asked for (2026-11-09): the desktop app has no address bar, so a person there cannot see or copy a
  conversation's address to share it or open it elsewhere. The menu held one row, 이름 바꾸기·정보.
- The sheet showed the thread id as its last line. That id is what the address carries (ADR qp0161); copying it alone left
  the person to build the address by hand.

## 2. Decision

| # | Decision | Value | Evidence | Basis |
|---|---|---|---|---|
| 1 | Where | A row of the conversation menu, under 이름 바꾸기·정보 | decided 2026-11-09 | The menu is in the header of every conversation, in the browser and the app alike |
| 2 | What is copied | The whole address on the page's own server, `/webchat?thread=<id>` encoded | decided 2026-11-09 | It opens the same conversation for whoever may open it |
| 3 | The sheet's id row | Removed | decided 2026-11-09 | "url에 나오는 정보는 빼고" — the address carries it |
| 4 | The answer | A toast — copied, or the existing copy-failure line | — | The menu closes on the press; nothing else would say it worked |

## 3. Alternatives

- **A copy icon on the sheet's id row.** Copies the id, not something a person can paste and open.
- **Show the address on the sheet.** A second place to look; the menu row is one press.

## 4. Consequences

- A temporary conversation (one not yet sent) has no menu, so no address to copy — as before it has no address of its
  own to share.
- The sheet no longer tells two threads apart by id; their names and keys do.
