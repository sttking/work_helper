# c6ws2k. Survey is a QuviBot skill, not a separate run with its own settings — Decision Record

> Date: 2026-10-31
> Decision: Survey becomes a **Product skill of QuviBot** plus the `OpenQuestion` tool on the QuviBot node. It runs in
>   an ordinary QuviBot turn, as the person the turn runs as, on that turn's Branch (on main the first write forks
>   one). QuviBot keeps its edit tools: what the values settle it edits on the Branch, what they do not it asks — the
>   operator in the conversation with `AskUserQuestion`, anyone else with a Question. Unattended Survey is a
>   Conversation Trigger opening a QuviBot turn on a Branch the Trigger names. The Survey page, its settings, its
>   `SURVEY` node and prompt, its tick and lease, its execution account and its `survey` audit actor are removed.
> Rejected: keeping the Survey page as a thin launcher — a screen that only starts a QuviBot turn is a second door to
>   the same write (UX-C1); keeping Survey read-only — the doubts the values settle (a description that names values
>   the column does not hold, a dead column) would become Questions that cost a person's attention for nothing;
>   letting `OpenQuestion` carry a per-Universe cap setting — a setting needs a screen, and the decision was to have
>   none; renaming the persisted names (`SURVEY_ANSWER`, the text store `SURVEY` slot, the `survey-answer-` run id) —
>   existing rows would stop matching and answers already run would run again.
> 영향 도메인: survey, issue, pipeline, sql_execution, audit_log, ui_glossary
> Relation: partially supersedes ADR [q8sv3r](q8sv3r-quvibot-survey-measures-the-semantic-layer-and-asks-what-the-data-cannot-settle.md)
>   (decisions 1, 5, 6, 7). Unattended runs rest on the Conversation Trigger opening a QuviBot turn, being added in a
>   separate change (`feat/trigger-opens-quvibot`).

## 1. Context

ADR q8sv3r added Survey as an unattended QuviBot run: a `SURVEY` node with read tools, ExecuteSql and `OpenQuestion`
but no edit tool, started by its own tick at a daily time or on [Run now], bounded by per-run table and SQL limits,
running as the Universe Admin who last saved its settings, with a page (Coverage, Runs, Settings) in the Context group.

The owner rejected the shape after it merged: Survey is just something QuviBot can do — why does it need a settings
screen? Every piece of the separate machinery restated something QuviBot or the Conversation Trigger already had: an
identity (the person in the conversation, or the Trigger's execution account), a schedule (the Trigger's), a Branch
rule (QuviBot's), a prompt (QuviBot's, plus a skill), a place to see what ran (Traces). And it could only measure
main, so it could not check an imported Branch before merge — where a wrong definition is cheapest to catch.

## 2. Decision

1. **Survey is a Product skill and one tool.** The skill (QuviBot, BOT pipeline) lays out how to measure a table with
   aggregate SQL, what doubts to look for, and how to route each one. `OpenQuestion` is linked on the QuviBot node by
   default (Deferred, in the Issue group). Existing deployments link it on the Pipeline screen, like any new QuviBot
   tool (BOT-I6).
2. **It runs where QuviBot runs.** As the person the turn runs as, on the turn's Branch, with QuviBot's ExecuteSql gate.
   No node, prompt, settings, page, tick, lease or execution account of its own (SUR-I8).
3. **QuviBot keeps its edit tools.** What the values settle it edits on the Branch; what they do not, it asks the
   operator in the conversation (`AskUserQuestion`) when that person can answer, and opens a Question for what
   someone else must answer or when no one is in the turn (SUR-I9). Edits land on a Branch, never main; a person
   merges.
4. **The Question rules move into the tool.** A target already asked — waiting, answered or closed as wrong — is
   refused with its number and answer, read from the stored Questions rather than a per-run list (SUR-I4). The
   waiting-Question cap is a deployment property (`quvi.issue.open-question-cap`, default 10, 1–100), not a Universe
   setting (SUR-I3). Evidence keeps at most 20 rows (SUR-C3).
5. **A Question is opened by the person QuviBot works for**, recorded via QuviBot, with source `QUVI_BOT` and the
   turn's workflowId. Questions opened by the old run keep rendering as "QuviBot Survey".
6. **Unattended Survey is a Conversation Trigger opening a QuviBot turn** on the Branch the Trigger names, as the
   Trigger's execution account.
7. **What stays from q8sv3r**: the Question form of Issue (decision 3) and the answer run (decision 4). The answerer's
   remembered Branch keeps its text store slot (`SURVEY`, `"{universeId}:{userId}"`/`branch`) so pointers already
   stored keep working; the slot's owner moves to the Issue area. The run id prefix `survey-answer-` and the workflow
   type `SURVEY_ANSWER` stay, because the run id is how an answer is known to have run.

## 3. Why

The separate run was born of a reading of ADR 0106 §3: an autonomous proposal must not judge what lies outside the
workspace, so the unattended run was made unable to edit. That reading still holds — but the unattended part was
never the point. In a conversation, a person stands behind every edit (it lands on their Branch and they merge it),
and without a person the Trigger's execution account does, exactly as for any other turn a Trigger opens. What the
values settle is inside the workspace; making a person answer it as a Question spent the scarce thing (attention) on
what needed none.

Removing the settings removes the questions they raised — whose permission runs the SQL, what happens when the saver
leaves, when catching up after downtime floods the queue. Each already has an answer one level up, in QuviBot or in
the Trigger. And Survey now runs on any Branch, so an import is measured before it is merged.

## 4. Consequences

- **`survey.md`** — rewritten. Kept: SUR-I3 (cap, now in the tool and a deployment property), SUR-I4 (no re-ask,
  read from stored Questions), SUR-A2 (Query Guard does not gate it). New: SUR-I8 (nothing of its own but a skill and
  a tool), SUR-I9 (edit what the values settle, ask whoever can answer), SUR-C3 (`OpenQuestion`'s contract). Retired,
  their IDs left empty and not reused: SUR-I1 (last saver), SUR-I2 (schedule), SUR-I5 (table order), SUR-I6 (reads
  and edits nothing), SUR-I7 (run record), SUR-C1 (settings), SUR-C2 (the page), SUR-A1 (one setting per Universe).
- **`issue.md`** — ISS-I9: QuviBot opens a Question as the person it works for; ISS-I11: the remembered Branch is the
  one QuviBot last edited from that person's answers.
- **`pipeline.md`** — the `SURVEY` node is gone from the NodeType table and the tool-calling lists. Deployed node rows
  of that name are skipped on read (PL-I12).
- **`sql_execution.md`** — Survey has no SX-I9 row of its own: its SQL is a QuviBot turn's.
- **`audit_log.md`** — the `survey` actor is gone; Survey's tool calls are a conversation's.
- **`ui_glossary.md`** — `Survey` is a QuviBot Product skill; Questions are opened by QuviBot.

## 5. Intended asymmetries / exceptions

- **Leftovers in deployed databases are left alone.** The lease row `survey` (id 7) stays and the id is not reused;
  Survey's settings and coverage in the text store `SURVEY` slot are read by nothing and removed when the Universe is
  dissolved; the `survey` seed prompt is deactivated at boot like any seed prompt the manifest dropped. No changeset.

## Appendix

### Changelog
- **2026-10-31** — Written from 김하정's decisions: Survey is a QuviBot capability, so it needs no settings screen;
  QuviBot keeps its edit tools; the Question rules live in the tool; unattended runs are Conversation Trigger turns.
