# gb9mba. A turn's cards stand at its answer's end, and their outcome is the person's next message — Decision Record

> Date: 2026-11-25
> Decision: QuviBot's cards that only a person's press writes (confirmation, Pull Request, Test Case Suggestion, Suggestion
>   review, Issue draft and edit) are gathered into one card group at the end of the turn's answer, drawn as the
>   AskUserQuestion card; the person chooses per card and sends, each card runs as that person, and one card outcome goes
>   into the conversation as the person's next message. The card is the confirmation: the second modal that restated it goes.
> Rejected: a tray docked over the input box — the question card's shape was already liked, and two shapes for one kind of
>   ask read as two things; leaving the outcome on the card alone — the agent re-read the target to guess, never learned
>   why a card was cancelled, and the person retyped it; making the agent wait on the card — BOT-A3, the turn ends as
>   AskUserQuestion's does; closing the group when the person types, as the question card closes — words carry no write,
>   so cards would be left neither applied nor cancelled; reporting a failed write and closing the card — ISS-C11 lets a
>   half-failed card be pressed again, so the card stays choosable until it is decided.
> 영향 도메인: quvibot

## 1. Context

QuviBot's console drew its UI after the q-play chat, but its human-in-the-loop cards worked differently from its own
AskUserQuestion. A question card stands at the end of the answer, and the person's pick goes to the agent as their next
message, so the agent reads it and carries on. A confirmation card (BOT-C30) or a Suggestion card (BOT-A4, BOT-A5) stood
inside a folded tool line; pressing [Apply] called the write directly and changed only the card's status text. The agent
that raised it was not told: the card's own text asked the person to tell QuviBot to run the Test Case again. A press was
also followed by a modal restating what the card showed, and a deleting apply by a second one.

q-play's chat already had the missing piece: every outcome of a pressed write card goes into the conversation, so the
model that asked learns what the person did (q-play `work_tools.md` I10).

## 2. Decision

1. A turn's cards are gathered and stand together after its answer as one card group, in the question card's shape —
   a kind chip, what the card is about, the card's body as raised, and its buttons as choices. A choice that deletes,
   merges or declines is drawn as dangerous. A card with no button for this person stays on its tool line.
2. The person picks per card, or writes words instead, which picks the card's choice that writes nothing. A group of one
   card with no field to edit sends on the pick; otherwise a send button sends once every card has a choice.
3. Sending runs each card through the path its own button ran, as the person. A card that needs a field, whose second
   ask was declined, or whose write failed shows why and stays choosable.
4. When every card is decided, one message — the header 카드 결과 and a line per card — goes into the conversation the
   way an answer to the question card goes; a running turn takes it as a queued message. A message that does not reach
   the conversation is held and sent again; the writes do not run again.
5. Typing does not close a card group. Reopening a conversation closes a group followed by its outcome.
6. The card is the confirmation. The modals that restated the card go; an ask that shows what the card did not — a cascade
   the server found (SG-I2), a Test Case value that moved since the card was raised (BOT-A4) — stays.
7. The agent is told: the confirmation card's message and the QuviBot system prompt say the outcome comes as the person's
   next message.

## 3. Why

One turn can ask in two ways — a question or a write card — and the person should not learn two shapes and two roads for
them. The question card's road was right already: the agent's turn ends, nothing blocks, and the person's choice is just
the next message, so BOT-A3 (no interactive confirm) holds. Putting the write cards on the same road fixes the agent's
blindness without a new channel.

Typing closes a question card because the typed words are the answer. They are not a write: closing a card group on them
would leave its cards undecided with no way back, so the group stays open.

The restating modals made a person confirm the same thing twice; the card was already the screen's modal (BOT-C30).

## 4. Consequences

- **`quvibot.md`** — BOT-C42 (new): the card group and the card outcome. BOT-C30: the card is the confirmation, no second
  ask. BOT-A3: the outcome reaches the agent as the next message. BOT-A4: [Apply] asks again only when a value moved.
  BOT-A5 and BOT-I2 point at BOT-C42. Vocabulary: gather, report, card group, card outcome.
