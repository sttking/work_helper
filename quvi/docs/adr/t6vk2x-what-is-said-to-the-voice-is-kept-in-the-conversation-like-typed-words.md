# t6vk2x. What is said to the voice is kept in the conversation like typed words — Decision Record

> Date: 2026-12-28
> Decision: What a person says to the voice, and what the voice answers, is kept as text in the conversation the person's words go to. One
>   stretch of talk is one folded line there. No sound is kept, and no words reach a log.
> Rejected: keeping nothing, as before — what was agreed aloud was gone with the page, though the same words typed would stand; a message
>   for each thing said — a talk of ten minutes pushes the conversation away; a store and a screen of its own — a second place to look in,
>   with its own rules on who sees it and how long it is kept
> Affects: `../spec/quvi_app.md` (QAP-C21, QAP-C24) · `../spec/orchestrator_adapter.md` (AGH-I46)

## 1. Context

The spec said that sound and words are stored nowhere. For the sound that was decided; for the words it was written along with it and never
asked. A person who used the voice for work found nothing of it afterwards, and the agent could not be asked about it.

## 2. Decision

- **Where.** The default chat, or the ordinary conversation the voice opens while the person has none (QAP-C24). Visibility, retention and
  deletion are the conversation's; there is no rule of its own.
- **What.** The words the voice's panel writes: those meant for the voice, and its answers as far as they were heard. What people say to
  each other near it is not kept, nor a greeting of the voice that nobody answered.
- **Shape.** One line for one stretch of talk, written anew under the same id while it grows. It is no turn of the agent, starts none, and
  makes nothing unread.
- **Who writes it.** The screen, over the ordinary signed-in API, not the voice's connection: only the screen knows which words were meant
  and how far an answer was heard.

## 3. Why

Typed and spoken words are the same person's words to the same product, so one of them vanishing surprised people. The worry was the
sensitivity of a voice in the room; that is met by keeping no sound and leaving out what was not meant for the voice, not by forgetting
what was said to it.

## 4. Consequences

- **`quvi_app.md`** — QAP-C21 says what is kept and how it stands in the conversation. QAP-C24's own conversation is opened with the first
  words, not with the first request, and lasts as long as the page.
- **`orchestrator_adapter.md`** — AGH-I46 is about the connection alone: it keeps nothing said on it.

## 5. Intended asymmetries / exceptions

- Editing a question takes back what was typed after it, and leaves a talk that stands there: it was not an answer to that question.
- An older text of a talk that comes late is answered as kept and changes nothing.

## Appendix

### Changelog
- **2026-12-28** — Written.
