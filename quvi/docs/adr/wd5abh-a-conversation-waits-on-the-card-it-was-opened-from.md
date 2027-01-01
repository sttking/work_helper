# wd5abh. A conversation waits on the card it was opened from, wherever that card is stored — Decision Record

> Date: 2026-12-04
> Affects: [`../spec/console_chat.md`](../spec/console_chat.md) (I42, I46) · `server/src/modules/webchat/HumanWaitService.ts` ·
> `server/src/db/repositories/WebChatMessageRepository.ts` · `server/src/db/repositories/ChatSessionRepository.ts` ·
> `web/src/chat/threads.ts` · `web/src/chat/App.tsx`

## 0. Summary / TL;DR

[ADR h7nw2q](h7nw2q-every-wait-on-the-person-is-one-mark-human-needed.md) made every wait on the person one mark and
docked the waiting card over the composer, but it looked for a held card only among the conversation's own thread's
messages. A review request card is stored in a thread of its own; the conversation opened from it shows it under its
first row ([ADR twc76v](twc76v-a-review-request-opens-its-conversation-and-the-reviewers-review-trigger-gives-its-first-words.md))
and refers to it only by its seed. So a PR conversation never got 확인 필요 for its review card, and nothing was docked.
Now the card a conversation was opened from and shows waits in that conversation, when it still waits by the same
reading as a held card: its person's, held in its conversation, with its work buttons still there.

## 1. Context

- Measured 2026-12-04 on prod: the review request cards sent to the reviewer in recent days are stored in threads with
  no conversation session at all; the conversations about them name them only in their seed. No review card had ever
  been docked, and the reviewer had to look for the card under the conversation's first row.
- A conversation opened from a card — [대화하기] on a notice, a review request or a designation card opening its own,
  the backport label card opening one — is keyed `m:<the card's message name>`, and that key is what the screen reads to
  draw the card and press it as the notice's own. A conversation about a PR that a gate step opened, keyed on the PR, is pointed at the
  review card sent since: its key becomes that card's, so the conversation shows the new card. One
  rule therefore reaches every case — the card a conversation shows is the one its key names.

## 2. Decision

1. **A conversation waits on the card it shows** (decided 2026-12-04): for each open conversation session keyed on a
   card, that card counts among what the conversation waits on when it is the person's own bot card, not deleted, and
   still waits by the reading a held card already has — held in its conversation, with only work buttons left. It is
   named in that conversation's waiting cards, so the dock and the mark need nothing new on the wire.
2. **Every card-keyed conversation, not review cards alone**: the mapping is the same for all of them, so limiting it
   to review cards would be a second rule for no reason.
3. **The screen docks the card it shows**: the dock picks the latest of the waiting cards among the thread's messages
   and the card it was opened from, which the screen already reads to draw under the first row. That card's place in
   the conversation then points to the dock, as a docked message's does.

## 3. Alternatives

- **Posting the review card into the conversation's thread.** Rejected: the card is sent before its conversation opens
  and stays in 알림 when none opens ([ADR r2vq8n](r2vq8n-a-review-request-card-is-its-conversations-alone.md)); moving or
  copying it would leave two cards to settle.
- **Counting a card the person's 알림 still lists (`OPEN`).** Rejected: such a card waits on the 알림 screen, which counts
  it; a card waits in the conversation only once the conversation holds it.
- **Reading the review assignment rows for the PR's latest card.** Rejected: it serves review cards alone, and the key
  already says which card the conversation shows.

## 4. Consequences

- One more bounded read per `/since`: the cards named by the person's open conversations' keys, at most one per
  conversation.
- A conversation keyed on a PR that has had no review card since it opened still waits on nothing; its PR's card, if
  any, waits in the conversation keyed on it.
- A card already in the conversation's own thread keeps that place; its key naming it too adds nothing.
