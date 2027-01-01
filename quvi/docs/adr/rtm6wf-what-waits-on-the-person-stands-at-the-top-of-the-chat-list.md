# rtm6wf. What waits on the person stands at the top of the chat list, before the repository shelves — Decision Record

> Partly superseded 2026-10-18 by [v6kq2p](v6kq2p-the-chat-is-three-panes-what-waits-first-the-work-beside-the-answer.md): the top is two sections with heads — 나를 기다림 (asking, unread, the kept open thread) and 작업 중 (running, background) — over 지난 대화; the open thread kept where it stood stands.

> Date: 2026-10-13
> Affects: `../spec/console_chat.md` (I7, I49, §5 thread list) · `server/src/modules/webchat/{ListOrder,WebChatService}.ts` · `server/src/controllers/web-chat.controller.ts` · `contracts/fixtures/thread-order.json` · `web/src/chat/{App.tsx,GroupedList.tsx,groups.ts,threads.ts,api.ts}`
> Supersedes: [g7c2qx](g7c2qx-the-chat-list-groups-threads-by-the-work-they-are.md) §2 (1) and (14) in part — the list no longer starts with the shelves; a group or loose thread holding a fresh thread stands above them, once

## 0. Summary / TL;DR

A thread is **fresh** while it has a mark on its row — a spinner (an agent works there) or a blue dot (an answer not
read, a question waiting). Every group and loose thread holding a fresh thread stands at the list's **top**, before any
shelf and on none, by its newest activity; a group goes there whole, and a thread on two shelves stands there once. The
rest stand on their shelves as before. The thread the person has open stays at the top, once it is fresh there, until
another thread opens — reading it does not move its row away.

## 1. Context

- With g7c2qx the list is ordered shelf first: shelves by their newest thread, then groups and loose threads, then
  threads. The newest thread is still first, but the second newest stands after every thread of the first shelf when it
  is on another one, and with a page of 30 it can fall on a page not read yet.
- For a person working across several repositories, the thread whose work just ended — the one to look at next — was
  hard to find (2026-10-13). A person on one repository meets the same split, smaller: between that repository and
  「레포 없음」, and below a recently active group's older threads.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) What is recent | A thread with a mark on its row: running, background work, asking, or unread (its last activity after its read time) | decided 2026-10-13 | The row already shows it; no time window or count to settle |
| (2) The top | Every group or loose thread holding a fresh thread, by its newest activity, before every shelf; on no shelf, drawn without a head | decided 2026-10-13 | The groups stay; only the repository level steps aside for what waits |
| (3) The rest | On their shelves, as g7c2qx §2 (1) and (14) | decided 2026-10-13 | Read work is found by repository |
| (4) The open thread | Stays at the top while it is open once it was fresh there, until another thread opens; a thread opened while not fresh does not move up | decided 2026-10-13 | A row that leaves from under the click, as soon as it is read, breaks reading down the list |
| (5) Paging | The cursor keeps its shape; the top is a shelf of its own that sorts first. The screen names the open thread it keeps (`keep`) on each read, so the server pages the same order | — | One order on both sides, held to `contracts/fixtures/thread-order.json` |

## 3. Alternatives

- **No shelves (g7c2qx's issue-only layout).** Fixes the split between repositories, but read work loses its repository order, and
  a recently active group still lifts its older threads over a newer loose one.
- **The top by time (the last day, the last week).** Rows would move with the clock and no activity, and a page boundary
  would move between two reads.
- **The top by count (the newest N).** Stable, but on a busy day work that ended today falls below it.
- **A read thread leaves the top at once, or at the next read of the list.** The first moves the row the person just
  opened; the second moves it at an unpredictable moment.

## 4. Consequences

- A person who leaves many threads unread has a long top and sees the list close to activity order — which is what
  those threads ask for.
- The order now depends on read marks and states, so reading a thread or a turn ending moves rows on the screen, as new
  activity already did.
- Whether a thread is fresh is judged on each side from what it knows (the server from stored reads and states, the
  screen from its own marks); between a read and the server hearing of it, the two can differ until the list is read
  again.
