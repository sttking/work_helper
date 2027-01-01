# 1aexlc. A conversation moves between orchestrators and carries its context — Decision Record

> Date: 2026-12-24
> Decision: An open conversation moves between the self-run loop, Claude Code and Codex, by the choice of the person who made it or by itself when its own is no longer available. quring hands the next one the conversation so far from its own record.
> Rejected: a setting for what runs the default chat — it makes the default chat differ by engine, which is the thing to remove; converting one engine's transcript or thread into another's — both formats are private to their product and tied to a lease; summarising the conversation with a model at the move — it needs a registered model, costs a call and a wait, and can fail at the moment the person only wanted to go on.
> 영향 도메인: orchestrator_adapter, follow_up_question

## 1. Context

- ADR [zr4exp](zr4exp-a-conversation-runs-on-the-self-run-loop-or-on-an-orchestrator-with-its-own-tools-inside-the-wall.md) fixed a session's orchestrator when it opened, because a transcript or thread belongs to its orchestrator and a switch carried no context.
- A default chat never ends. Fixed at opening, it stayed for good on whatever the deployment's default was that day, and when that orchestrator went away the only way on was a new conversation without the context.
- A person should hardly notice which of the three runs a conversation. Follow-up questions also appeared only after turns of the self-run loop.
- quring already records what every orchestrator says and does as the conversation's entries. The self-run loop did not read the turns of the other two from there.

## 2. Decision

| Decision | Value |
|---|---|
| Who moves it | The person who made the conversation, between turns, among the available orchestrators, from a chip beside the model |
| When it moves by itself | Before a turn, when its orchestrator is not available (AGH-C17); to the one a new conversation would open on; one warning line in the turn; it does not move back by itself |
| What is carried | quring's record: messages for `native`, marked text before the first words for `claude` and `codex` |
| How much for `claude` and `codex` | At most 60,000 characters, newest kept; 8,000 per message, 1,500 per tool result |
| Coming back to one used before | A new record of its own, handed the whole conversation |
| Follow-up questions | Asked of a registered model beside the orchestrator, after the turn has ended |

## 3. Why

- The reason for fixing the orchestrator was that nothing carried the context. quring's own record does, for every engine, so the reason is gone.
- Text before the first words needs nothing from the sidecar, the app-server or the image, and works the same for both products.
- The size is a bound against one message filling the next engine's context; dropping the oldest and saying so is predictable, and the conversation itself stays complete on the screen.
- A temporary limit does not move a conversation: the account pool already continues it, and a move on every limit would change the engine under the person several times a day.

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-I39 is new; AGH-C16, AGH-A8 and AGH-A12 allow the move.
- **`follow_up_question.md`** — FQ-I9 covers conversations Claude Code or Codex runs.

## 5. Intended asymmetries / exceptions

- `native` is given the whole conversation and compacts it itself; `claude` and `codex` are given a bounded part, since quring does not manage their context.
- A move by hand says nothing in the conversation; a move the person did not choose does.

## Appendix

### Changelog
- **2026-12-24** — Written.
