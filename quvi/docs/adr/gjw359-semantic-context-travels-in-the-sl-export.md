# gjw359. Semantic Context travels in the Semantic Layer export, not the Global one — Decision Record

> Date: 2026-12-01
> Decision: A version export carries Semantic Context (universe-owned custom context that loads into SQL_AGENT) in the
>   SL scope's `semanticContexts` block, and only the Universe's other custom context in the Global scope's
>   `customContexts`. An SL import creates missing Semantic Context and refuses rows that are not Semantic Context.
> Rejected: Semantic Context in the Global block (ADR p76ee9) — an SL file arrived with its citations broken;
>   carry it in both blocks — a full import writes the same item twice; move all custom context to the SL block — an
>   SL import would then plant or overwrite other agents' instructions, which SL-I57 exists to prevent.
> 관계: partially supersedes ADR p76ee9 (the sentence placing Semantic Context in the Global scope's `customContexts`)
> 영향 도메인: semantic_layer, agent_custom_context

## 1. Context

ADR p76ee9 made Semantic Context part of the Semantic Layer's definition: Semantic Layer descriptions cite its
Skills by `[[...]]`, it is written on the Semantic Layer screen, and an import creates it as it creates an
Expression. It still placed Semantic Context in the Global scope's `customContexts`. The admin screen offers the
two forms separately with SL as the default, so the usual file moved between deployments — the Semantic Layer
form — left every Semantic Context Skill behind, and the Semantic Layer it carried cited Skills that did not
arrive.

## 2. Decision

- Semantic Context goes out in the SL block `semanticContexts`; every other universe-owned item stays in the Global
  block `customContexts`. An item is in exactly one block, judged by the same membership rule (ACC-I24).
- An SL import merges `semanticContexts` with ACC-C11's rows. A row whose own placement is not Semantic Context is
  skipped with a warning before matching, so an SL file cannot overwrite another agent's instruction of the same
  name.
- A Global import still reads Semantic Context from `customContexts`: files exported before this decision carry it
  there.

## 3. Why

The line SL-I57 draws is "what a Universe's data is" against "which instructions the agent runs on". Semantic
Context is defined by where it loads — the step that writes SQL over the Semantic Layer — and is cited from the
Semantic Layer, so it sits on the data side of that line. Keeping it on the Global side gave the operator two
files to move for one definition, with nothing telling them the second was needed.

## 4. Consequences

- **`semantic_layer.md`** — SL-I57 lists `semanticContexts` among the SL keys and states the one-block rule and the
  SL-side refusal; §9's import text points Semantic Context at the SL scope.
- **`agent_custom_context.md`** — ACC-C11 states which block carries which item.

## Appendix

### Changelog
- **2026-12-01** — Written.
