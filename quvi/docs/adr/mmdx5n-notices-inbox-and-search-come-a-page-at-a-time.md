# mmdx5n. The 알림 list, 처리함 and the chat's search come a page at a time; 처리할 것 is never cut — Decision Record

> Date: 2026-10-01
> Affects: `../spec/console_push.md` (I25, I29, §5 알림 screen) · `../spec/console_chat.md` (I25, §5 search) · `server/src/modules/console/{InboxService,ConsoleNoticeService}.ts` · `server/src/modules/webchat/WebChatService.ts` (`inboxOf`, `inboxDone`, `listedNotesOf`, `search`) · `server/src/db/repositories/{WebChatMessageRepository,ConsoleNoticeRepository,ReviewAssignmentRepository}.ts` · `server/src/controllers/{notifications,web-chat}.controller.ts` · `web/src/lib/more.tsx` · `web/src/islands/notifications.tsx` · `web/src/notifications/Inbox.tsx` · `web/src/chat/{App.tsx,api.ts}`

## 0. Summary / TL;DR

Three console lists stopped at a cap with nothing beyond it. The 알림 list (the issue notices and the bot's notices
merged by time) showed the newest 50 of each source while rows are kept 90 days. 처리할 것 and 처리함 shared one
cap of 100, so past it the oldest open cards fell off while the rail still counted them. The chat's search gave 30
hits and no more. Now the 알림 list and 처리함 come 50 at a time from a time cursor with a "더 보기" button at the end,
every open card is listed, and search gives 30 at a time from an offset with "결과 더 보기". This follows the thread
list's paging ([pj6dmj](pj6dmj-the-thread-list-comes-a-page-at-a-time.md)).

## 1. Context

- **A cap with no way past it hides rows silently.** The 알림 list said nothing about the 51st notice. 처리할 것 is
  what the person has to act on: a card cut off it was invisible though the 🔔 count included it (the count reads every
  open card).
- **The 알림 list merges two stores.** The issue notices are rows of their own table; the bot's notices are chat
  messages (ADR qp0161). Neither an offset nor one source's id orders the merged list.
- **처리할 것's status lines cost two reads per PR cycle.** Each distinct cycle read its cycle row and its assignments
  on every load of the screen.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The 알림 list's order | Arrival time descending; at one time the issue notices before the bot's, by id descending within one source | — | A cursor needs a total order over both sources. The issue notices used to be ordered by id; time and id agree but for writes racing on two slots |
| (2) The 알림 list's cursor | `<ts>:<n\|m>:<id>` of the page's last row (`n` an issue notice, `m` a bot notice) | — | Each source is read for a page and one more past the cursor, the two are merged and cut at a page. The row the cut leaves out is the next page's first, so no row is skipped or repeated |
| (3) The 알림 list's page | 50 rows of the merged list | arbitrary (the old cap of 50, now a page) | — |
| (4) Read marking | Unchanged: leaving marks read the issue notices up to the newest id shown and the bot's up to the newest time shown | — | An older page adds rows only below both marks, so reading one never moves them. The marks already covered every older unread row |
| (5) The unread count on the 알림 screen | The unread issue notices plus every unread bot notice the list shows, not only those in its first 50 | — | The count no longer depends on which page is loaded. It differs from before only past 50 unread bot notices |
| (6) 처리할 것 | Every open card, newest first, no page | — | They are the person's pending work: bounded by it, and each one is counted by the rail |
| (7) 처리함 | Settled in the last 7 days, the last settled first (by when the card last changed), 50 a page, cursor `<changedAt>:<id>`; the heading counts them all | arbitrary (50) | A card settled or put away just now is on the first page, which the screen re-reads on every inbox signal. Before, 처리함 was ordered by when the card was sent |
| (8) A card's follow-ups in the 알림 list | A notice under any open card or any card settled in the last 7 days stands under that card and is not in the 알림 list | — | Before, only the cards inside the cap of 100 counted. The filter now runs in the query, so a page is a full page |
| (9) Status lines | The page's PR cycles and their assignments are read in one query each | — | Two reads per distinct cycle grew with the page |
| (10) Search's page | 30 hits (at most 50 per read) from an offset; `next` is the next offset, null after the last. Titles are read once per search and an untitled thread's name once per thread | arbitrary (30, 50 — ADR qp0022) | Search results are read once, not re-read live, so an offset's drift (a message arriving between two pages) only repeats a hit, which the screen drops |
| (11) Re-reading the first page | The 알림 list and 처리함 re-read their first page live. Rows a re-read pushed off it are kept from what was shown; older rows within the first page's range are taken from it | — | A re-read does not cut what the person read on to, and does not open a gap between the first page and the older ones |

## 3. Alternatives

- **One SQL query over both stores (a `UNION`).** The two tables have different shapes and the bot's notices need the
  card-thread filter; two indexed reads of a page each and a merge in memory cost no more.
- **A cursor per source.** Two cursors in the address and two "has more" states for one list; one merged cursor says
  the same with one value.
- **A larger cap.** It moves the cliff, it does not remove it.
- **Paging 처리할 것 too.** It would have to show "N more" to stay honest, for a list that is already bounded by what
  the person has to do.
- **A keyset cursor for search.** It would avoid the repeated hit, at the cost of changing the repository's query;
  the screen's dedupe makes the offset enough.

## 4. Consequences

- **A person with hundreds of open cards gets all of them on one load.** No such person is known; if one appears, 처리할
  것 would need its own page with a visible count of the rest.
- **The issue notices' query orders by time** where the index is on (email, id). Rows are kept 90 days per person, so
  the sort is small; an index on (email, created_ms) would serve it if that changes.
- **An older screen that does not know `next` shows the first page only**, as before.
- **A row of an older page is as it was when read** (its unread dot, its card) until the screen is opened again.
