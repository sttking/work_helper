# AIP Logic: Blocks

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: logic
- **Doc URL**: https://www.palantir.com/docs/foundry/logic/blocks
- **Captured at**: 2026-01-01
- **Topics**: AIP Logic, LLM tool use, blocks, Apply Action, Query Objects, Calculator, Call Function, Conditionals, Loops, dynamic layer, no-code AI, ontology editing


## Summary
Official documentation explaining the 6 block types of Palantir AIP Logic. AIP Logic is the programming model of the Dynamic Layer that **combines LLM-based reasoning with Ontology manipulation in a no-code environment**. Its core Use LLM block provides the LLM with four tools (Apply Actions, Call Function, Query Objects, Calculator), while applying a least-privilege principle: **"the LLM can access only what is explicitly provided."** The Apply Action, Execute Function, Conditionals, Loops, and Create Variable blocks mix deterministic logic with LLM reasoning.

## Snapshot context
Where [「Workshop Scenarios」](260101_workshop_scenarios.md) covered the What-If simulation mechanism of the Dynamic Layer, this document shows the Dynamic Layer's **reasoning mechanism**. AIP Logic is the concrete interface through which an LLM uses the Ontology as a tool, and it is the actual implementation layer of the Ontology-Augmented Generation described in 「Reducing Hallucinations with Ontology (OAG)」.

## Key Insights

### The 6 block types

| Block | Nature | Role |
|------|------|------|
| **Use LLM** | Probabilistic | Provides the LLM with a prompt and tools to perform reasoning |
| **Apply Action** | Deterministic | Invokes an Action directly without an LLM — precise parameter control |
| **Execute Function** | Deterministic | Calls an existing TypeScript/Python/Logic function — code reuse |
| **Conditionals** | Deterministic | if-then-else branching. All branches must return a consistent output type |
| **Loops** | Deterministic | Iterates over a collection. **Parallel execution** when no Action is included |
| **Create Variable** | Deterministic | Creates a reusable variable (array, boolean, date, string, etc.) |

### Use LLM block — 4 tools

```
Use LLM Block
├── Apply Actions  — the LLM edits the Ontology (Kinetic connection)
├── Call Function  — the LLM calls an existing function
├── Query Objects  — the LLM retrieves data from the Ontology
└── Calculator     — the LLM performs math calculations (accuracy guaranteed)
```

**Least-privilege principle**: "the LLM can access only what is explicitly provided" — accessible object types, properties, Actions, and Functions are explicitly specified. This achieves both token efficiency and security.

### Conditions for editing the Ontology
- Even if a Logic function includes an Apply Action block, **it does not edit the Ontology unless it is run from an Action**
- That is, the Logic function itself can be pure reasoning, and the Kinetic effect occurs only when it is connected to an Action
- This design controls the boundary between Dynamic (reasoning/simulation) and Kinetic (execution)

### Conditionals — branch-consistency requirement
3 options for a branch to return:
1. **Define a Path**: execute a sequence of blocks
2. **Return a Variable**: return an existing variable / a previous output
3. **Take No Action**: usable only when other branches return an edit

All branches must return a consistent output — if there is an Ontology-editing Action, every branch must either execute the Action or explicitly choose "no action".

### Loops — conditional parallel execution
- A loop that does not include an Action executes each iteration **in parallel**
- If it includes an Action, it executes sequentially (guaranteeing atomicity/ordering of edits)
- The `element` and `index` variables access the current item

## Practical Takeaways
- AIP Logic is a mixed model of **deterministic blocks (Apply Action, Conditionals, Loops) + probabilistic blocks (Use LLM)** — it uses an LLM only where one is needed and runs the rest deterministically
- The least-privilege principle of Use LLM is a realization of the OAG pattern: it provides the LLM with structured Ontology primitives as tools rather than unstructured text
- The separation of "Logic function ≠ Ontology edit" clarifies the boundary between Dynamic and Kinetic — the same logic can be used both in simulation (read-only) and execution (editing)
- Because it is a no-code environment, domain experts (non-developers) can compose AI reasoning logic directly — the TypeScript API is for developers, AIP Logic is for operators

## Related Posts
- [The Ontology System](260101_ontology_system_architecture.md)
- [Reducing Hallucinations with the Ontology in Palantir AIP](../../ontology/250806_Reducing_Hallucinations_With_Ontology.md)
- [Shifting the Enterprise Ontology Paradigm: From the Semantic Web to Palantir](../../ontology/251225_blog_enterprise_ontology_paradigm_semantic_web_to_palantir.md)

## Competitive read

A shipped position on operator-composed agent topology, plus three rules Foundry states as capabilities rather than prompts.

(1) **Operator-composed topology, shipped: AIP Logic is a no-code canvas where an operator wires deterministic and probabilistic blocks into a flow.** The question: whether the freedom to edit topology is real or illusory once code dependencies fix the actual order — whether a product exposes a wireable DAG or only per-node settings and optional-node on/off. → `docs/spec/agent.md`. Worth re-reading whenever operator-authored flows come up again.

(2) **Least privilege: "The LLM can access only what is explicitly provided."** The question: whether being discoverable ever makes a tool callable, or whether authorization is a separate, explicit list on the node. → `docs/spec/mcp_client.md`.

(3) **The Calculator block exists because the LLM is the thing computing** — an arithmetic-hallucination defence needed wherever the model itself produces the numbers. Easy to mistake for a missing feature elsewhere. The question: where numbers come from — the model, or a database executing SQL the model wrote — since that decides whether this class of defence is needed at all. → `docs/spec/nl2sql_runtime.md`.

(4) **"A Logic function does not edit the ontology unless run from an Action" — a capability boundary, not a prompt instruction.** The question: whether read-only is enforced structurally, from the shape of the statement, or by instructing the model. → `docs/spec/nl2sql_runtime.md`.
