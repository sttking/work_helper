# n7c4wq. Words in the message box never answer a card — Decision Record

⚠️ **Partially superseded by ADR [anp73e](anp73e-inside-the-console-one-voice-takes-all-speech-and-writes-words-down.md)** (2026-12-28) — a card's fields have no microphone; the voice writes into them. Words in the message box still answer no card.

> Date: 2026-12-28
> Decision: what a person types or dictates in the message box is always new words. A question that waits is let go unanswered, its card
>   stays open, and the turn answers the words. An answer comes from the card, which has a microphone at every written field, or from the
>   agent when the person plainly named the card. Every card has a number to name it by.
> Rejected: hold the message box while a card waits — the person cannot ask what they need to know to answer; keep words as the answer
>   and lean on the agent's instructions (#12406) — by the time the agent reads them the card is closed; let code guess which card is
>   meant — it cannot tell an answer from a passing remark; a column and a counter per person for the number — a schema for what the
>   standing cards already say.
> 영향 도메인: orchestrator_adapter, sub_session, console_chat

## 1. Context

Until now a plain message answered every question that waited, and closed every question no turn waited on. With one question that is
what a terminal does. In the default chat the cards of several pieces of work stand together, and one remark about something else became
the answer of all of them (#12784). ADR p2jc5g left the way words close cards as it was, to be looked at if it proved a problem.

## 2. Decision

The state a question can already have — open, with no turn waiting on it — is used for every question the person talks past. The call
that asked ends with one text, the same from all three orchestrators, that says so. An answer given later goes the way such answers
already go: as the person's next message, which now names its question.

`AnswerCard` lets the agent write an answer the person plainly gave. It asks for no confirmation, reaches only questions of its own
conversation, and the card says who wrote it. A write confirmation stays the person's press.

A card's number is the smallest one no card before that person uses now or used in the last hour, kept with the card.

## 3. Why

The two mistakes do not cost the same. A card left open by mistake costs one press; a card answered by mistake sends work the wrong way
without anyone noticing. Leaving cards open is therefore what code does, and the reading of words is left to the agent, which can ask.

Letting the call end, instead of holding it, is what allows the words to be heard at all: an orchestrator takes words in only at the end
of a call.

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-I11, AGH-I26, AGH-I28, AGH-I47, AGH-C5, AGH-C13.
- **`sub_session.md`** — SBS-I8, SBS-C7, SBS-C15.
- **`console_chat.md`** — CCH-I42.
- Results of other work told between turns (SBS-I10) no longer wait behind a card once the person has said anything.
- Answering a card by the live voice conversation is not part of this. The number and the answer path are what it would use.

## 5. Intended asymmetries / exceptions

- An MCP elicitation of Codex goes on waiting, since only its buttons decide it.
- A Codex request marked secret is closed, not left open: an answer that comes later would be a message, and stand in the record.
