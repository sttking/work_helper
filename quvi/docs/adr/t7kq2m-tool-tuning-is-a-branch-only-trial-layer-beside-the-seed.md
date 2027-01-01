# t7kq2m. Tool Tuning is a Branch-only trial layer beside the product-owned rows — Decision Record

> Date: 2026-11-03
> Decision: A Branch can hold Tool Tuning — replacement tool descriptions and rules over tool-response text — as a version value. It is read by queries and Test Runs on that version and never reaches main; wording that proves out moves into the seed and the handlers by PR.
> Rejected: Let operators edit product-owned tool rows on a Branch — startup realigns them and merge would carry a hand-edit around the seed's review (CTX-I1). | A catalog of message keys so every handler message is overridable — a refactor of 439 call sites in 70 files before anyone knows tuning is used. | A deployment-wide switch or seed directory override — it changes production answers with no review and no per-run record. | Apply only to Test Runs — Branch chat is where wording is tried first.
> 영향 도메인: context

## 1. Context

Tool descriptions, parameters and the text a tool returns are bound to code. The seed owns the first two as
product-owned rows that startup realigns on main and on every live Branch, and the response text lives in handler
Java. That is right for a contract released with its handlers, but tuning is done against a model in a deployment: a
model needs its tool errors worded one way before it recovers, and finding that wording means trying it. Trying it
meant changing code, pushing, and standing up a build for every wording.

## 2. Decision

Tool Tuning is a value on the version axis, beside the product-owned rows and never in them.

- It holds a replacement description per tool and response rules (tool, error code, optionally part of the original
  message; replace or append).
- Descriptions are replaced where node configuration resolves tool definitions. Response rules run at the one
  dispatcher every pipeline-node agent's tool call passes.
- It is copied by fork and by the Test Run snapshot, shown in diff, and **excluded from merge and from PR
  selection**. A main commit's value is never read.
- Settled wording is moved by a person into `tools.yaml` and the handlers in an ordinary PR.

## 3. Why

The cost of tuning is the loop, not the edit. A value that lives on the version gets the loop for free: it applies
to the Branch's own questions, the snapshot records what each run was tuned with, and the diff between two runs
shows it. Keeping it off main keeps the review that seed and handler changes go through the only way production
wording changes.

Matching by error code and a part of the original message avoids touching the handlers at the price of rules that
can silently stop matching when a handler's text changes (CTX-A12); a log line per applied rule is the signal.

## 4. Consequences

- **`context.md`** — CTX-I10 (what the layer is), CTX-I11 (never reaches main), CTX-C13 (where it is applied),
  CTX-A12 (matching by text), and a pointer from CTX-A1.
- **`sl_version.md`** — no rule changes. The diff gains a category that merge does not apply; the rule for that
  lives in `context.md` (CTX-I11).

## 5. Intended asymmetries / exceptions (optional)

- Diff shows the items but merge skips them. That looks like a missed category from the code alone; it is the point.
- A person's apply (confirmation card, Suggestion) applies none: a person, not an agent, reads its result (CTX-C13).

## Appendix

### Changelog
- **2026-12-27** — The MCP forward surfaces apply the layer on a Branch. Their connections now carry a version, and the
  agents that query and drive Eval Runs reach the tools only through them.
- **2026-11-03** — Written. First delivery: descriptions and response rules, the Pipeline screen editor, diff display.
  Not delivered: a persisted per-call record of applied rules (only a log line), PR export of settled wording, a
  QuviBot tool for editing, a per-model qualifier on rules.
