# h4c7dq. A card that waits in other work stands in the default chat, and is not copied — Decision Record

> ⚠️ **Partially superseded by ADR [7kq2wd](7kq2wd-the-cards-that-wait-stand-above-the-message-box-oldest-first.md)** (2026-12-26) — decision 4 (the cards stand after the last message: they stand above the message box) and the last item of §5 (an answered card now leaves a record in the default chat, read from its session). Everything else holds.
>
> Date: 2026-12-25
> Decision: a question or a write confirmation that waits on a person in a turn they did not start themselves stands in their default
>   chat as the session's own card, read from that session each time, and is answered to that session.
> Rejected: leading the person to the session from the messages to check — one press costs a walk, and a person who keeps to one
>   conversation meets the word session; writing a copy of the card into the default chat's record — two states of one wait can
>   disagree, and typed values would pass a second place; letting the default chat's agent ask again in words — the answer is not
>   bound to its question, and it waits for that agent's turn.
> 영향 도메인: sub_session · conversation_list · quring_trigger

## 1. Context

The default chat hands work over and brings results back, but a write confirmation did not come there: the agent told the person to
open the session, and the row in the messages to check led there. A question came as words the agent repeated, so with several
pieces of work it was unclear which question an answer was for, and an answer given in the session left the default chat asking
still. People who keep to one conversation do not look at the work pane and should not need to (discussed 2026-12-25).

## 2. Decision

1. **One card, two places.** The default chat asks the server which cards wait and draws them with the parts the session uses. The
   answer goes to the session's own answer and decision requests, so expiry, one winner, typed values and passing the answer to the
   instance that runs the turn hold as they do there. Nothing is stored for it.
2. **Which cards** is decided by who started the turn, not by which session it is: a turn the person started keeps its card where it
   is, because they are there.
3. **Changes come by the list signal**, which already goes out when a wait starts and ends. The default chat's own stream carries
   nothing new.
4. **The cards stand after the last message**, not at the time they came up. They are what the person has to act on, and a place in the
   record would scroll away under a running answer.
5. **The agent learns of them ahead of the words that open its turn**, inside the data mark, and only of what is new to it. Not in
   its instructions: those are the system prompt, and one that changed with every card would reopen a Claude Code session, end the
   work it left in the background and lose the prompt cache. A turn opened for each answer would talk about something the person
   has just done.
6. **A question the default chat may answer still opens a turn there** (SBS-C1), beside the card: what was already said should not be
   asked of the person.

## 3. Why

The wait already has one owner, the session's record, and everything that must happen once is settled there. Showing it in a second
place needs only a reader. A copy would need all of it again.

## 4. Consequences

- **`sub_session.md`** — SBS-C7 is new; SBS-I8 and SBS-C1 name it.
- **`conversation_list.md`** — CVL-I15: the default chat stands for such a wait and the session has no row for it. CVL-C5.
- **`quring_trigger.md`** — PTG-I18: where a trigger's wait stands.

## 5. Intended asymmetries / exceptions

- `ReadSessions` still gives the wait at the session it comes from, though the person's screen gives it at the default chat: the agent
  needs to know which work waits.
- A card answered in the default chat leaves no message in its record. The record of the answer is in the session it belongs to.
