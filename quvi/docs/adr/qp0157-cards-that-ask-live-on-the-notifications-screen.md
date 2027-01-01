# qp0157. Cards that ask a person to act live on the 알림 screen, not in the chat — Decision Record

> Partly superseded 2026-10-01 by [7kq2vd](7kq2vd-a-card-has-no-thread-to-talk-in.md): (3)'s "follow-ups … are one link away" — a card has no thread to talk in; talking about it is [대화하기]. The rest stands.
> Date: 2026-09-30
> Affects: `../spec/console_chat.md` (I43) · `../spec/console_push.md` (I19, I29) · `../spec/chat_delivery.md` (§0) · `server/drizzle/0001_web_chat_message_inbox.sql` · `server/src/modules/webchat/{InboxCard,WebChatService}` · `server/src/db/repositories/WebChatMessageRepository` · `server/src/modules/console/InboxService` · `server/src/controllers/{notifications,console-events}.controller.ts` · `server/src/config/web-view-model.advice.ts` · `server/src/modules/gateway/ReviewPipelineService` (board designation settles the pick card) · `web/src/notifications/Inbox.tsx` · `web/src/chat/store.ts` · `contracts/src/chat.ts`
> Partly superseded 2026-11-10: (1)'s `gateway_rubric` — no card calls that action any more.

## 0. Summary / TL;DR

A bot card whose buttons all call work actions is an **inbox card**. Examples: designate reviewers, approve a PR, take a
deploy request, acknowledge an error. It is shown at the top of the 알림 screen under **처리할 것**, answered there
through the chat's own card and click path, and kept out of the chat's main timeline.

- Once settled, it moves to **처리함** for 7 days, with a line saying where its PR stands now.
- The rail's 알림 count is the unread notices plus the open cards.
- The chat keeps the conversations with agents.

Deploying this first and judging it in use was chosen (2026-09-30).

## 1. Context

- **Everything a bot sends lands in one chat timeline.** This comes from the Google Chat years, when the chat was the
  only surface and cards with buttons could appear nowhere else. Designations, review requests, deploy
  requests and error alerts pile up between conversations.
  - Whether one is done shows only as an edited card ("✅ 배정 완료") somewhere up the scroll.
  - A deadline ("60분 내 응답이 없으면 전부 자동으로 배정") sinks with the rest.
  - With several conversations per person (ADR qp0072), the mixture got worse.
- **The 알림 screen is live now** (qp0152), and the chat's card and dialog parts are React components.
- **A click does not depend on the chat:** `/webchat/click` finds its target from the card's parameters.
- **Most of these cards carry no `BotMessageKind`**, including the reviewer-designation card. The kind cannot tell
  them apart.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Which cards | A bot card with buttons, every one of which calls a work action: `gateway_review`, `gateway_review_retry`, `gateway_rubric`, `deploy_lc`, `error_ack`, `issue_assign` | decided 2026-09-30 (the list) · measured (the action names in the code, 2026-09-30) | The card says what it asks. A conversation's cards (`askAnswer`, `mcpConnect`, docmill steps) call other actions and stay in the chat. The hundred-odd send sites need no flag |
| (2) Marked where | `web_chat_message.inbox`: `OPEN` when stored, `DONE` when `updateCard` replaces it with a card that asks nothing. `inbox_ref` = `cycle:<id>` from the buttons, kept after settling | decided 2026-09-30 | Every settle goes through `updateCard`. A settled card has lost its buttons, so what it was about is kept on the row |
| (3) The chat | The main timeline reads (`pageMain`, the unread dot, last activity, the latest main message, its count) leave inbox cards out, and the chat's store never places one in main. The card's own thread still holds it | decided 2026-09-30 | Follow-ups anchor on the card's thread (the pick acknowledgement, a conflict fix's questions). They read as before and are one link away |
| (4) The 알림 screen | 처리할 것 (open, newest first, the card itself, plus where its PR stands), then 처리함 (settled in the last 7 days, with the same line), then the notices. The status line: who the review waits for, or how it ended | decided 2026-09-30; 7 days and 100 rows arbitrary | What was wanted was to see where a designated PR goes, without a separate list or the admin board |
| (5) Count and push | The rail's 알림 count = unread notices + open cards. A new card pushes unless the 알림 screen is in front, and the push opens it. An inbox card's arrival or settling is an `inbox` signal, so the screen and the count move at once | decided 2026-09-30 | The count is what waits for the person. Asking and waiting is the same thing on either side |
| (6) The board | Designating from the PR board settles the designation card too | measured (the board cleared the wait but left the card live) | Otherwise the designator's 처리할 것 keeps a finished card |

## 3. Alternatives

- **Mark the cards at their send sites** with new `BotMessageKind`s. That is a dozen sites, easy to miss for the next
  card, and the kind already means "may be muted".
- **A separate inbox table.** It duplicates what the message row holds, including the card's edits, and needs every
  settle path to write twice.
- **One chat thread per card** in the sidebar. It keeps work mixed with conversations, which is the complaint.
- **Keep the cards in the chat and mirror them.** The chat stays as cluttered as before.

## 4. Consequences

- **Cards stored before this deploy stay where they were.** A new slot marks only what it stores, and during the
  switch the old slot still stores unmarked cards.
- **The designation click is not checked against the designator.** It never was (`completePick`). Today only the
  designator's own inbox lists the card, as only their chat did.
- **Replies under a card still create a chat thread for it,** so such a thread can appear in the chat's list with the
  card as its first message.
- Deciding from the buttons means a new work card whose action is not in (1) stays in the chat until it is added.
