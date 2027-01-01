# pj6dmj. The chat's thread list comes a page at a time, read on as it is scrolled — Decision Record

> Partly superseded 2026-10-08 by [g7c2qx](g7c2qx-the-chat-list-groups-threads-by-the-work-they-are.md): §2 (1) and (4) — the list is ordered in shelves and groups, and the cursor is a position in that order. The rest stands.

> Date: 2026-10-01
> Affects: `../spec/console_chat.md` (I7, §4 thread list) · `server/src/modules/webchat/WebChatService.ts` (`threads`) · `server/src/db/repositories/WebChatMessageRepository.ts` (`keyedThreadStats`) · `server/src/controllers/web-chat.controller.ts` · `web/src/chat/{App.tsx,threads.ts,api.ts,chat.css}`

## 0. Summary / TL;DR

`GET /webchat/threads` gives one page of the list: the newest 30 conversations, plus a cursor for the next page. The
list reads the next page when it is scrolled within 240px of its end (a "대화 더 보기" button does the same). The order is
settled for every row by one statistics query. The per-row reads (label, preview) are made only for the rows of the
page.

## 1. Context

- **The list was read whole, at a cost per row.** Every conversation took one or two reads of its own (the last
  message, and the first one for a thread not shaped like a key), on each load and on each re-read the live signals
  ask for. With conversations piling up (ADR qp0161 makes one per piece of work), the cost grew with the person's history
  (decided 2026-10-01: "일반적인 스크롤 페이지네이션").
- **A card-root reply thread was dated by a read of its own** — its activity counts its root, which stands in main and
  was not in the grouped statistics. So the order could not be settled without reading every row.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Order | Newest activity first; a tie by thread id, so a page boundary is one place | — | A cursor needs a total order |
| (2) Dating every row at once | The grouped statistics also give each thread's last activity over all its messages. A thread not shaped like a key is dated by that | — | Equals the old dating for a card-root reply thread. For a thread from the Google Chat era, it now also counts a message of it that stands in main |
| (3) Page | 30 rows; a read asks for at most 200 | arbitrary | — |
| (4) Cursor | `<lastAt>:<id>` of the page's last row | — | A row that gains activity moves above the cursor and arrives by the live stream (or the re-read it asks for), not twice |
| (5) Reading again | A re-read (a new thread, a title, a deletion) asks from the top for as many rows as the list holds (up to 200). Rows below what it read are kept | — | A re-read does not cut what the person scrolled to |
| (6) The open thread | The page also carries the open thread's row when it is further down | — | A conversation opened by its address or from a search hit keeps its name, its 삭제 button and its read mark |
| (7) The head's count | "안 읽음 N" adds the unread rows the list has not read yet (`unreadBeyond`). "N개" is the total | — | The count does not drop because rows are not loaded |
| (8) When to read on | The list within 240px of its end (scrolled, or not filled), and the list shown. A "대화 더 보기" button at the end | arbitrary (240px) | A hidden list (the phone's open conversation) has no height, so it reads nothing |

## 3. Alternatives

- **Ordering and limiting in SQL.** 이전 대화 is dated by a separate query. A card-root reply thread's dating needs its
  first message. Sorting the per-thread statistics in memory is one row per thread, a small fraction of the message
  scan both ways do.
- **An offset.** Activity reorders the list while it is read, so an offset skips or repeats rows. A keyset cursor does
  neither for rows that did not move.
- **Virtualising the rows on the screen only.** It saves drawing, not the server's per-row reads, which were the cost.

## 4. Consequences

- **A re-read of a list scrolled past 200 rows covers only the top 200.** Rows below are kept as they were until they
  are read again, or a live event moves them.
- **The count of unread rows below the list is as of the last read.** One read elsewhere meanwhile is counted until
  the list reads again.
- **An older screen that does not ask for a page gets the first 30 rows.**
