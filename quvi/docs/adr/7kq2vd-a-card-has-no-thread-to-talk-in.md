# 7kq2vd. A card has no thread to talk in — talking about it is [대화하기], and work waiting on a person's words follows it there — Decision Record

> Partly superseded 2026-11-10: the conflict fix's own words now go to its PR's chat thread when the recipient owns a live q-play workspace for that PR, and otherwise are notices grouped by the PR. The rest stands.

> Partly superseded 2026-11-01 by [twc76v](twc76v-a-review-request-opens-its-conversation-and-the-reviewers-review-trigger-gives-its-first-words.md): the conversation a reviewer asks in is opened by the app as the review request card arrives, not by [대화하기]. The rest stands.

> Date: 2026-10-01
> Affects: `../spec/console_chat.md` (I43, I44, I46) · `../spec/conversation_model.md` (I1) · `../spec/web_auth.md` (`/deploy-info/**`) · `../spec/pr_gateway.md` (I27, request card) · `../spec/chat_delivery.md` (§5 gateway DM) · `server/src/modules/webchat/WebChatService` · `server/src/modules/command/QPlayEventService` · `server/src/modules/deploy/DeployInfoService` · `server/src/controllers/deploy-info-console.controller.ts` · `server/src/modules/gateway/{ReviewAssistService,ReviewActionService,ReviewCardService,ReviewPipelineService,GatewayConflictFixService,GatewayBackportEditService,GatewayCheckoutService}` · `server/src/db/{entities/review-assignment,entities/review-cycle,repositories/ReviewAssignmentRepository,repositories/ReviewCycleRepository}.ts` · `web/src/notifications/Inbox.tsx` · partly supersedes [qp0157](qp0157-cards-that-ask-live-on-the-notifications-screen.md), [qp0161](qp0161-the-chat-is-conversations-notices-go-to-the-notifications-screen.md)

## 0. Summary / TL;DR

A card is not a place to talk. No conversation is made under a card or a notice:

- The 알림 card's `이어진 대화 보기` link is gone. The way from a card into a conversation is [대화하기]. Nothing else opens the thread under a
  card, so no new one is made; threads of that kind already in the chat's list stay as they are.
- The review card's Q&A with the review claude, the verdict adjustment drafted in it, and the author's Q&A under a
  rejection notice are removed. A reviewer asks in the conversation [대화하기] opens; a verdict is adjusted with the
  card's [수정 승인].
- Work that waits on a person's words — a backport edit session's instructions, a conflict fix's intent question, a
  배포정보 edit session opened from the screen — takes them from the conversation [대화하기] opens on the card or the
  notice it is keyed on.

## 1. Context

- The rule (2026-10-01): a card does not make a thread to talk in. Giving every notice and card a
  [대화하기] that opens a conversation of the person's own left the older ways in: a card's `이어진 대화 보기`
  opened the thread under it in the chat, and a reply there went to a thread handler or became a conversation of its
  own (ADR qp0161 (10)). One review card thus had two places to talk — the [대화하기] conversation and the thread
  under the card, where the review Q&A answered.
- Issue #942 asked for a way to start the thread under a review card with no replies yet. #967 answered
  it with [대화하기]; the remaining thread was the opposite of the rule.
- Four flows took a person's typed words in a thread that was not a conversation:
  - the review Q&A and its verdict adjustment draft, in the review request card's thread;
  - the author's Q&A, in the rejection notice's thread;
  - a backport edit session's instructions, in the review request card's thread;
  - a conflict fix's intent question, in its own `gw-conflict-<cycle>` chat thread, opened by the bot (which the [대화하기] decision also rules out);
  - a 배포정보 edit session opened from the 배포정보 screen, bound to its session card's thread. Since ADR qp0161 that
    card is a notice, so the person had no place to type in at all.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The rule | No conversation is made under a card or a notice: nothing leads into the thread under it, and the bot does not store its answer to a person there. A thread is under a card when its root is top-level and is a card or stands on the 알림 screen (an inbox card, a notice, a card from before ADR qp0157) | decided 2026-10-01 ("카드로는 스레드가 안 만들어져야 한다") | — |
| (2) The way in | The 알림 card's `이어진 대화 보기` link is removed; nothing is refused | decided 2026-10-01 ("버튼을 없애면 대화가 안 생기는 거지") | With no way in, no new thread is made. Threads already in the list are old and few, and stay as they were |
| (3) The bot's line there in the person's own turn | Stored in the conversation the turn is in | follows (1) | The work a [대화하기] conversation drives still names the card's thread (its session is keyed on it); deciding at storage keeps every send site right. Outside a turn the line stays a notice under the card (ADR qp0161) |
| (4) The review Q&A, its verdict adjustment draft, the author's Q&A | Removed. An `[이대로 수정 승인]` pressed after the deploy answers that the draft expired and points at [수정 승인] | decided 2026-10-01 (option "없앤다" of two) | The [대화하기] conversation has the card's words and can read the PR and the verdict comment itself; the drafts were held only in memory. The `qa_transcript` columns stay (expand only — `deploy_runtime.md` I12) |
| (5) Work waiting on the person's words (a backport edit session, a conflict fix's question, a 배포정보 edit session) | Found from a conversation by the thread of the message it was opened from (`m:` seed), as well as by the conversation's own thread | decided 2026-10-01 (option "[대화하기] 대화로 옮긴다" of three) | A backport edit session stays keyed on its review card; no marker is rewritten |
| (6) The conflict fix's messages | No chat thread of their own: outside a turn they are notices; when the fix goes on from the person's answer they are in that conversation | follows (5) | Its question must be a notice to have [대화하기]; progress and results in a chat thread beside it would split one flow in two places |

## 3. Alternatives

- **Keep the review Q&A, and move its context into the [대화하기] conversation** (the verdict body and a PR
  checkout handed to the conversation). Removal was chosen.
- **Leave the backport edit and the conflict question in their threads**, and open an issue. Moving
  them now was chosen.
- **Refuse a person's words sent to a thread under a card**, or hide such threads from the list. Removing the way in is
  enough (decided 2026-10-01).
- **Rewrite a work marker's thread to the conversation when [대화하기] opens it.** It needs every flow to know about
  conversations and fails when the work starts after the conversation; looking up by the seed needs neither.

## 4. Consequences

- In a conversation opened from a review card while that card's backport edit session is open, every line is an edit
  instruction until the session ends — as it was in the card's thread.
- An admin who started a conflict fix from the board gets its progress and results as notices, one per message, and
  answers its question by opening a conversation from that notice. The `gw-conflict-<cycle>` threads already in the
  list stay as they are.
- A reviewer's questions about a review are answered by the conversation agent, not by the review envelope with its
  read-only checkout and transcript. The agent reads the PR (and its verdict comment) through the person's own
  GitHub access.
- The CI auto-fix's `gw-ci-<cycle>` thread is not under a card and is out of this decision.
