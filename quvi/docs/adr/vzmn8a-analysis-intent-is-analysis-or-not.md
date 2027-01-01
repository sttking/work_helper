# vzmn8a. ANALYSIS_INTENT picks analysis or not, with no type — Decision Record

> Date: 2026-12-03
> Decision: ANALYSIS_INTENT has two choices, `not_analysis` and `analysis`. The five analysis types it used to tell apart (cause, comparison, trend, effect, other) are retired.
> Rejected: keep the types for a review that will want them — nothing reads a type today, and a type can be added later by classifying only the turns judged `analysis`; keep the types and fold them at read time — the six-way boundary stays hard for the model and for the person labelling Training Examples.
> 영향 도메인: decision, pipeline, quvibot

## 1. Context

ANALYSIS_INTENT picked one of six choices for a finished question: `not_analysis`, `cause`, `comparison`, `trend`,
`effect` or `other`. The types were meant to tell a later review of the answer what to check (a cause is not read off
a correlation, a trend needs its period, and so on). That review has no criteria per type yet, and the only readers of
a type are the list filters of QuviBot's workflow list and the Trace screen, where `analysis` already meant "any of the
five".

The boundary between the types is the hard part of the judgment: a person labelling Training Examples cannot settle it
either, which is why the node's pick is hidden until the person has answered (DN-I12). It is paid on every question,
by the model and by the Decision Head, for a distinction nothing uses.

## 2. Decision

- The node has two choices, labels `A` and `B`: `not_analysis` and `analysis`.
- The filter of the workflow list takes the same two values.
- Stored values from before are read as `analysis` and rewritten once at startup: the turn's judgment and a Training
  Example's answer, reference judgment and served pick.
- A trained Decision Head rests (its prompt hash changes with the answer slot) until it is trained again.

## 3. Why

A distinction is worth keeping while someone reads it. Whether the question asks for an analysis is what decides if the
answer is worth a reviewer's time; which analysis it asks for would only set what the review checks, and no review does
so yet. The node runs after every answer, so it adds one call whose result can later be refined: the turns judged
`analysis` can be sorted into types when a review needs them, without having paid for the sorting on the others.

## 4. Consequences

- **`decision.md`** — the vocabulary entry for analysis intent and DN-I12 name two values.
- **`pipeline.md`** — ANALYSIS_INTENT picks whether the question asks for an analysis.
- **`quvibot.md`** — BOT-C23's analysis-intent filter takes `analysis` and `not_analysis`.

## 5. Intended asymmetries / exceptions

- Decision input fields in the text store keep the earlier six-way verdicts. They are a reference for importing a turn
  as a Training Example, not an answer, so an imported example from before shows no reference judgment.
- The retired names live on in the startup correction that rewrites them, and nowhere else.

## Appendix

### Changelog
- **2026-12-03** — Written.
