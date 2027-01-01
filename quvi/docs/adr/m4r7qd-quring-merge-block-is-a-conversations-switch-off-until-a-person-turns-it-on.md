# m4r7qd. quring's merge block is a conversation's switch, off until a person turns it on — Decision Record

> Affects: `../spec/sandbox.md` (SBX-I20, SBX-C5) · `../spec/quring_trigger.md` (PTG-I22)

## Context

The GitHub relay beside quring held every quring conversation: merges and default-branch writes were refused for all of them,
set once by the deployment. A person who wanted their agent to merge had no way to say so in the conversation.
The person asked for a switch per conversation (2026-12-25): "모든 대화에서 머지와 기본 브랜치 쓰기가 막힙니다 -> 이것도
철학 위반이네. 스위치 만들고 PR 올려". The console chat already had the same choice (ADR mgbk7q).

## Decision

- The switch belongs to the conversation and to each trigger, and is off unless turned on. A limit does not restrict by default.
- It is changed by talking: `EditMergeBlock` puts up a confirmation card that only a person answers. No screen is added.
- quring says the switch in its answer to the relay (`GET /internal/sessions/{id}`), read on each request, so a change holds
  at once. The relay's own setting is used only when the answer says nothing, so either side may be deployed first.
- Blocking spreads and unblocking does not: sessions and triggers made from a blocked conversation are blocked.

## Consequences

- Conversations and triggers that relied on the deployment-wide block are unblocked once both sides are deployed; an
  unattended watch that must not merge needs its trigger's switch turned on.
- The block holds what goes through the relay. It does not hold a person's own credential on their PC or a remote server.
- A tool of the relay's that merges on the person's answer to a card of its own is not held by the switch: it asks a person each
  time (q-toolbox github-relay ADR a6mxom). The switch is for what the agent does by itself with `gh` and `git`.
