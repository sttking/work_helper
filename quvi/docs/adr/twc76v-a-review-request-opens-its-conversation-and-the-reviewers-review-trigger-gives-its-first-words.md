# twc76v. A review request opens its conversation, and the reviewer's review trigger gives its first words — Decision Record

> Partly superseded 2026-11-02: CTO's designation card opens the conversation too, and counts as an earlier card of the PR for (6). The rest stands.
> Date: 2026-11-01
> Affects: `../spec/triggered_conversations.md` (vocabulary, I19, §4 registering, §5) · `../spec/pr_gateway.md` (request card) · `../spec/console_push.md` (I29b) · `../spec/console_chat.md` (I43) · `server/src/modules/trigger/{ReviewConversationService,ConversationTriggerService,TriggeredConversationService}.ts` · `server/src/modules/webchat/NoticeConversationService.ts` · `server/src/modules/gateway/ReviewPipelineService.ts` · `server/src/db/schema/conversation_trigger.ts` · `web/src/triggers/{Triggers.tsx,texts.ts}` · partly supersedes [7kq2vd](7kq2vd-a-card-has-no-thread-to-talk-in.md)

## 0. Summary / TL;DR

**A review request card opens its conversation by itself.** When the card reaches a reviewer, the app does what
[대화하기] on that card would do, and sends the conversation's first words at once:
- The conversation is keyed on the card. It shows the card and its live buttons.
- The first words and the setup come from the reviewer's **review trigger** — a fourth kind on the 트리거 screen,
  "나에게 검수 요청이 올 때", one per person.
- Without one that is on, the words are "PR 내용을 쉽게 세 줄 요약해줘" and the setup is the reviewer's saved one on
  the PR's repository.

A later request for the same PR to the same reviewer — a resubmission, a bounce back — goes on in their open
conversation about it, which then shows the new card.

There is no switch: every reviewer gets the conversation.

## 1. Context

- An earlier decision (2026-10-01) set the rule that nothing lands in the chat by itself: a notice opens a conversation only
  when the person presses [대화하기]. ADR 7kq2vd removed the review card's thread Q&A in favour of that conversation.
- In use, nobody reviews without that conversation (2026-11-01). Every review starts with the same press and much the
  same first question — "explain what this is about, simply, in my tone". The press and the question are a fixed toll
  on every request, and the reviewer waits for the first answer after paying it.
- People already keep what they know in their own context (자동 메모리, ADR qp0178, and the memories and skills a setup
  picks). The 트리거 screen already holds "start a conversation with these words and this setup" (ADR tr1g8k). What was
  missing was "a review request reached me" as the moment to start.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Who gets it | Every reviewer, every review request card (first and second reviewer, CTO, a reassignment, a backport review). No switch | decided 2026-11-01: "옵션일 필요가 없어. 대화 없이 리뷰를 한다는 건 있을 수 없어" | §1 |
| (2) When | Once the card is posted and its message name stored, after the transaction commits. A card that did not reach anyone opens nothing | — | the conversation is keyed on the card's message; an undelivered card has none |
| (3) The conversation | What [대화하기] on that card opens: keyed `m:<message>`, the card quoted as its first row and drawn live under it, Claude handed the card's words. The seed also says the app opened it, that nobody may be watching (no AskUserQuestion), and that approving or rejecting is the person's own press | — | [대화하기] on the card returns to it |
| (4) Where the words and setup are set | A review trigger on the 트리거 screen (kind `REVIEW`): its words, and its setup if one is picked — the PR's repository put first in it, as a GitHub trigger's is | decided 2026-11-01 (트리거 화면; "트리거 대화 설정할 때 메모리 뭐 쓸지도 정할 수 있잖아") | ADR tr1g8k (17) |
| (5) Without a review trigger that is on | Words "PR 내용을 쉽게 세 줄 요약해줘", the saved setup on the PR's repository | decided 2026-11-01 | (1): the conversation opens either way |
| (6) A later request for the same PR | Goes on in the reviewer's latest open conversation about an earlier request for that PR, re-keyed to the new card, the new card's words handed with the first words. A new conversation instead when that one has ended, its sandbox is gone, or a turn is running in it | decided 2026-11-01 ("이전 대화에 이어서") | the earlier judgement stays in context; a sandbox that is gone has nothing left to go on in |
| (7) One review trigger per person; it is never run now and never keeps a conversation of its own | — | set with this decision; changing it is a decision of its own | there is no card to run it on, and (6) already continues per PR |
| (8) Its run is recorded but not told | The trigger's row keeps its last run; a failed one adds to the failure count but sends no notice and never switches the trigger off. No "answered" notice | set with this decision | the card already reached the person; a second notice for it is noise |
| (9) Best effort | A conversation that cannot be opened is logged; the request goes on as before | — | the review must not depend on the conversation |

## 3. Alternatives

- **Opt-in per reviewer** (the conversation opens only for someone who registered a review trigger): rejected by (1) —
  a review without the conversation does not happen, so the opt-in would be a step everyone takes.
- **Open the conversation, but run nothing until the reviewer types** (no claude cost for a request nobody opens):
  rejected by (5) — the point is that the first answer is ready when the reviewer arrives.
- **A separate "review context" document or a field on 내 컨텍스트**: rejected by (4) — the trigger already picks the
  memories and skills a conversation carries, and 자동 메모리 already accumulates what the person knows.
- **A new conversation per request**, as [대화하기] keys one per card: rejected by (6) — a resubmission is the same PR
  judged again, and the reviewer's earlier reasoning is what the next look needs.
- **A GitHub event kind on the existing GitHub trigger**: a review request is the gateway's assignment, not a GitHub
  event on a repository the person names, and it has no repository to register.

## 4. Consequences

- One claude turn runs per review request, on the reviewer's slot, whether or not they open it. Its cost is part of
  reviewing; it is not measured here.
- The chat now gets conversations the person did not start, for review requests only. Every other notice keeps
  that rule.
- An earlier review conversation that a later request took over no longer answers to the earlier card's
  [대화하기]: that card is settled, and pressing it opens a new conversation.
- The review trigger's words reach claude as the person's words, so a reviewer who writes "decide for me" in them gets
  an answer that says so; the buttons stay theirs (3).
