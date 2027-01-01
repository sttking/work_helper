# qp0152. The chat and the work lists follow both slots; a page whose login ended says so — Decision Record

> Partly superseded 2026-10-01: (7) "Not sent on connect" — the page is drawn without the 내 이슈 / 내 PR counts, and the stream sends them once on connect. The rest stands.
> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (Realtime, I20) · `../spec/console_push.md` (I28) · `server/src/modules/webchat/WebChatService` · `server/src/modules/console/{ConsoleEventBus,ConsoleNoticeService}` · `server/src/db/repositories/{ReviewAssignmentRepository,ReviewCycleRepository}` · `server/src/controllers/{web-chat,console-events,notifications,github-webhook}.controller.ts` · `server/src/console/frame.ts` · `src/main/resources/static/css/console.css` · `web/src/chat/{realtime,api}.ts` · `web/src/lib/work.ts` · `web/src/{home/Home,issues/MyIssues,myprs/MyPrs}.tsx`

## 0. Summary / TL;DR

**A message on the other slot reaches the open chat at once.** When a chat message is stored, edited or deleted, the
slot that did it also publishes a `chat` signal on the console bus, which every slot receives. The console
stream passes it to the page, and an open chat reads `/since` at once instead of at its next 20-second poll.

**No push while the chat is open on either slot.** An open, shown chat says it is in front every 30 s. A slot then
leaves the phone alone even when the chat's own stream is held by the other slot.

**Work lists follow too.** A review assignment, a PR's conflict or ending, and an issue assignment each publish a
`work` signal for the person whose work it is. Their pages recount the rail's 내 이슈 / 내 PR badges, and home,
/my/issues and /my/prs read again.

**A stopped stream says so.** When the server closes a page's stream because the login ended, the page shows that
its badges no longer update and links to the login.

## 1. Context

- **The chat's own stream (`/webchat/stream`) hears only its own slot.** The bus behind it is in memory (`console_chat.md`
  accepted this).
  - A bot message stored on the other slot reached an open chat only through the 20-second `/since` poll.
  - Messages come from webhooks, gateway cards and turns, wherever those land.
  - During a blue-green switch the old slot keeps existing streams for up to 30 minutes while new requests go to the
    new one.
- **"Call the phone if away" looked only at this slot's stream** (I20). A person reading the chat through the other slot
  was pushed anyway.
- **The console's live-signals stream already carries per-person signals across slots and opens on every page,** the chat page
  included.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Signal | Every stored create, edit or delete (`WebChatService.publish`) also publishes `{kind: 'chat'}`. The message is not carried | decided 2026-09-30 | `pg_notify` payloads are capped at 8000 bytes; the screen's `/since` already reads the message from the database |
| (2) Screen | The frame turns the console stream's `chat` event into `qplay:chat`. The chat's realtime reads `/since` once per burst (150 ms) | 150 ms arbitrary | Reuses the chat's existing catch-up read, which dedups by upsert |
| (3) In front | While connected and shown, the chat posts `/webchat/viewing` every 30 s. When it sleeps (15 s hidden) or the page is left, it posts `off`, with keepalive. The bus keeps it per screen, `chat` or `notices`, for 75 s. A bot message does not push when this slot has a stream or any slot has the chat in front | 30 s / 75 s arbitrary (as the 알림 screen's) | The same shape as the 알림 screen's, keyed by screen |
| (4) Older slots | A `viewing` signal without a screen is the 알림 screen's | measured (the 알림 screen's signal has no screen) | Both slots overlap during the deploy that brings this |
| (5) Drafts | Unchanged: an answer being written reaches only the screens of the slot that writes it | decided 2026-09-30 | A draft is stored nowhere, so there is nothing to read from another slot. The finished answer is stored and follows (1) |


### Work lists and a stream that stopped

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (6) Where `work` comes from | The assignment repository's `save` (every assignment write → `reviews` to its assignee). The cycle repository's `save` when the conflict state, ending, merge or author moved (→ `prs` to the author). The `issues` webhook (→ `issues` to every assignee and the one unassigned). The morning digest (→ `issues`: "due today" moved) | decided 2026-09-30 | The repositories are the one place about twenty assignment call sites and the conflict paths pass. A verdict or a stage change is not the author's 내 PR |
| (7) Recount | Per page, `work` kinds are gathered for 1 s. The caches behind them are forgotten (`MyPrsService` per person; the issue list, which is shared), 내 이슈 / 내 PR are recounted into `badges`, and `work` names the kinds for the page. Not sent on connect: the page was just drawn with those counts | 1 s arbitrary | Those counts ask GitHub, so a connect or a burst must not multiply the asks |
| (8) Pages | Home reads again on `reviews`, `issues` or `prs`, /my/issues on `issues`, /my/prs on `prs`. A failed live read keeps what is shown | decided 2026-09-30 | Each lists exactly that work |
| (9) A stream the server closed | The frame asks whether the login still holds. If it ended (401/403 or a redirect), a bar says the screen no longer updates and links to the login with the way back. Otherwise the stream reopens after 5 s. The rail and tab bar draw every count badge, hidden at 0, so the stream can fill them in | decided 2026-09-30; 5 s arbitrary | A badge that silently stops reads as "nothing new", the worst failure for a work tool left open all day (the login lasts 12 h after the last request) |

### How unread shows on the 알림 screen

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (10) Unread | Gathered on top under "새 알림 N", on a card tinted with the brand's weak fill mixed into the surface. Each has a dot, a bold heading and a brand-colored time, and is named "새 알림" to a screen reader. Read notices follow under "읽은 알림", one step lighter, and are never dimmed away | decided 2026-09-30 (from four drawn options: the dot alone, dimming read ones, outlining unread ones, grouping with a tint) | With live piling the new ones must stand out at a glance. The mark is layered, not color alone. Read notices are reopened often. An outline reads as "selected" |

## 3. Alternatives

- **Carry the message in the signal.** A card or a long answer exceeds `pg_notify`'s payload limit, and a second
  delivery path would have to agree with `/since`.
- **Move the chat's own stream onto the bus and retire `/webchat/stream`.** It is a bigger change to a working
  contract: drafts, replay by `Last-Event-ID` and read events. The signal gets the latency without touching that
  contract.
- **Poll faster.** It costs every open chat a query every few seconds whether anything happened or not.

## 4. Consequences

- A message stored on either slot reaches an open chat within one `/since` round trip.
- A stored message costs one `pg_notify`, and each open chat one `/since`. A screen on the same slot also gets the
  message on its own stream; the duplicate is absorbed by upsert.
- Title, read and thread-gone events still reach only the same slot's screens, as `console_chat.md` says. The next
  list read shows them.
- An assignment write costs one `pg_notify`. A cycle write costs one only when the author's PR state moved.
- A `work` recount asks GitHub for the counts it recounts, at most once a second per open page.
