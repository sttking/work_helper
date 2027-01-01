# k0kwvx. A Saved SQL carries its parameters into the report, and analysis only proposes — Decision Record

⚠️ **Partially superseded by ADR [tdmyp0](tdmyp0-a-dataset-s-dates-change-only-by-declaration-and-saved-sql-analysis-is-removed.md)** (2026-11-15) — §2 decision 3 (analysis on save and in the dialog), the analysis fallback in decision 2 and "proposed by analysis" in decision 4, and the second paragraph of §3 ("Analysis keeps a role…"): Saved SQL analysis is removed, and a dataset with no declaration is saved as its statement, fixed. Decisions 1, 2 (copying declarations), 4 (the dialog reads and edits the template and its parameters) and 5 remain; the catalog rules that decision 5 and §4 call CR-C9 now live in CR-C39 (CR-C9 is removed).

> Date: 2026-11-01
> Decision: Every Saved SQL is a SQL template with `{{name}}` places plus their parameters (name, type, default,
>   accepted values). Saving a draft copies a Data Endpoint's parameters into the report's Saved SQL instead of
>   analyzing the default-filled statement. Saved SQL analysis runs only where no parameter is declared, or when a person
>   asks for it, and then only proposes. The chip's SQL dialog reads and edits the template and its parameters.
> Rejected: teach the analysis `STRING_ENUM` — it reads intent back from one literal, and the accepted values are not in
>   it; keep the dialog date-only and add another place for list values — two models of one thing; register "Parameter"
>   in the glossary — Korean screens would have to show the English word for a general term.
> 영향 도메인: custom_report · mcp_server_forward · sql_eval
> 관계: extends decision 1 of [k7pq2w](k7pq2w-a-data-endpoint-holds-stored-sql-and-takes-parameters.md) (the caller marks
>   the places) from Data Endpoints to reports, and replaces its decision 8 for drafts (default-filled statements). Builds on
>   [f8yi9c](f8yi9c-canvas-draft-binds-its-data-endpoints-as-report-datasets.md). Issue #2598.

## 1. Context

ADR k7pq2w let a Data Endpoint hold its SQL in a Saved SQL with places the caller declares, including `STRING_ENUM`.
The report side kept the older model: a report's Saved SQL gets its places from Saved SQL analysis, an LLM that finds
date literals in a statement and turns them into `SERVER_RELATIVE`, `DATE` or `DATE_RANGE`.

The two models meet when the Orchestrator draws a page from Data Endpoints and a person saves it, and they do not fit:

- `OpenInCanvas` hands the draft the endpoint's statement **with the defaults filled in**, and saving analyzes that
  statement from scratch. A `STRING_ENUM` becomes a fixed literal, and a declared date may come back as a different kind
  of place (a fixed period read as "last month", or the reverse). The draft's dataset carries the endpoint id, but the save
  does not read it.
- The chip's SQL dialog shows the executed statement and, under it, the template only as its difference from that
  statement (*SQL template (with slots filled in at run time)*). It does not show a place's type, default or accepted
  values, nor tell a place the server computes from one a caller may change, nor who made a place. Editing changes the
  executed statement, cuts the Saved SQL off and analyzes again on save, so a `STRING_ENUM` would be lost there too —
  today only hidden because none reaches a report.
- One thing has two names: "format field" in `custom_report.md` and the screens' code, `parameters` on the data surface.

## 2. Decision

1. **One model, one name.** A Saved SQL is a template with `{{name}}` places and their **parameters** — name, type,
   default and accepted values — whoever made it: a report, the DB screen or a Data Endpoint. The types stay the four of
   CR-I3. "Format field" leaves the spec prose; code identifiers keep their names. "Parameter" is the general word, not a
   glossary term: screens write it in each language (`파라미터`, `parameter`).
2. **Declarations travel.** When a saved draft's dataset came from a Data Endpoint that has a Saved SQL, the save copies
   that template and those parameters into the report's new Saved SQL and does not analyze. An endpoint without a Saved
   SQL (made before k7pq2w and never updated) is analyzed as before. The report's copy is its own: updating the endpoint
   later does not change the report (MSF-IR1).
3. **Analysis proposes; a declaration wins.** Saved SQL analysis runs (a) on save, only for a dataset whose statement
   carries no declared place — typically an AskData answer saved the first time — and (b) in the dialog, when a person
   asks it to find places in literals; there its result arrives as candidates the person accepts or drops. Saving never
   re-analyzes a Saved SQL that has parameters, and CR-I2's "no silent fallback" still holds for (a).
4. **The dialog reads and edits the template and its parameters.**
   - Reading: the template with each place colored by type; a parameter table (name, type, default, accepted values);
     who made the places (copied from a Data Endpoint / declared by a person / proposed by analysis); the default-filled
     statement folded below.
   - Editing: the person edits the template and the parameter rows, not the default-filled statement. The places and
     the declarations are checked against each other while typing, with MSF-IR8's registration rules (a declared place
     missing from the template, an undeclared place, a `STRING_ENUM` outside quotes, a value with a quote, backslash or
     control character, a default outside its values). Apply is refused until they match, then runs once with the
     defaults and shows the column impact as the dialog does today (CR-C5).
5. **A person may declare `SERVER_RELATIVE`** from the catalog (CR-C9). It is still never overridable by a caller (CR-I4).
6. **Not decided here: calling a report's dataset with other values.** The page's `endpoint(id)` takes no values, the
   bridge carries only the dataset index, and the report's data path reads stored rows. Changing values inside a report or
   Canvas needs a server action and choices about snapshots and shared reports — a separate decision. Until then the
   dialog shows no call example.

## 3. Why

The person or agent who writes a statement knows which literal is meant to change and which values are allowed; the
analysis can only guess from one value, and for a list it cannot see the other values at all. k7pq2w already chose the
writer's declaration for Data Endpoints. Keeping the guess on the report side meant the declaration was thrown away
exactly where the result is kept longest. Copying is also cheaper and deterministic: no LLM call on save for a dataset
that already has its places.

Analysis keeps a role because most report datasets still start from an AskData answer — a statement with literals and no
declarations. Moving it from "the owner of the places" to "a proposal" keeps that help without letting it overwrite a
declaration.

The dialog is where a person meets the model. Showing a difference against the executed statement made sense when every
place was a date found by analysis; with lists and declared places, the person needs to see what each place is and what
it accepts.

"Parameter" is the word the data surface, JSON Schema and the agents already use. Registering it as a product term would
force the English word into Korean screens for a general technical idea, so it stays a general word.

## 4. Consequences

- **`custom_report.md`** — Vocabulary: "format field" becomes **parameter**, and Saved SQL is defined as a template with
  parameters; `analyze` proposes. CR-I2, CR-I3, CR-I4, CR-A5 speak of parameters. CR-C4: saving copies a Data Endpoint's
  parameters. CR-C9 is rewritten: analysis proposes and runs only where nothing is declared or a person asks. New
  CR-C37: the chip's SQL dialog. The open question on enum candidates closes: lists are declared, not extracted.
- **`mcp_server_forward.md`** MSF-IR8 — a Data Endpoint's parameters are the Saved SQL's parameters, and saving a
  draft carries them into the report.
- **`sql_eval.md`** — the catalog the date engine feeds is the `SERVER_RELATIVE` catalog, under its new wording.
- The parameter rules Data Endpoints already had move from the data surface to the Saved SQL, so a person's declaration
  and an endpoint's are checked by one rule set; a person's declaration must also cover every place in the template.
- A report's Saved SQL keeps its parameters in text_store, as an endpoint's already did: a list's values outgrow the
  VARCHAR(4000) column (bytes on Oracle). Rows saved before keep reading the column.

## 5. Intended asymmetries / exceptions

- **A report keeps its own copy.** The report's Saved SQL is copied from the endpoint, not shared with it, so
  `UpdateDataEndpoint` (for example adding a value to a list) does not reach a report already saved. Sharing one row would
  tie a report's refresh to an endpoint its owner may delete, and CR-I19/CR-I28 clean the two up on different events.
- **Analysis still owns undeclared statements.** A dataset saved from an AskData answer keeps getting its places from
  analysis on first save, as before. Only its role after that changes.

## Appendix

### Changelog
- **2026-11-01** — Written.
