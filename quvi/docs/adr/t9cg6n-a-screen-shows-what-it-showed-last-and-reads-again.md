# t9cg6n. A screen moved back to shows what it showed last, then reads again — every time — Decision Record

> Date: 2026-10-02
> Affects: `../spec/ui_ux.md` (I12) · `web/src/lib/http.ts` (`revisit`) · the screens' first reads in `web/src/**` · `web/src/{announcements/Announcements,dojo/Dojo,dojoadmin/InstallTest}.tsx` · ADR [fx2m7q](fx2m7q-console-screens-move-without-a-page-load.md) §4

## 0. Summary / TL;DR

ADR fx2m7q left a screen asking for its data again each time it mounted, with "불러오는 중" until the answer came. Now a
screen's first read as it mounts draws what that address answered last in this document at once, then reads it
again and draws the answer — every time, with no window in which a read is skipped. A read after a write stays a
plain read. A list with a view under it (공지, 수련장, 수련장 관리) stays mounted under that view, so back shows it
as it was — the rows 더 보기 opened, the scroll — and reads again behind it, as the issue assignment list already
did. Chosen in a conversation on 2026-10-02, from "read again every time", "not within 30 s" and "not within
60 s".

## 1. Context

Moving between screens no longer loads a page (fx2m7q), but a screen still mounted empty and waited for its data. On
screens that ask GitHub (홈, 이슈 배정) that wait is most of a move. Within a screen, a list under a detail view was
unmounted when the detail opened, so coming back read it again from nothing and lost what 더 보기 had opened.

## 2. Decision

1. **What is kept:** in the page's memory, per address, the last answer to an address a screen opened with
   `revisit`; any later read of that address (a reload after a write too) replaces it. Nothing outlives the document
   — a page load, a login, a deploy's reload start empty.
2. **When it is read again:** every time the screen mounts. What is drawn first is never newer than the read that
   follows it, and a failed read is shown as a failure, as before.
3. **Which reads:** a screen's first read of its own data as it mounts. Not a read after a write: what is kept is from
   before the write and would flash back. Not the settings screen, whose answer fills a form being edited.
4. **Lists with a view under them** stay mounted and hidden under it, and read again when shown.

## 3. Alternatives

- **Skip the read within 30 s or 60 s of the last.** Fewer reads, but a change within the window shows late; the
  GitHub cost is already absorbed by the server's own caches (60 s for the issue list, 45 s for PR rows).
- **Keep every screen mounted when moving away.** Keeps its timers and streams running (the chat's), and its state as
  stale as it was left.

## 4. Consequences

- Coming back to a screen draws at once; what it shows can change a moment later when the new read arrives.
- A screen asks the server as often as before; the wait is hidden, not removed.
- The kept answers grow with the addresses visited in one document; they are dropped with it.
