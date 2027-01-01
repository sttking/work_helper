# r2vq8n. A review request card is its conversation's alone, off the 알림 screen — Decision Record

> Date: 2026-11-09
> Affects: `../spec/console_chat.md` (I43) · `../spec/console_push.md` (I29b) · `../spec/triggered_conversations.md` (I19) · `server/src/modules/gateway/ReviewPipelineService.ts`

## 0. Summary / TL;DR

**Once a review request card has opened its conversation (or gone on in one), the card is that conversation's alone.**
It leaves 처리할 것 and the 🔔 count and never comes to 처리한 것, settled or not; the conversation draws it live and
its buttons work there. Its 처리할 것 push is not sent — the conversation's answer calls the phone into the
conversation. When no conversation opens, the card stays in 처리할 것 and calls the phone as before.

This is the rule the CTO's designation card followed — a card that is gone now that peer review is abolished — applied
to the review request card.

## 1. Context

- Since peer review was abolished every review request goes to the CTO, and each one opens the CTO's conversation about the PR
  as it arrives (`triggered_conversations.md` I19, [twc76v](twc76v-a-review-request-opens-its-conversation-and-the-reviewers-review-trigger-gives-its-first-words.md)).
  The card stood in two places: 처리할 것 with its push, and that conversation.
- The CTO's designation card had been taken off 처리할 것 for the same reason, leaving review request cards alone ("not
  asked" then), when they still went to first and second reviewers too.
- Asked 2026-11-09: review requests should not come to 처리할 것 — they only go to the CTO, and the chat sessions show
  them all without a notification ("pr review가 '처리할 것'으로 오지 않게 해줘 … 채팅 세션으로 다 확인 가능하니까").

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Which cards | The review request card sent as a request is made. A card re-sent from the Google Chat era (`repostRequestCard`) opens no conversation and stays an inbox card, as the CTO's re-sent designation card did | decided 2026-11-09 | the request named PR review |
| (2) When it leaves 처리할 것 | When its conversation has opened (or gone on) on it — the same "held by its conversation" mark the designation card had | decided 2026-11-09 | the conversation draws the card live and presses it as the notice's own (`console_push.md` I29b) |
| (3) When no conversation opens | It stays in 처리할 것 and calls the phone then | the designation card's rule, kept | the conversation is best effort; the card must reach the CTO somewhere |
| (4) The push | The card's own push is held back as it is sent; the conversation's answer calls into the conversation | the designation card's rule, kept | one call, to where the card is |
| (5) Cards already in 처리할 것 | Left as they are; [치우기] puts one away | implementation choice | no rewrite of stored rows for a handful of open cards |

## 3. Alternatives

- **Do not store the card on the 알림 screen at all**: rejected for the designation card's reason — the conversation is opened after
  the card is stored and keyed on it, and may not open.
- **Every card the CTO gets** (the issue-link question, a [재검수 요청] card on the CTO's own rejected PR, error alerts):
  not asked.

## 4. Consequences

- For the seconds between the card being stored and its conversation opening, it stands in 처리할 것 and in the count,
  without a push.
- A held card has no [대화하기] or [치우기] on the 알림 screen — it is not there. A pending review is still on the PR
  routing board and on 홈's "나를 기다리는 리뷰".
- A CTO who has turned the conversations off, or whose conversation cannot start, still gets the card in 처리할 것.
