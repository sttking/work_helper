# p3qm8x. The speaker is the only identity — the Claude account email is not one — Decision Record

> Date: 2026-12-09
> Affects: `../spec/claude_agent_harness.md` (the in-wall conversation's env) · `sandbox/agent-session/turn-options.mjs` · `server/resources/issue/context.{projects,watcher}.md`

## 0. Summary / TL;DR

The system prompt's speaker line now says that an email address shown elsewhere in the model's context is the Claude account
the app lends the turn, not the speaker. The issue agent's contexts for a repository it only reports on name "the speaker
named in your system prompt" instead of "the person this conversation belongs to".

## 1. Context

Claude Code puts the email of the logged-in Claude account into the model's context as the user's. A conversation runs on a
slot, a Claude account of one of the people of the company, bound to the session when its first turn is given one — so
that email is the slot owner's, whoever the conversation is for. On 2026-12-08 two projects issue conversations of the CTO
(`projects#1066`, `projects#935`) ran on the slot of a developer, and their answers named him as the one with something to
do, or the one a comment was addressed to, instead of the CTO whose conversation it was. The same mismatch is visible in
any conversation: the speaker line says one person and the account email another.

The report-only context written for projects the same day said "the person this conversation belongs
to" without naming anyone. Before it, the instruction said "the CTO", and an answer read named him correctly.

## 2. Decision

- The speaker line carries one sentence more: an email address shown elsewhere in the context is the Claude account the app
  lends this turn, not this person. Every conversation is told it, since every conversation has a slot.
- The contexts of the issue agent's report-only conversations say whom they serve by pointing at that line.
- Nothing is removed from the context: the account email is Claude Code's, and the app does not set it.

## 3. Alternatives

- **Name the person in each prompt.** Each prompt would then carry what the speaker line already says, and the next prompt
  would forget it. Not chosen.
- **Stop Claude Code showing the email.** Not found a setting for it; to be looked for.

## 4. Consequences

- A model may still weigh the account email beside the speaker line; the sentence makes the right reading explicit, and
  whether it holds is seen in the answers, not here.
