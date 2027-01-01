# d27zxt. An Ask Order keeps whom agents ask, in which order, and how long each is waited for — Decision Record

> Date: 2026-12-27
> Decision: quring keeps named Ask Orders: steps of people or a Group, each with its own wait and what the wait counts. Holders of `quring.ask-order.manage` make them in conversation. Approving an Ask Order on its card approves every ask by it. The wait, what it counts, the working hours and whose agents may ask have no product default: an Ask Order without them is not saved.
> Rejected: a press by the asking person at each ask — work at night or by a trigger stops at it; a product default of four working hours, with deployment-wide working hours — how long an answer can wait differs by work, and a filled-in value passes for one somebody chose; letting anyone make one — being named brings others' work to a person; keeping the order in each server that needs it — every server would build its own waiting, reminding and passing on, and every person asked would have to set up a trigger for each; letting the agent pick the people — the approval would no longer cover whom it reaches.
> 영향 도메인: ask_order, quring_identity, audit_log, ui_glossary

## 1. Context

- Agents reach a point where only a person's answer will do: which of two designs to take, whether a shared definition may change, what a code means. Whom to turn to, and who is next, is known in advance.
- Today an agent sends a message, pressed by its person each time (MSG-I23), or a server hands the work to people who each set up a trigger for it (PTG-I1).

## 2. Decision

1. **One Ask Order per kind of work**, chosen by the agent by name. It holds the order; the agent cannot change it.
2. **The approval of the Ask Order is the approval of its asks.** Its card shows everyone it reaches (ASK-I2).
3. **The maker says what differs by work** (ASK-I1): each step's wait, whether only working hours count, those hours, and the askers. What is missing is named, so the agent asks.
4. **When the next step is asked, the earlier people can still answer.** The first answer ends it.
5. **This is built in parts**: the Ask Orders first, then asking by them.

## 3. Why

- The same order is needed for deciding on a design, for a complaint about an answer, and for a question to someone who knows. One place for it keeps the waiting and the record the same.
- A default wait is the one value nobody would look at until somebody waited too long, or was passed over too soon.

## 4. Consequences

- **`ask_order.md`** — new.
- **`quring_identity.md`** — PID-I16 names the Permission.
- **`audit_log.md`** — AU-C11 row 1 counts a change of an Ask Order as an Edit.
- **`ui_glossary.md`** — Ask Order.

## 5. Intended asymmetries / exceptions

- The time zone of the working hours falls back to the maker's own: it says where people are, not how the work goes, and the card shows it.
- MSG-I23 stands for messages: they speak in the person's name. An ask says an agent asks.

## Appendix

### Changelog
- **2026-12-27** — Written.
