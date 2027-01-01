# rxyybj. A Universe sets Masking Exceptions per admin screen group and role — Decision Record

> Date: 2026-11-13
> Decision: Besides each column's Masking ("who" and "how far"), a Universe keeps one table of Masking Exceptions:
>   for each admin screen group (the places outside the chat workspace that show SQL results, grouped by the roles
>   that open them) and each role that opens it, pass original or mask. No exception means today's behavior.
>   Chat-side places take no exception.
> Rejected: exceptions per Element — the answer is the same for every masked column, so each column would repeat the
>   same table; turning Masking off on admin screens — it overrides the "every account, operators included" a deployment
>   chose, and Semantic Layer levels and Auditor open the same screens with the customer verdict; exceptions keyed by
>   screen alone — customers reach admin screens, the leak ADR 0157 split by role to avoid; fixing the Agent Test live
>   path on the two-verdict model first (PR #3159) — the same exit would be rewritten for the new verdict.
> 영향 도메인: display_masking, ui_glossary
> Relation: builds on ADR [0157](0157-masking-is-decided-by-who-looks.md) (the role decides) and
>   [p3aeqk](p3aeqk-masking-asks-who-and-how-far-hide-on-screens.md) (who and how far). Both still hold; an exception
>   only replaces the role's default on one admin screen group.

## 1. Context

Masking is set per column with two questions, who (customer accounts only / every account) and how far (screens
only / records and logs too), and the viewer's role picks between two verdicts: operator (System Admin, Universe
Admin) or customer (anyone else). The same verdict holds on every screen.

A review finding showed the Agent Test grading screen sending a running case's results unmasked while the reopened
results were masked (PR #3159). Reviewing that fix raised the larger question: what may each role see on admin
screens at all. Two facts came out of surveying every admin place that shows SQL results:

- the admin console is opened by System Admin, Universe Admin, every Semantic Layer level and Auditor, so most people
  on "admin screens" get the customer verdict today;
- the places fall into a few groups by who opens them (the console, Code Mapping collection for Maintainer only,
  places for operators only, where only Trace's session conversation shows text, already masked as its asker
  saw it).

The requirement: Masking must be set finely, including how far a value shows and whether admin screens mask it, with
every admin place that shows SQL results as a point of choice, and places with the same audience grouped.

## 2. Decision

- A Universe keeps one Masking Exception table: rows are admin screen groups, columns the roles that open each group,
  each cell default / pass original / mask. It is not kept per Element.
- Roles add up: a person sees the original when any of their roles that opens the group passes it.
- A pass original exception cannot restore what was written masked; there the role's default applies.
- Exceptions belong to the Universe, not a Version, and apply from the next read.
- Pass original reaches every Masking state, Hide from everyone included: the System Admin who sets it chose to widen
  who sees, and Hide from everyone rows are encrypted, not lost.
- Only System Admin writes the table, as with Test Profiles: it claims who may see other people's values.
- QuviBot tools are one place on every channel, console or MCP: the same tool shows the same thing.
- Where what is shown is also written to a persisted record — a QuviBot tool's result becomes the agent's
  conversation, a running Agent Test case its progress record — pass original falls back to the role's default and mask
  still masks. The original then shows when the stored Agent Test result is reopened.
- Chat-side places (conversation answer, table preview and SQL editor, Saved SQL, reports, MCP data surface) take no
  exception.
- Grading, the agent and what is written to persisted records do not change.

## 3. Why

The column settings answer what the value is; the exception answers who looks where. Mixing the second into every
Element would make each sensitive column carry the same matrix, and drift between columns would be invisible. Keying by
group **and** role keeps ADR 0157's guard, since the group's audience is known and a role, not the screen, decides.

## 4. Consequences

- **`display_masking.md`** — Vocabulary gains admin screen group and Masking Exception; DM-O13 holds the rule and the
  groups; DM-O2 points to it; DM-O8 states that a running case and its reopened result mask the same, but for a pass
  original exception, which shows only on reopening.
- **`ui_glossary.md`** — Masking Exception.

## Appendix

### Changelog
- **2026-11-13** — Written.
