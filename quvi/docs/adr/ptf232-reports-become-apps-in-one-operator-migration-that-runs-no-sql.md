# ptf232. Reports become Quvi Apps in one migration the operator runs, which reads the tables and runs no SQL

> Date: 2026-12-19
> Decision: Moving every report to its owner's Quvi App is a one-time data migration the deployment's operator runs on the server: it reads the report tables directly and writes the apps and the Data Endpoint rows, as the owner, with no sign-in, no click, no model and no agent tool. It runs no SQL while it moves. It lists what it would do first (dry run), is safe to run again, never changes a report, and gives every report one result line.
> Rejected: Each owner converts at sign-in through the data surface (ADR f4tbx8's way, then a window or a conversation with agent tools) — it needs the owner's consent grant, so an owner who never signs in is never moved; it runs each dataset's Saved SQL once to make a Data Endpoint, which a move has no reason to do; and an agent tool or a click for a one-time conversion adds a model's choices or a person's presence to a result that must be the same every time. A batch job that creates Data Endpoints through the data surface in the operator's name — it would run every owner's SQL under rights nobody holds at that moment, the reason f4tbx8 rejected a batch job.
> Related: ADR f4tbx8 (reports and dashboards become Quvi Apps; this settles how)

Affected specs: `quvi_app.md` (QAP-C11, QAP-C12), `quring_identity.md` (PID-A1, a new PID-A6).

## 1. Context

ADR f4tbx8 had each owner convert their own reports when they sign in, under their own rights, and rejected a batch job. Its reason was that making a Data Endpoint through the data surface runs the dataset's Saved SQL once, as whoever makes it, so a batch would run every owner's SQL under rights nobody holds then. That is a property of making a Data Endpoint through the API, not of the data: a report and a Quvi App are both rows, a Data Endpoint is a row (a Saved SQL row marked as an endpoint, with its question), and the rights that matter are checked each time an app is opened, as the person opening it — not when the rows are written.

Trying the sign-in way on a shared deployment showed its cost: a conversation with a model that was not there, an agent tool's name on the person's screen, and, underneath, that the data surface answers only for a person who has consented to quring, so a report whose owner never will could not move.

## 2. Decision

- The move is a job of the server, run once by the operator and again when new reports appear. It reads quvi-data's report tables and the Saved SQL they hold directly; it is the one place besides PID-A1's and PID-A5's that names those tables for this, and the report tables are read only.
- For each report it makes the owner's Quvi App as QAP-C11 and QAP-C12 say (bundle, sharing, folder, star, saved definitions, auto refresh), and for each dataset writes the Data Endpoint row from the dataset's Saved SQL as it is stored. It runs no SQL; what only a run can tell (a dataset with no stored statement, a statement that changes data) is not guessed — that report is skipped or the dataset left out, and the result line says so.
- A dry run lists every report with what would be made and why a report cannot move, and writes nothing. A run writes; running again changes nothing for a report already moved, makes what is missing and moves a report that has appeared since.
- No part of the move is an agent tool, a conversation, a notice or a click. The agent tool that deleted a moved report's original stays: it is not a move.

## 3. Why

A one-time conversion is deterministic data work. Doing it where the data is, as the server, gives the same result on every deployment, needs nobody to be present, and keeps the original reports untouched so the move can be checked and redone. The reason f4tbx8 gave against a batch no longer applies once nothing runs.

## 4. Consequences

- **`quvi_app.md`** — QAP-C11 reads the definition from the tables and makes Data Endpoint rows instead of calling the data surface as the owner; QAP-C12 is the migration, not a person's request.
- **`quring_identity.md`** — a new PID-A6 names the report and Saved SQL tables read, and the Data Endpoint rows written, by this migration, beside PID-A1 and PID-A5.
- The sign-in notice, its window and the agent tools that listed and moved reports are gone.

## 5. Intended asymmetries / exceptions

quring otherwise reads no quvi-data table beyond PID-A1's; the migration is the exception, for the reason in section 1, and only while it runs. A Data Endpoint row it writes is the same row quvi-data writes for one made through the data surface, so quvi-data lists, calls, shares and deletes it as any other.

## Appendix

### Changelog
- **2026-12-19** — Written.
