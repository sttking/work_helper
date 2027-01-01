# x4tn7e. A trigger deletes a target's conversation when an item says the target is over — Decision Record

> Date: 2026-12-25
> Decision: a Conversation Trigger may name an end path; an item with `true` there runs no turn and deletes the conversation the trigger keeps for that target, once nothing in it waits.
> Rejected: the skill deletes the conversation as its last step — a turn for every end, and a turn cannot delete the conversation it runs in; delete after some days without a turn — it takes one that waits for a person and keeps finished ones; code that knows one service's closing events — quring is one build for every customer (PTG-A5)
> 영향 도메인: `quring_trigger.md`

## 1. Context

A trigger with a target key keeps one conversation for each issue or pull request. Nothing removed them, so finished ones pile up in the
owner's list. The system this work moved from deleted them itself, knowing the service whose events it read. Quring does not know when
a target is over, and may not hold code that does.

## 2. Decision

- The source says it, in an item; the trigger's end path says where to read it. Only JSON `true` counts, so a text is never taken for it.
- An end goes through the same line as the target's other events, in order, and waits there in the database.
- It waits for a running turn, a card or a question, a stop at a usage limit, and an answer to the owner's own words they have not seen.
- A conversation with another person in it stays.
- The owner agrees once, on the card that saves the setting. The delete is the one their list has.

## 3. Why

- An item needs no turn, and the line already keeps two instances from acting on one target at the same time.
- The system before gave up waiting after 10 minutes, since it waited in memory. A line in the database costs nothing to keep, and a
  person may take days to answer a card.
- An unread answer to an event does not hold the delete. Most conversations of a trigger are never opened, and waiting for them to be
  read would leave the pile as it is. What a person typed is a request of theirs, so its answer is kept until they saw it.
- A later event means that the target is not over after all; the source says so again when it is.

## 4. Consequences

- **`quring_trigger.md`** — PTG-I21 is new; PTG-I14, PTG-I16, PTG-C1 and PTG-C2 name the end path.
- Triggers saved before keep every conversation until their owner sets the end path.
- An event after the delete opens a new conversation, which has none of the old one's context.

## 5. Intended asymmetries / exceptions

- Words the owner types into a running turn of the trigger join that turn, and its answer is not told apart as an answer to them.

## Appendix

### Changelog
- **2026-12-25** — Written.
