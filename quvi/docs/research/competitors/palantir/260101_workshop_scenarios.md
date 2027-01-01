# Workshop Scenarios: Core Concepts

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: workshop
- **Doc URL**: https://www.palantir.com/docs/foundry/workshop/scenarios-concepts
- **Captured at**: 2026-01-01
- **Topics**: scenarios, What-If analysis, dynamic layer, ontology fork, immutable scenario, Function-backed Action, model evaluation, domain, Workshop


## Summary
Official documentation explaining the Scenario, a core mechanism of Palantir Foundry's Dynamic Layer. A Scenario is an **immutable fork of Ontology data**, created through Action application and Model evaluation. It is the foundation of What-If analysis that simulates "what would happen if I did this?" without changing the production Ontology. A model is wrapped as a Function → integrated into a Scenario as a Function-backed Action, and a Domain defines the valid set of objects for model evaluation.

## Snapshot context
Where 「Ontology System Architecture」 explained the Engine's read-write architecture, and [「Ontology Edits API」](260101_ontology_edits_api.md) and [「Action Types Webhooks」](260101_action_types_webhooks.md) covered the Kinetic Layer's state-change mechanisms, this document shows the **structure that realizes Dynamic Layer simulation by executing the Kinetic Action on a virtual fork rather than on production**. The transition from Kinetic (execution) → Dynamic (simulation) is implemented through the Scenario primitive.

## Key Insights

### Scenario = an Immutable Fork of the Ontology
- A Scenario is "a fork of Ontology data, created through Action application and Model evaluation"
- The fork contains **only the delta**: modified object properties, created/deleted objects, created/deleted links
- **Immutable**: once created, a Scenario cannot be modified. To change it, create a new Scenario or duplicate an existing one
- The production Ontology is not affected at all — a **non-destructive overlay**

### Kinetic → Dynamic transition mechanism
The core insight of the Scenario: **the Dynamic Layer is executing the Kinetic Layer's Action in a virtual environment**.
- The same Action Type executed in production is Kinetic (actual state change)
- The same Action Type executed in a Scenario is Dynamic (simulation)
- Code reuse: write the Action logic once and use it both for execution and simulation

### Model integration path
```
ML Model → Function wrapping → Function-backed Action → execute in Scenario
```
- The model estimates other properties based on object properties (e.g., demand forecasting, inventory optimization)
- **Current approach**: wrap the model as a Function → connect it to a Function-backed Action
- **Deprecated**: directly evaluating a Modeling Objective — not recommended for new implementations

### Domain — the scope of model evaluation
- A Domain defines "the valid set of objects against which a model can be evaluated"
- **Independence requirement**: evaluating the model on a subset of the Domain must yield the same result as evaluating it on the whole
- This independence constraint enables parallel evaluation and incremental recomputation

### Constraints and limits

| Constraint | Value |
|------|-----|
| Max edits per Scenario | 30,000 |
| Max Actions per Scenario | 50 |
| Max objects loaded per object set | 10,000 |
| Attachment properties | Not supported |

## Practical Takeaways
- The Dynamic Layer's What-If analysis is implemented not as a separate simulation engine but as **executing the Kinetic Layer's Action on an Ontology fork** — Kinetic and Dynamic share the same primitive (the Action)
- A Scenario's immutability is a design for comparative analysis: multiple scenarios can be created and compared in parallel (scenario A vs B vs baseline)
- The 30,000-edit / 50-Action limits suggest the Scenario is focused on **What-If for a specific decision scope**, not a full enterprise simulation
- Because ML model integration goes through the Function → Action chain, all model inference automatically inherits the Action's governance (security, audit)

## Related Posts
- [The Ontology System](260101_ontology_system_architecture.md)
- [Connecting AI to Decisions with the Palantir Ontology](../../ontology/251124_Connecting_AI_To_Decisions_With_Ontology.md)

## Competitive read

The strongest structural mapping in this batch: a Scenario is an immutable fork of ontology **data**, and each point below asks how the same guarantee is bought for a **catalog** under revision.

(1) **Immutable from birth: to change a Scenario you make another.** The fork carries only the delta, and immutability is what makes A vs. B vs. baseline comparison sound — nothing moves under the comparison. What the primitive cannot express is "keep editing": a Scenario is a *hypothesis* to be compared, not work in progress. The question: at what moment a fork becomes immutable — at creation, or only once it is proposed for review — and what each choice can and cannot express (parallel comparison vs. continued editing). → `docs/spec/sl_version.md`.

(2) **Kinetic→Dynamic reuse: simulation is the production Action executed against a fork.** Palantir's stated insight is one Action Type, two contexts — no separate simulation engine is maintained. The question: whether a run against a fork goes through the same pipeline as production, resolving the fork's own version of every catalog it reads, or through a second engine. → `docs/spec/sl_version.md`.

(3) **The Domain independence requirement is declared, not assumed.** "Evaluating the model on a subset must yield the same result as on the whole" is what licenses parallel and incremental evaluation, and Palantir states it as a requirement rather than relying on it silently. The question: whether per-case independence — the property that makes parallel evaluation sound — is declared anywhere as a property of the regression suite, or only held implicitly. `Q?: is per-case independence stated as a contract of the evaluation, or does nothing stop a case from depending on suite order?` → `docs/spec/sql_eval.md`.

(4) **The delta-only fork is why the limits are small.** 30,000 edits / 50 Actions per Scenario says the primitive is scoped to one decision, not to enterprise simulation — a useful calibration against reading Foundry's What-If as broader than it is.
