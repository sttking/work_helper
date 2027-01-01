# q4vr7c. An agent calls its person with a tool, and the words stand in the default chat — Decision Record

> Renamed 2026-12-26: the tool `CallPerson` is now `CallHuman`; the decision stands.
> Date: 2026-12-25
> Decision: every conversation of a person has a tool, `CallPerson`, that puts one or two sentences in their default chat and, if
>   asked, rings on one of their open screens and tells the agent whether it did. The default chat may end a turn no person opened
>   with nothing said.
> Rejected: ringing at everything the default chat says — the results of handed-over work come there often, and a ring at each is
>   soon ignored; turning on the `PushNotification` that Claude brings — only one of three orchestrators has it, and it knows neither
>   our screens nor the default chat; passing the words through a turn of the default chat — they would wait for that turn and come
>   out reworded; a list of notifications — a second copy with a read state of its own (QRG-I5).
> 영향 도메인: sub_session · conversation_list · quring

## 1. Context

People who keep to one conversation do not open the sessions their work runs in, and on a phone they rarely see the rail (discussed
2026-12-25). An agent had no way to call a person: the browser's notification rang only for cases the system had fixed. An agent asked
to "tell me when the reply comes" could only write an answer and hope it was seen. The default chat, for its part, had to say something
about every result, also when there was nothing to act on.

## 2. Decision

1. **Speaking and ringing are two things.** `CallPerson` takes `message` and `ring` (true when left out). Claude, Codex and quring's
   own loop are given the same tool. It reaches only the conversation's own person, so it has no confirmation card.
2. **The words stand in the default chat**, at once and as they were written, with a line that names the work and leads to it. The
   default chat's agent learns of them in its next turn, as data. With the default chat off they stand where the agent spoke. Deleting
   the conversation they come from does not delete them.
3. **A call is a row of its own that the screens answer.** A screen with the conversation in front settles it without a ring; else one
   screen wins the right to ring. After 60 seconds nobody is asked again.
4. **The tool answers what happened**: rang, watching, notifications off, no screen open. The agent says no more than that, and puts up
   the card that turns notifications on when they are off.
5. **An ending with nothing to say.** In a default-chat turn that no person opened, an answer that is only `NO_REPLY` is not kept and
   makes nothing unread. The agent is told never to do so for a failure or for news it was asked for.
6. **`PushNotification` of Claude stays off.**
7. **While the default chat is on, what agents and the system have to tell stands there and nowhere else.** The answer of a
   conversation a Conversation Trigger opened makes no row in the messages to check and rings nothing: its agent calls when there is
   something to tell. That a trigger failed or was switched off is said in the default chat by the system, which calls by itself —
   an agent that failed cannot be relied on to say so. The cards of every session of the person stand there, whoever started the
   turn, and the default chat's place in the rail says that something waits.

## 3. Why

A ring is worth something only while it is rare, so the agent decides it for each message, and it can decide well only if it learns what
came of it. Only the screens know whether the person is looking and whether the browser may notify; a server that guessed would ring
twice or claim a ring that never was. Several instances and several devices need one winner, and a row is where the others see it.

## 4. Consequences

- **`sub_session.md`** — SBS-C8 (where the words stand), SBS-C9 (ringing and its answer), SBS-C10 (ending quietly) are new.
- **`conversation_list.md`** — CVL-I18 has a row for a call; CVL-I15 keeps the trigger's row for people whose default chat is off,
  and CVL-I17 draws no row for the default chat.
- **`quring_trigger.md`** — PTG-I18 says in the default chat.
- **`quring.md`** — QRG-I5 and QRG-A1 say why a call is a message in a conversation and not a third thing.

What this decision leaves as it is, each to be decided with its own change:

- An agent of a trigger's conversation that has news and does not call leaves it only in the work pane, with its dot. Its instructions
  say to call when in doubt; a rule of the system's that guessed from the answer would bring back the noise.
- The words of a trigger that stood unread in the messages to check when this came leave that list; the conversation keeps them.
- What the person asked to be told of is not yet kept with the session that has the work, apart from the default chat's own memory.
- There are no quiet hours. Kept by the system for its own rings too, they would be a choice of what to receive, which QRG-I5 excludes
  at this point; ADR hlz7ir decides them.
- A phone with the app closed is not reached; that needs the push of MOB-C7.

## 5. Intended asymmetries / exceptions

- The computer's notification carries none of the message, though the agent wrote it to be read: that list is seen longer and by more
  people than the screen.
- A call the agent asked not to ring leaves the words in the default chat and nothing else.
