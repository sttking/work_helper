# k3nq7w. A reply naming an unread machine is sent back to the agent, not withheld — Decision Record

> Date: 2026-11-12
> Affects: `../spec/console_chat.md` (I30a) · `../spec/chat_delivery.md` (I13) · `../spec/claude_agent_harness.md` (I19) · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · [qgbhf3](qgbhf3-the-infra-reads-gain-node-telemetry-and-a-reply-naming-an-unread-machine-is-withheld.md) · [6u0tla](6u0tla-a-conversation-that-has-read-the-fleet-keeps-its-turns-checked.md)

## 0. Summary / TL;DR

When a conversation turn's answer names a machine the conversation's fleet reads did not return, the app no longer
replaces the answer with a fixed sentence. It tells the agent, in the same session, which names those are and what it
can do about them, and the agent writes the answer again; that rewrite is the turn's answer and goes out as written.
A question card that names such a machine is asked as written. Nothing is withheld any more.

## 1. Context

- 2026-11-12, in one conversation two answers about `q-play-sandbox`'s memory were replaced by the fixed sentence ("답을
  보여 드리지 못했어요 …"). The log names what failed: `rejected=java` — a process name in backticks, read as a machine.
  The person got neither answer, and the sentence did not say which name; finding it took the production log.
- What was withheld was text. Nothing runs from an answer, so there is nothing irreversible to stop; what the check can
  catch is a wrong claim, and the agent is the one able to correct it.
- The person who decides asked for the usual shape of a tool's answer: say where the problem is and let the agent fix
  it — not stop the conversation's answer, and not stop it after some number of failed tries (2026-11-12).
- [qgbhf3](qgbhf3-the-infra-reads-gain-node-telemetry-and-a-reply-naming-an-unread-machine-is-withheld.md) §2.1 chose withholding over a rewrite (both offered by #1115); [6u0tla](6u0tla-a-conversation-that-has-read-the-fleet-keeps-its-turns-checked.md) measured that checking
  every later turn would withhold 8.7% of turns in coding-heavy transcripts, which is why it narrowed the scope. A
  withheld answer cannot be cleared by the person short of a new conversation.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) An answer that names an unread machine | Sent back to the agent once, in the same session, with the names and what it can do (write it so it does not read as a machine, read it, or say there is no reading); the rewrite is the turn's answer | decided 2026-11-12 | The agent can correct a wrong claim, and a false positive costs one more segment instead of the whole answer |
| (2) The rewrite | Goes out as written — not checked again | decided 2026-11-12 | Once told, a name the agent keeps is its judgement (a name from another read, from the person); a second check would need a stopping rule and would withhold again |
| (3) What is not kept | The rejected answer, and words between tool calls that named such a machine | implementation | They are what the agent replaced |
| (4) The check while the answer streams | Unchanged until the answer is sent back ([qgbhf3](qgbhf3-the-infra-reads-gain-node-telemetry-and-a-reply-naming-an-unread-machine-is-withheld.md) §2.7, [6u0tla](6u0tla-a-conversation-that-has-read-the-fleet-keeps-its-turns-checked.md)): the person never sees a failing clause; the rewrite streams unguarded | implementation | The rejected answer is replaced before anyone reads it |
| (5) A question card that names one | Asked as written | decided 2026-11-12 | The waiting call cannot carry a note back, and withholding it stopped the whole turn |
| (6) A turn the app could not send back (a watch's turn after background work) | Goes out as written; the names are logged | implementation | There is no segment of the turn left to run |

## 3. Alternatives

- **Withhold, as before.** Measured cost above; the person sees nothing and cannot tell why.
- **Withhold, naming the failing word.** Fixes the diagnosis, not the lost answer.
- **Check the rewrite again, up to N tries, then withhold.** N is a number nobody can ground, and the last step is the
  same lost answer.

## 4. Consequences

- A wrong machine claim the agent keeps after being told reaches the person. #1115's "block it" is not held any more.
- A rejected answer costs one more model segment in that turn.
- The fixed sentence is gone from the turn texts.
