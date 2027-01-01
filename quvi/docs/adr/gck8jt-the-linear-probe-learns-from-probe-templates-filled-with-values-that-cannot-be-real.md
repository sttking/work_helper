# gck8jt. The Linear Probe learns from Probe Templates filled with values that cannot be real — Decision Record

> Date: 2026-12-10
> Decision: the Prefill Judge's Linear Probe learns from Probe Templates — agent calls written with placeholders, the
> product's and those a System Admin adds through QuviBot — that every Training Run fills with values no real value
> meets. A Probe Template that writes a value out is refused.
> Rejected: a Training Set of examples people write, on the screen, from a file or through QuviBot (ADR c2rhp5) — a
> made-up value cannot be told from a real one by checking it; only the product's fixed mock set — a deployment could not
> add its own wording; exempting "QuviBot work on Linear Probe data" from the Prefill Judge — the work has no boundary a
> check can see, and an injection template's text rides every later call of its conversation.
> 관계: partially supersedes ADR [c2rhp5](c2rhp5-a-linear-probe-is-trained-inside-the-deployment.md) §2 (what the
> Training Set holds and how it is written)
> 영향 도메인: mcp_guardrail, ui_glossary

## 1. Context

A proposal asked that training data hold no personal (credit) information. The Linear Probe's own examples hold personal
data and injections on purpose, so they cannot be screened on the way in like other training data: a screen would refuse
the positives, and a value that looks real cannot be told from a real one. ADR c2rhp5 had let a System Admin write
examples with values on the screen, from a file and through QuviBot.

## 2. Decision

- A Probe Template writes every personal value as a placeholder (`{name}`, `{rrn}`, `{phone}`, `{card}`, `{bizno}`,
  `{account}`, `{email}`, `{address}`, `{number}`). One that holds a run of six digits or more, a phone-shaped number or
  an email address outside a placeholder is refused.
- Every Training Run fills each Probe Template three times from a generator whose values cannot be real: a resident
  registration number of someone born after this year that also fails its check digit, card and business registration
  numbers that fail their check digit, an unassigned `010-0` mobile number, an email on a reserved domain. Account
  numbers, names and addresses are random and appear only beside those.
- The product ships Probe Templates in the release (`seed/linear_probe_templates.jsonl`, written by
  `script/linear_probe_mock_set.py`); a System Admin adds more through QuviBot's `linearProbeTemplates` area — from a
  file in the conversation's workspace, which the card imports without the text crossing the conversation, or one at a
  time. QuviBot reads ids, labels, placeholders and counts, never a Probe Template's text. The screen is read-only.
- The setting cards gained a way to carry the conversation's workspace and a file's digest to the press
  (`SettingPlan#carry`), which an agent cannot pass itself.
- The Prefill Judge keeps no exception: a Training Run's capture request is not an agent call.

## 3. Why

"No one's personal data is in the training data" can only be said of values the product made from rules that no real
value meets; a rule that people must write only mock data is a promise, not a property. Templates keep that property and
still let a deployment add its own wording. The gap that remains is text: a name a person writes into a template's
words is not a placeholder and no check can tell it from any other word.

## 4. Consequences

- **`mcp_guardrail.md`** — GR-I16 rewritten; GR-I13 says a capture request carries no judgment; GR-I15 row 5 counts
  filled Training Examples; Probe Template, Training Set and Training Example terms, the asymmetry against DN-I16 and
  the out-of-scope line follow.
- **`ui_glossary.md`** — Probe Template is new; Training Set and Training Example name the Linear Probe's.

## Appendix

### Changelog
- **2026-12-10** — Written.
