# f4tbx8. Reports and dashboards become Quvi Apps, converted by their owners as themselves

> Date: 2026-12-17
> Decision: after the quvi platform takes over, there is no report or dashboard kind. Everything made as one is a Quvi App, and a dashboard a person starred is the app that opens when they sign in. Each owner converts their own reports when they sign in, under their own rights; the original is not deleted.
> Rejected: a batch job that converts every report in the owner's name — it would run each owner's Saved SQL and make their Data Endpoints under rights nobody holds at that moment (continuous authorization); a separate report kind kept beside apps — two sharing models, two ways to open at sign-in, and a report is already a view over named data, which is what an app is.

Affected specs: `quvi_app.md` (QAP-I10–I12, QAP-C5, QAP-C6) and `ui_glossary.md`. The sharing rules the apps keep are the report's (CR-I7, CR-I26, CR-I27, CR-A2).

## How the move works

- One report becomes one app. The view files go into the bundle unchanged; each dataset's Saved SQL becomes a Data Endpoint the owner owns, and the manifest declares the tool that calls it. The shared kit answers the report document's old calls (dataset read, refresh, screen parameters, the write the document embeds, the look) so a customer's HTML is not rewritten. It answers no call a report document never made.
- The report definition is read through the data surface's standard export; the agent never reads quvi-data's tables.
- A report set as the dashboard is converted first and starred.
- Sharing, folders and saved definitions carry to the app's same concepts. The original stays until the owner has opened the converted app and asks for it to go; each report gets a noted outcome (converted, failed, skipped) with a reason. A failed conversion leaves no half-made app or endpoint.

## What this record does not settle

Stored snapshots, embedded writes, file export and slides and refresh without asking, owners who never sign in, the Data Endpoint count per owner (50) against datasets per report, and a name for the starred app are open; they are carried on the issue and its PR until the product owner rules.
