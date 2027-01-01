# jtpbat. A trigger's event source is anything that emits items, an MCP Server included — Decision Record

> Date: 2026-12-21
> Decision: every event source of a quring Conversation Trigger emits items, and one item is one event. An MCP Server the owner attached is a source — subscribed where it offers resource subscription, read by a stored tool call otherwise. The event key and a target key are settings of every source; events with the same target key run in one conversation, queued behind its running turn. One event wakes every owner whose own trigger watches it, each apart. The owner is told at a trigger's first failure in a row, when it is switched off, and when a target conversation takes an event — as q-play's triggers tell theirs.
> Rejected: event kinds as separate features (`SCHEDULE`·`CALL`·`TURN_ENDED`·`ONCE`) — each new source would need code of its own; code that reads one service's events (a GitHub reader) — quring ships to every customer; a new conversation at every fire for work that spans events — an issue's events lose their context; one trigger with several recipients — it would lend its owner's authority to the others.
> 영향 도메인: quring_trigger, person_notification

## 1. Context

q-play's work moves to quring (quring-toolbox#2157). The software factory — issue handling, pull request review, auto merge, backport, the main CI watch — starts, except for the nightly review, from events outside quring. quring's trigger had four event kinds, each a feature of its own, opened a new conversation at every fire and reached one owner only, so none of that work could move. The issue agents of quvi and projects were switched off on q-play for the move (quring-toolbox#2217).

CTO, 2026-12-21: "a quring trigger must have a generalised form for MCP."

## 2. Decision

- A source emits items; an item is one event. A finished turn, a schedule time, a call's body and an MCP Server's item are each the item of their source (PTG-I14).
- An `MCP` source is subscribed with the owner's server grant where the server offers resource subscription, and read by a stored call (tool and arguments) every poll interval otherwise; a cursor keeps a read to the items after it (PTG-I15). A read that fails fires nothing and keeps its reason (PTG-I17).
- The event key and the target key are paths into the item, the same for every source. A target key keeps one conversation per target; a fire for a conversation whose turn runs is queued, and the queued fires run as one next turn (PTG-I16, PTG-A7).
- Triggers stay one person's each. Several people's triggers on one source each claim, read and run as their own owner (PTG-A6).
- The owner is notified at the first failure in a row, when the system switches a trigger off, and when a target conversation takes an event (PTG-I18, PNF-I4). A source the owner's grant cannot read is a failure like a fire that cannot start, as on q-play (its `triggered_conversations.md` I6).
- The poll interval is each trigger's own: how often a server has something new differs from server to server, and a read opens no conversation.
- An item with no target key value runs as a trigger with no target key does — in a conversation of its own, as q-play's trigger that keeps no conversation (I14).

## 3. Why

One shape lets a new source be a setting: claim once, the owner's authority at each fire and the event as data hold for it without being written again. MCP is how quring already reaches every outside tool with a person's consent, so a server reachable as a tool is a source with nothing added. Work like an issue spans many events; the turns of one conversation are its memory. A trigger runs as one person, and the people who decide and watch the same work act each as themselves.

## 4. Consequences

- **`quring_trigger.md`** — PTG-I14–PTG-I18, PTG-A5–PTG-A7 added; PTG-I2, PTG-I3 (row 3), PTG-I4, PTG-I8, PTG-C1, PTG-C2, PTG-C5 extended.
- **`person_notification.md`** — PNF-I4 rows 8–10; PNF-I1 and PNF-I2 let a notification name the trigger it is about and point to no conversation.

## Appendix

### Changelog
- **2026-12-23** — The owner is also told at the first failure in a row; the poll interval has no floor; an item with no target key value runs as with no target key; fires queued for a deleted target conversation are opened in a new one (daquv-core/q-platform#11553).
- **2026-12-21** — Written (daquv-core/quvi#11553).
