# akvdmy. An MCP server's form elicitation is asked as the conversation's question card — Decision Record

> ⚠️ **Partially superseded** (2026-12-06) — a URL elicitation is no longer declined: it is the same card with the server's https link. Everything else here holds.

> Date: 2026-11-27
> Affects: `../spec/claude_agent_harness.md` · `sandbox/agent-session/session-core.mjs` · `sandbox/agent-session/elicitation.mjs`

## 0. Summary / TL;DR

The conversation's agent session hands the Agent SDK an `onElicitation`. A form elicitation is put to the person as the
question card AskUserQuestion already uses (ADR qp0058) — one question per field — and their answers go back as the
form's values. What the card cannot draw is not asked, and the server is told `cancel`.

## 1. Context

- quvi-bot's card-backed tools (`ApplyTrainingRun`, `SetDecisionMethod`, …) ask a person through a form elicitation
  instead of writing; without an answer they write nothing (#1916).
- The session gave the SDK no `onElicitation`, and the SDK declines every elicitation it is not given a handler for, so
  no such tool could be applied from a conversation — the person had to do it in quvi's own screen.
- Whether the client's requests also meet quvi's condition for asking (the 2026-07-28 revision, the capability in each
  request's `_meta`) is measured separately, by the relay's log line (#1918). Without a handler it would not matter.

## 2. Decision

- A form elicitation becomes an AskUserQuestion card, deferred and answered exactly as the model's own question: the
  segment ends, the app shows the card and keeps it on the session, and the `answer` for its id resumes the call.
- Each field is one question. An enum field's options are its values; a free-text field offers "기본값 그대로" and
  "비워 두기", and anything typed under 기타 is its value. The first question carries the server's message.
- The card's limits bound what is asked: string fields only, at most four, each enum of two to four values. Outside
  them, a URL elicitation, or one arriving while a question already waits, the server gets `cancel` (`decline` for a
  URL) and the reason is logged.
- A required field without a valid answer — an enum answered with something not among its values — cancels the whole
  form. A value the person did not give is never sent.

## 3. Alternatives

- **A card of its own, drawn by the app from the schema.** Every field type could be shown, but it is a second question
  path through the app, its storage and its answer routing, for forms whose known shape (quvi's: a decision enum and an
  optional text) the existing card already draws.
- **Answer the elicitation from the model.** The point of the elicitation is that a person decides; the model accepting
  on their behalf would make it a formality.

## 4. Consequences

- A form with more than four fields, a number or boolean field, or an enum of more than four values is cancelled. quvi's
  picks (`pick_<id>`) with more than four choices are among these.
- The card's options show the form's own values (`apply`, `cancel`), not translated labels, so the answer maps back
  without a table.
- A question waiting on an elicitation is lost if the session dies before the answer, as a model's question is; the
  server's request times out and writes nothing.
