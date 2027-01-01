# q8sv3r. QuviBot Survey measures the Semantic Layer against the data and asks what the data cannot settle — Decision Record

⚠️ **Partially superseded by ADR [c6ws2k](c6ws2k-survey-is-a-quvibot-skill-not-a-separate-run.md)** (2026-10-31) — decisions 1, 5, 6 and 7: Survey is not an unattended run on a `SURVEY` node but a QuviBot Product skill plus `OpenQuestion` on the QuviBot node, running in a QuviBot turn as that turn's person, on its Branch, with QuviBot's edit tools (what the values settle is edited on the Branch, never main). Its bounds, schedule, execution account, `survey` actor, settings and page are gone; the cap is a deployment property and the no-re-ask rule lives in the tool. Unattended Survey is a Conversation Trigger opening a QuviBot turn on a Branch the Trigger names. Decision 2's measuring and kinds of doubt, and decisions 3–4 (the Question form, the answer run), stand.

> Date: 2026-10-30
> Decision: Add **Survey**, an unattended QuviBot run that measures a Universe's Semantic Layer tables against the
>   database with aggregate SQL and leaves **Questions** — a new form of Issue answered by picking options and/or
>   writing a free answer. It edits nothing. An answer is handed to QuviBot, which edits the Semantic Layer **as the
>   answerer, on a Branch**. Settings are one per Universe; SQL goes out with the permission of the Universe Admin who
>   last saved them.
> Rejected: Survey editing the Semantic Layer itself — the judgment material (what a column means here) is a person's
>   tacit knowledge (ADR 0106 §3); a Question applying a pre-drafted edit when picked — the person answers a fact,
>   and pre-drafting every option's edit multiplies wrong drafts; Questions as Suggestions — a Suggestion is an edit
>   with apply/discard, a Question is a choice with no edit yet; Questions as Work Issues raised by draft card — no
>   one is there at night to press it; "Question" as a glossary term — the word is the product's everyday "질문"
>   everywhere; a per-person Survey overlay — nobody asked these tables; renaming Prospector in the same change —
>   its persisted names (`PROSPECTOR` in workflows, text store, node config, Suggestion source) need a migration of
>   their own.
> 영향 도메인: issue, survey (new), pipeline, sql_execution, audit_log, ui_glossary
> Relation: complements ADR pve2l8 (Prospector reads turns; Survey reads tables). Answers ADR 0106 §3 (§3 below).

## 1. Context

A Semantic Layer tuned top-down, until Test Cases pass, holds what the Gold SQL needed. Two limits showed up in the
field: a Gold SQL is hard to write for many questions, and where two readings are both defensible (a derived code
column against the raw column it came from) the Test Cases cannot say which one the organization means. What settled
those in practice was a person going column by column — "these two should agree, the values say otherwise, why?" —
and asking the people who know.

That work needs no conversation and no Test Case. It needs the definitions, the values, and someone to ask.

## 2. Decision

1. **Survey is an unattended QuviBot run on a `SURVEY` node** (ANALYTICS), with read tools, ExecuteSql (QuviBot's
   gate: names, read-only, Access Rules, Masking), RetrieveCodeMapping and a new tool `OpenQuestion`. No edit tool.
2. **It measures, then asks.** Per table: read the definitions, run aggregates (counts, null ratios, distinct counts,
   top values, ranges, first appearance, Join match ratio), compare, and ask only what the data does not settle —
   conflicting meaning, value mismatch, unmapped code values, Join mismatch, unit or reference date, dead columns.
3. **A Question is an Issue form.** Header, question, target (`TABLE.COLUMN`), 2–4 options, single or multiple pick,
   evidence (the SQL, ≤20 aggregate rows, a note on how far the readings differ). Opened without a card and without
   an assignee (ISS-I9). Answered once, by its own options or a free answer (ISS-I10). A person may instead route it
   to whoever knows (assign) or close it as a wrong question with a reason.
4. **An answer is not an edit** (ISS-I11). QuviBot runs once per answer, as the answerer, with read tools, ExecuteSql
   and the Semantic Layer edit tools only, on the Branch the answerer chose, else the answerer's Survey Branch while
   open, else a new Branch forked at its first write. Never main; a person merges (BOT-I2). If unsure, it changes
   nothing and comments.
5. **Bounds.** Runs start at a daily time (KST) after saving, or on [Run now] (SUR-I2). Each run takes a few tables,
   never-measured first (SUR-I5), has a SQL limit (SUR-I6), and stops at the Universe's waiting-Question cap
   (SUR-I3). A target already waiting or answered is never asked again (SUR-I4).
6. **Identity.** SQL runs as the Universe Admin who last saved the settings; if that person is gone, left, or lost the
   role, the run is skipped with the reason — never another identity (SUR-I1, SX-I9 row 3). Audit lines name
   `survey`.
7. **Where it lives.** Settings, coverage, run-now request and each answerer's Survey Branch are text store JSON
   (`SURVEY`); the lease row `survey` (id 7) is seeded at boot; a Question's body is text store JSON on the Issue and
   its form is the opening timeline line (`question:`). No table, no changeset. The Survey page (Context group, after
   Prospector): Coverage, Runs, Settings. The Issues page gains a form filter, an answering view, and the Question
   block on the detail page.

## 3. Why — and the answer to ADR 0106 §3

0106 asks of any autonomous proposal: *is the material for its judgment inside the workspace?*

- **Survey judges nothing.** What it observes — definitions and aggregate values — is inside the workspace. What the
  values mean here is not, so it asks. The person's answer is the judgment.
- **0106 §3(4) asks for exactly this surface**: make what people know cheaper to put in. A pick with evidence beside it
  is cheaper than a conversation; a hundred such picks in a morning are what a person did by hand before.
- **It is not a loop without a judge.** Edits happen only from an answer, as the person who answered, on a Branch a
  person merges. Answered Questions feed the next run only as facts, and the cap stops asking when nobody answers.

Against SG-A2 (no background judge over executed statements): Survey runs its own aggregates to raise doubts; it does
not judge anyone's statements.

## 4. Consequences

- **`issue.md`** — Form (Work, Question); ISS-I3 narrowed to Work Issues; ISS-I9 (opened without card or assignee),
  ISS-I10 (answered once, by own options or free answer), ISS-I11 (answer is not an edit; QuviBot edits as the
  answerer on a Branch); ISS-C3 gains the form filter; ISS-A4 notes the Question JSON and the opening line.
- **`survey.md`** (new) — SUR-I1…I7, SUR-C1, SUR-C2, SUR-A1, SUR-A2.
- **`pipeline.md`** — the `SURVEY` node under ANALYTICS, a tool-calling node.
- **`sql_execution.md`** — Survey under SX-I9 row 3, its Operator the last saver.
- **`audit_log.md`** — the `survey` actor.
- **`ui_glossary.md`** — `Survey`; the Issue entry names its two forms. "Question" stays a common word.

## 5. Intended asymmetries / exceptions

- **One setting per Universe**, unlike Prospector's overlay (SUR-A1).
- **Query Guard does not gate Survey's SQL** (SUR-A2): it takes QuviBot's ExecuteSql path. The bound is the per-run
  limit and the chosen hour.
- **The answering run is not a QuviBot conversation in anyone's list** — it is a Trace linked from the Question.

## Risks accepted

- **Load on the customer database.** A run issues up to its SQL limit of aggregates, without Query Guard.
- **Weak models ask weak questions.** The cap and "never ask a target twice" keep the cost of a bad run to a few
  Questions closed as wrong.

## Open questions

- Whether people who know the data but cannot edit the Semantic Layer should answer Questions.
- The direction stated in the design discussion: Prospector and Survey are both QuviBot conversations a Trigger
  opens (a turn event, a schedule, the first Semantic Layer). This change keeps each on its own tick; moving both onto
  Triggers — and renaming Prospector to QuviBot Prospect with its persisted names — is a separate change.
- Starting a run when a Semantic Layer is first created, and asking again when a definition or distribution changes.

## Appendix

### Changelog
- **2026-10-30** — Drafted and implemented from 김하정's decisions: bottom-up measuring as a QuviBot job named Survey;
  Questions answered like AskUserQuestion (multiple pick and a free answer always); answerable by anyone who can edit
  the Semantic Layer; an answer handed to QuviBot to edit on a Branch rather than applied directly.
