# tdmyp0. A dataset's dates change only by declaration; Saved SQL analysis and the period policy are removed — Decision Record

> Date: 2026-11-15
> Decision: A report dataset's dates change only through parameters someone declared (a Data Endpoint's, a person's). A
>   dataset with no declaration runs as its statement, fixed. The Saved SQL analysis node (an LLM that turned date
>   literals into parameters on save, and proposed them in the chip's SQL dialog) and the period policy (ROLLING and
>   EXTENDING modes that moved a fixed dataset's literals to the last data month) are removed. A dataset that had chosen
>   a mode runs its literals as written; its stored mode key is ignored.
> Rejected: keep analysis on save for datasets with no declaration — it guessed intent from one value and held a save for
>   minutes, and every dataset can now be declared where it is made; keep analysis as a proposal in the dialog — it is the
>   same guess, and the person declaring in that dialog writes the place directly; write relative dates into the SQL
>   itself (`CURRENT_DATE`, `MAX(ym)`) — not ANSI, so no node can apply it as one rule (considered 2026-05 and dropped);
>   keep the period policy for datasets that already chose a mode — it keeps a second way to move dates alive for an
>   experiment; freeze each such dataset at the window it last ran — that window is not stored, so freezing would need
>   a customer DB query per dataset at upgrade or one more follow at the first refresh, keeping the follow code; freeze
>   at the current month by the clock — month-end tables would land on an empty month (the case the removed period policy guarded).
> 영향 도메인: report · mcp_server_forward · pipeline · starter_question
> 관계: partially supersedes [k0kwvx](k0kwvx-a-saved-sql-carries-its-parameters-and-analysis-only-proposes.md) (its
>   decision 3 and the parts of decisions 2 and 4 that speak of analysis).

## 1. Context

ADR k0kwvx moved Saved SQL analysis from "the owner of the places" to "a proposal": declarations travel into a report,
and analysis runs only where nothing is declared or a person asks. It kept analysis on save because most report
datasets still started from an AskData answer, a statement with literals and no declarations.

Two things changed since.

- **Every dataset can be declared where it is made.** `CreateDataEndpoint` takes `{{name}}` places and their
  parameters, and an AskData answer that combined loaded tables now returns its Federation SQL, so an outside agent or
  the Orchestrator can declare dates on any answer it turns into a Data Endpoint. The relative date catalog has monthly
  and yearly entries, so "up to now" can be declared (`SERVER_RELATIVE`).
- **Analysis on save cost more than it gave.** On 2026-11-13 a customer saved a report with three Data Endpoints that
  declared nothing; their three analyses ran one after another for 51, 68 and 259 seconds. The screen's call to quvi
  timed out at five minutes and showed a failure while the save completed, so pressing save again made a duplicate. A
  first attempt had ended in an empty response when the third analysis spent its whole output budget on reasoning.

The period policy (issue #1323, 2026-09) answered the same need from the other side: a report authored "up to July
2026" did not get August on refresh, so a fixed dataset could choose a mode that moved its literals to the last month
with data. It kept a second notion of a date that changes — a mode on literals beside the parameters on places — with
its own month detection, probes, banner, choice window, list and three deployment switches.

The reverse case had already been recorded as a defect: on 2026-11-02 a report saved from an Endpoint with no
declaration was copied without analysis and its `ym = '2026-09'` stayed fixed. The fix then was to analyze such
datasets. That fix is what this decision withdraws.

## 2. Decision

1. **Dates change only by declaration.** A dataset's Saved SQL has the places someone declared — copied from a Data
   Endpoint or declared by a person in the chip's SQL dialog — and no others. A dataset with no declaration, including one
   from an Endpoint that declares none, is saved as its statement, fixed. An undeclared `{{…}}` is still a date the server
   computes on every run.
2. **The analysis node is removed.** Saving no longer analyzes, and the chip's SQL dialog no longer offers to find places
   in literals. Its prompts leave the standard context; a deployment's stored rows for them are retired at startup.
3. **The period policy is removed.** Moving a fixed dataset's literals by mode existed for the same reason analysis did —
   to make a statement with literals behave as if it had declared a relative date. The modes, the month detection and
   probes, the banner, the choice window, the [Period policy] list and the switches `reportPeriodBanner`,
   `reportPeriodPrompt` and `reportPeriodPolicyList` go.
4. **Datasets that chose a mode run as written.** Their stored `periodMode` key is ignored, as the period policy's own removal plan had provided; a report that followed the latest months shows the window it was authored with until its dates are declared
   as parameters in the chip's SQL dialog. A deployment's saved switch values are ignored the same way.

## 3. Why

The person or agent who writes a statement knows which literal is meant to change; analysis could only guess from one
value. k0kwvx already chose the writer's declaration wherever one exists. Analysis survived because declaring was not
possible for most datasets; once it is, keeping the guess means paying minutes of a save, an LLM's failure modes and a
second source of places for a case the writer can state directly.

"No declaration means fixed" is the reading a person expects of a SQL statement. The 2026-11-02 case looked like a
defect only because the product promised that literals would be turned into places; without that promise the statement
did what it said. The answer to "my report does not get the new month" is a declared relative date, not a guess.

## 4. Consequences

- **`report.md`** — CR-I2: a dataset with no declaration is saved as its statement, fixed. CR-C4 follows. CR-C9 and
  CR-C10–CR-C26 are removed (their IDs stay empty); CR-C9's catalog rules move to the new CR-C39. CR-C37: the dialog
  declares, nothing proposes. CR-C6: literals stay as written. The States table drops the period modes, the Actions
  table drops `analyze`, `classify`, `follow`, `ask` and `notify`, and the Saved SQL vocabulary names two makers of
  places.
- **`mcp_server_forward.md`** — MSF-IR8: saving a draft copies the endpoint's parameters instead of saving the
  default-filled statement.
- **`pipeline.md`** — the node matrix drops `SQL_BOOKMARK_ANALYZE`.
- **`starter_question.md`** — its catalog reference points to CR-C39.

## 5. Intended asymmetries / exceptions

- A Saved SQL made while saving still analyzed keeps the places analysis proposed, and the dialog still names analysis
  as their maker. Nothing re-derives them.
