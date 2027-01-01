# v6qe06. A session read by the default chat says what its person was asked and answered, never a secret — Decision Record

> Date: 2026-12-26
> Decision: `ReadSessions` gives with each turn the questions its agent asked on a question card and the answers, cut to a limit.
>   Cards that take a write confirmation or values are not among them, and an answer Codex asked for as secret is recorded as dots.
> Rejected: give the cards that were confirmed too — the values typed there are secrets and what was written stands in the answer;
>   hide a secret when reading only — the record, the screen and a conversation moved to another orchestrator would still hold it.
> 영향 도메인: sub_session · orchestrator_adapter

## 1. Context

`ReadSessions` gave a turn's opening words, the words added and the last answer. A choice the person made on a card in between was in
none of them, so the default chat could not say why a result came out as it did, and could ask the person the same thing again (#12367).
The Agent SDK treats a question and its answer as part of the conversation (https://code.claude.com/docs/en/agent-sdk/user-input).

## 2. Decision

- Each turn carries `asked`: the question and the answer, at most 500 characters each when a session is read and 2,000 when one turn is,
  the newest ten, saying what was cut. A question answered in words has no answer on its card: the words stand among those added.
- Only question cards are read. A value typed on another card is not in the record in the first place.
- Codex may mark a request for input as secret. quring did not read the mark and kept the answer in the record as typed. From now on
  only Codex gets it; the record holds dots.

## 3. Why

The person already saw both on their screen, so reading them shows the default chat nothing its person may not see (SBS-I3). A secret is
different: it was meant for one receiver, and each reader more is one more place it can leak from.

## 4. Consequences

- **`sub_session.md`** — SBS-I4.
- **`orchestrator_adapter.md`** — AGH-C13.
- If one request asks several things and one is secret, the whole answer is recorded as dots.
