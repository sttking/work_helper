# p2jc5g. The default chat asks its offers on a card too, and asks back only when it is unclear what an answer is for — Decision Record

> Date: 2026-12-26
> Decision: the default chat's agent asks an offer it adds after a result ("shall I file an issue for it?") with its question tool, as
>   it asks what it needs decided. When the person's words could answer more than one question and the wrong one would matter, it asks
>   once which they mean.
> Rejected: ask back whenever two questions are open — most answers say what they are for, and a person asked twice stops answering;
>   a reply button that ties words to a message — a screen of its own for what the card already does; close or hold the cards of
>   questions no turn waits on when words come — a change to how they are answered (AGH-I11), to be looked at if it proves a problem.
> 영향 도메인: sub_session

## 1. Context

Several pieces of work report into one conversation. The agent ended a report with an offer in words, another report came in between
with a question of its own, and the person's answer stood under the second (#12406). ADR h4c7dq had put what the agent *needs* decided
on a card; an offer after the work is done was not clearly part of that. A question that no turn waits on is closed by whatever the
person says next, so words can still be taken for the wrong answer.

LangGraph ties each answer to the id of the interrupt it resumes (https://docs.langchain.com/oss/python/langgraph/interrupts), and
Claude Code's agent view lets a person answer a background session's question in its own row (https://code.claude.com/docs/en/agent-view).
A card is quring's form of the same tie.

## 2. Decision

Two rules in the default chat's instructions, and nothing in the code that carries answers. The second is bounded on both sides: ask
once, and only when the words and what was said last leave it open.

## 3. Why

An answer given on a card cannot be read as the answer to something else. Words can, and only the agent sees when they do.

## 4. Consequences

- **`sub_session.md`** — SBS-C7.
- A turn does not end while its card waits, and results of other work are told between turns (SBS-I10). An offer left unanswered holds
  them back until the person answers or says anything, so the instructions tell the agent to leave out an offer the person would not miss.
