# bfcm3w. Expression Linking is a Decision Node that falls back to lexical search — Decision Record

> Date: 2026-11-26
> Decision: Expressions in the scope of the chosen Semantic Tables are chosen by a Decision Head on the served model
> when the EXPRESSION_LINKING node is on — every candidate judged, no fixed count — and by the existing lexical top-K
> when it is off or cannot judge. The node has no generation.
> Rejected: keeping Expression retrieval retrieval-only (SLR-I4) — a fixed top-K misses the needed Expression when the
> scope is large and pads the prompt when it is small; an LLM generation step choosing Expressions — a call per question
> that a forward pass already pays for, and more than the step is worth; judging only when the scope exceeds K — in a
> Semantic Layer with tens of Expressions the node would almost never run.
> 영향 도메인: `decision.md`, `semantic_layer_retrieval.md`, `pipeline.md`, `ui_glossary.md`

## 1. Context

ADR 0159 settled that retrieval narrows and the LLM decides, with Expression retrieval as an exception: retrieval-only,
the top-K inlined as it is, because an unshown Expression can be worked around with raw SQL (SLR-I4, SLR-A1). Schema
Linking then became a Decision Node (ADR dbryh0, DN-I14): a head scores every candidate table from one forward pass and a
Threshold measured on the Version's own Test Cases replaces a hand-set count. Measured on a deployment, it covered every
Gold table in about four of five questions, unseen questions included, at about 0.4 s per decision.

Expression retrieval kept its fixed count. In that deployment the Expressions in scope of the chosen tables were almost
always under K, so the top-K never narrowed: every Expression in scope went into the prompt, needed or not.

## 2. Decision

- EXPRESSION_LINKING is an optional NL2SQL node with its own prompt, model and switch, and no response format. It runs
  where the SQL agent receives Expressions — the inlined schema and GetTableSchema — not as a stage of its own.
- On, it judges every Expression in scope, whatever their number, the same way Schema Linking judges tables: all listed
  in one prompt, one answer slot each, one request. It keeps those at or above the Threshold, and the likeliest one when
  none reaches it.
- Off, or when it cannot judge (no fitting head, a model server that cannot score, a list over one prompt, a failed
  call), the lexical top-K chooses as before. There is no generation path.
- Training Examples come from Test Cases: the Expressions in scope of the tables the Gold SQL reads are the candidate
  list, those the Gold SQL uses are needed. A Test Case that uses no Expression is trained on and left out of question
  Coverage.

## 3. Why

The goal is the one Schema Linking has: every Expression the SQL needs, and a few more cost little. SLR-A1's asymmetry
still holds — a missing Expression hurts less than a missing table — but it argued against an LLM step, not against a
judgment that costs one forward pass. A Threshold is measured; a count is guessed. Lexical search stays as the fallback
because it is today's behaviour: a node that cannot judge changes nothing.

## 4. Consequences

- **`decision.md`** — DN-I17 (serving), DN-I18 (Test Case import); DN-I1 notes the lexical fallback; DN-I11 samples
  Linking turns whole; the Decision Node and Linking terms list EXPRESSION_LINKING.
- **`semantic_layer_retrieval.md`** — SLR-I4 and SLR-A1: Expression retrieval is retrieval-only unless Expression Linking
  is on.
- **`pipeline.md`** — the node list.
- **`ui_glossary.md`** — Expression Linking.

## Appendix

### Changelog
- **2026-11-26** — Written (#7169).
