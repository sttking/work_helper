# rtt4tm. An interrupted turn is not continued; the next turn continues its conversation — Decision Record

> Date: 2026-11-18
> Decision: A turn whose execution died, like a turn the person stopped, keeps its conversation up to its last finished step
> and stays ended. The next turn of the session continues that conversation. A person no longer continues the cut-off turn
> itself by naming its workflowId; ADR m3q8xd is withdrawn.
> Rejected: keeping m3q8xd beside the kept conversation — continuing the cut-off turn after a later turn has continued its
> conversation rewrites a conversation that later turn was built on, so the session no longer has one line; continuing a
> named cut-off turn after the end of the session's latest conversation — two ways to do the same thing, where a new question
> already does it.
> 영향 도메인: conversation, nl2sql_runtime

## 1. Context

ADR m3q8xd let a person continue a turn whose execution died by naming its workflowId: the turn was claimed back and
carried on from the conversation saved at its last finished step. #4964 then made such a turn keep that conversation for
the next turn, as a completed or stopped turn does.

With both, a session can split. The next question continues the cut-off turn's conversation; if the person then names the
cut-off turn, it carries on from its own saved state, without the later question, and on ending rewrites the conversation
the later question was continued from. The turn after that is rebuilt from a conversation nobody sent.

## 2. Decision

1. A turn cut off by a dead execution is ended by the orphan cleanup (CV-A6) and keeps the SQL agent's conversation saved
   at its last finished step (NR-I12). It is not continued.
2. The next turn of the session continues that conversation, as it continues a completed, failed or stopped turn's.
3. Naming a cut-off turn's workflowId is a new turn, and a workflowId already used is refused (CV-A3).
4. The carrying on of entries nobody watches (ADR w4c7bn, CV-A9) is unchanged.

## 3. Why

- An agent session is one line: interrupted work stays as past context and the next message continues after it. The coding
  agents compared (OpenCode, Claude Code) work this way — neither reopens a past turn and rewrites it in place.
- Once the cut-off turn keeps its conversation, a new question already continues from where it stopped, with the person's
  words last. Naming the turn adds nothing but a second path that can fork the line.
- What m3q8xd gave up to replay — the work up to the cut — is now kept by the conversation, so the reason for it is gone.

## 4. Consequences

- **`conversation.md`** — CV-A10 is removed and its ID stays empty; CV-A4, CV-A5 and CV-A6 no longer point to it. CV-A5
  says an ended turn's conversation is continued, CV-A6 that the cleanup keeps it, CV-I6 which agents' conversations a
  stopped or dead turn keeps.
- **`nl2sql_runtime.md`** — NR-I12 and NR-I18 cover stopped and dead turns.
- ADR 0173's "an ended turn is not continued" holds again for every ended turn.

## Appendix

### Changelog
- **2026-11-18** — Written.
