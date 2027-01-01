# m3q8xd. A person continues an interrupted NL2SQL turn by naming it — Decision Record

⚠️ **Superseded by ADR [rtt4tm](rtt4tm-an-interrupted-turn-is-not-continued-the-next-turn-continues-its-conversation.md)** (2026-11-18) — a cut-off turn is not continued; it keeps its conversation and the next turn continues it.

> Date: 2026-11-17
> Decision: A person who owns an NL2SQL turn whose execution died (still ACTIVE with its owner gone, or ERROR because it was
> cleaned up as an orphan) continues it by naming its workflowId in the next request. It carries on from the conversation
> saved at its last finished step with the request's words added, under the request's identity and attributes. Nothing is
> continued without being named.
> Rejected: continuing the previous turn when the next utterance looks like a retry — it reads human words to guess and
> absorbs a new question into an old turn (ADR 0173); the system carrying the turn on by itself after a restart — the access
> attributes of a request are never stored, so there is nobody to take them from; reopening every ERROR turn — a turn that
> failed by itself would be run again into the same failure.
> 영향 도메인: conversation

## 1. Context

ADR 0082 let a failed or orphan turn continue from its last finished node, found by the person's next utterance; ADR 0173
removed it because deciding "is this a retry" from words is a guess, fits no program caller and split the rules by channel.
ADR w4c7bn then carried on workflows of entries nobody watches. What was left: a person whose turn was cut by a restart still
began again from the replayed SQL, although the saved state of every node holds the conversation up to the cut.

A resume of a WAITING turn already shows how a person's request carries a turn on: the request names the workflowId, and its
identity and access attributes replace what the turn had. The attributes of a request are never stored, so no part of the
system can continue the turn without such a request.

## 2. Decision

1. A request that names a turn the caller owns, of the NL2SQL entry, continues it when the turn is ACTIVE with its owner gone,
   or ERROR and marked as cut off by the orphan cleanup; its last finished step is within the age limit and it was carried on
   fewer than twice. The cleanup marks the turns it ends; failures that ended a turn by themselves carry no mark.
2. The turn is taken over (ACTIVE) or claimed back (ERROR) conditionally, and carried on from the conversation saved at its
   last finished step, with the request's words added as the last message. The table selection runs again with that
   conversation; the SQL agent continues from it.
3. A turn that cannot be carried on is refused with the reason and left as it was.
4. The switch and the limits are the ones of w4c7bn (`quvi.workflow-resume.*`).

## 3. Why

- The explicit naming is the same act as the answer to an ask-back, so the rule is the one CV-A4 already holds; what 0173
  removed was the guess, not the carrying on.
- The saved state of a node already holds the conversation and tool history, so nothing new is stored beyond a mark and the
  count.
- The attributes come with the request, which keeps access shaping what the person holds now, not what they held when the
  turn started.

## 4. Consequences

- **`conversation.md`** — CV-A10 holds the rule; CV-A4, CV-A5 and CV-A6 point to it and CV-A5 names its exception.
- ADR 0173's "an ended turn is not continued" no longer holds for an ERROR turn cut off by the cleanup and named by its owner;
  the rest stands.

## Appendix

### Changelog
- **2026-11-17** — Written.
