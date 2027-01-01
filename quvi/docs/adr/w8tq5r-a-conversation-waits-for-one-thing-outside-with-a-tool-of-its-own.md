# w8tq5r. A conversation waits for one thing outside with a tool of its own — Decision Record

> Date: 2026-12-25
> Decision: a built-in tool, `WaitFor`, lets any conversation register one value to wait for in what a registered MCP Server's read tool returns; the app reads it as the person and tells the conversation once, as its next turn. The wait is a row of its own in the database.
> Rejected: a receiving conversation as a setting of a Conversation Trigger — a card for each, 20 per person, blind to what happened before it was saved, and never over; a watch in the conversation's shell — two hours at most and gone at a redeploy; the news of sub-sessions carrying outside events in its own rows — its rows are turns of sessions, and only a default chat has them; a GitHub event door in quring — quring is one build for every customer (PTG-A5)
> 영향 도메인: `session_wait.md` (new) · `sub_session.md` (SBS-C4)

## 1. Context

An agent asked its person to merge a pull request and could not know that they had (#12440): "the means to notice are all there". They
were. A person's servers know of the merge, triggers read those servers, and news from sub-sessions already opens the next turn of the
default chat. Nothing joined the three.

## 2. Decision

- **A state is read, not an event.** The wait names a tool, a path and the values that end it. Reading where a thing stands needs no
  cursor, survives any outage, and answers at once when it has happened already.
- **What exists is used.** The read goes through the trigger's way to a server: the same grant, gate, Group rules and Audit Log. The
  telling goes the way of sub-session news: the same kind of turn, the same count of turns without the person, the same lock.
- **No card.** Only a tool that says it is read-only is taken. The turn that follows asks for its writes as any turn does.
- **Every end is told**: that it happened, that the deadline came, or that it could not be read.
- **Limits are settings.** Waits per conversation have none unless set. The deadline is 7 days when nobody names one.

## 3. Why not a setting of the trigger

It was compared first, as the smaller-looking change. It would have needed exceptions to the card (PTG-C2), the count of 20 (PTG-I1), the
rule that nothing from before fires (PTG-I5), and switching off (PTG-I9), and a server would have to offer a list of events for what is
one value. Two of the trigger's own files change here, and neither changes what a trigger does.

## 4. Consequences

- A server that people's work waits on has to offer a small read of where a thing stands. For pull requests the toolbox's GitHub relay
  gets one, which reads as the person and so covers every repository they can read. The SoFac server has one too, for the repositories it
  lists; a wait can name either.
- News is as late as the interval: about a minute, and up to 15 seconds to tell it.
- A wait whose server loses the person's consent is told after an hour, not at once.
