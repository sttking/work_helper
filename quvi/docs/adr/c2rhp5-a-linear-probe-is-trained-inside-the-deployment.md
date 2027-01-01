# c2rhp5. A Linear Probe is trained inside the deployment — Decision Record

⚠️ **Partially superseded by ADR [gck8jt](gck8jt-the-linear-probe-learns-from-probe-templates-filled-with-values-that-cannot-be-real.md)** (2026-12-10) — §2's Training Set of examples a System Admin writes with values: the set is now Probe Templates filled with values that cannot be real ones. The rest — training inside quvi, the shared training module, applying a DONE run, QuviBot through setting areas — still holds.

> Date: 2026-12-10
> Decision: the Prefill Judge's Linear Probe is trained in quvi, on a Training Set kept once for the deployment, by a
> Training Run that a System Admin applies. Decision Head and Linear Probe stay two kinds of head and share the training
> module (Training Example and Training Run states, the trainer, cross-validation, one run at a time).
> Rejected: training outside quvi with a script and importing the result as JSON — the examples were nowhere to retrain
> from when the model changed, and nothing showed what a probe had learned; one head for both — they read different
> positions, are bound to different things and are labelled differently; keeping the Linear Probe's examples in the
> Decision Node's Training Set — that set lives on a Version; managing it from `EditTraining` — that tool's description is
> already at its stored width and the probe lives on another screen.
> 영향 도메인: mcp_guardrail, ui_glossary

## 1. Context

The Prefill Judge (GR-I13) shipped with its scorer, then called a Judge Head, trained by a script outside quvi: an
operator wrote labelled prompts to a file, ran the script against the model server, and imported the head as JSON on the
Guardrail screen. A probe is trained per model, so every model change meant finding the examples again. The Decision Node
already trained a head on the same model server with a Training Set, Training Runs and an apply step, and the two names
(Decision Head, Judge Head) read as two arbitrary names for one idea.

## 2. Decision

- The Prefill Judge's scorer is named Linear Probe, the term the literature uses for a linear classifier on frozen hidden
  states. The Decision Node's stays Decision Head: it adds a correction to the label logits at an answer slot.
- The Linear Probe is trained in quvi. Its Training Set is one for the deployment, outside any Universe and Version, and
  only a System Admin reads or writes it (GR-I16). A Training Run sends each example the way the chosen agent node sends
  its calls, reads the hidden state of the prompt's last token, and trains one two-choice head per kind with the
  Decision Head's trainer and cross-validation; a probe reaches a model only when a System Admin applies a DONE run
  (GR-I14, GR-I15).
- The JSON import and the script are gone.
- What both kinds of training share moved to one module: the Training Example and Training Run states, the trainer, the
  cross-validation and the single training executor, so a Linear Probe run and a Decision Head run never hold the model
  server at once.
- QuviBot manages the Linear Probe through two setting areas (`linearProbeExamples`, `linearProbes`) on
  `GetSettings`/`EditSettings`, behind a card a System Admin presses.

## 3. Why

A probe scores one model's hidden states; trained elsewhere, its numbers could not be tied to the examples behind them.
The two heads differ in what they read (an answer slot after a node prompt vs. the last token of any agent call), what
they are bound to (prompt and Version vs. model only) and how they are labelled (one choice vs. independent kinds), so a
single head type would carry both sets of conditions everywhere. What is the same is the training: storing labelled
examples, reading hidden states, fitting a regularized softmax and measuring it by cross-validation. That part is shared.

The Decision Node's Training Set lives on a Version because a Decision Head fits one node prompt of one Version. A Linear
Probe judges every call of its model, so a set on a Branch could not be tried without changing every Universe once
applied; it is the deployment layer's, as the deployment rules are.

`EditTraining` was the first choice for QuviBot, but its description is at the 4000-byte column, and a screen gets one
read and one write tool (UX-I5): the Linear Probe lives on the MCP Gateway screen, whose settings QuviBot reaches through
the setting tools.

## 4. Consequences

- **`mcp_guardrail.md`** — GR-I13 row 3 names the Linear Probe; GR-I14, GR-I15 and GR-I16 are new; the Linear Probe's
  Training Set is an intended asymmetry against DN-I16.
- **`ui_glossary.md`** — Judge Head is retired for Linear Probe; Training Set, Training Example and Training Run cover
  both kinds of head.

## Appendix

### Changelog
- **2026-12-10** — Written.
