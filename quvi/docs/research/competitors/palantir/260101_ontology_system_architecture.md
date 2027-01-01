# The Ontology System

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: architecture-center
- **Doc URL**: https://www.palantir.com/docs/foundry/architecture-center/ontology-system
- **Captured at**: 2026-01-01
- **Topics**: ontology system, semantic elements, kinetic elements, dynamic elements, Language-Engine-Toolchain, Data-Logic-Action-Security, read-write architecture, enterprise decision modeling


## Summary
An official document from the Palantir Foundry Architecture Center that explains the overall architecture of the Ontology system. The Ontology is defined as a system that represents not an enterprise's data but its **decisions**, modeling decisions through the integration of four elements: Data, Logic, Action, and Security. The system comprises three subsystems — Language (definition), Engine (execution), and Toolchain (development) — and at the Language level, semantic objects/links/properties, kinetic actions/automations, and logic are defined together.

## Snapshot context
Where [「The Cybernetic Enterprise」](../../ontology/251203_The_Cybernetic_Enterprise.md) and [「Connecting AI to Decisions」](../../ontology/251124_Connecting_AI_To_Decisions_With_Ontology.md) presented the vision and a decision-centric architecture, this document is the official reference that unpacks it into the concrete system architecture of Language/Engine/Toolchain. The Semantic/Kinetic classification is specified as the modeling primitives of the Language subsystem, and it shows how the four-pillar (Data, Logic, Action, Security) frame corresponds to the Engine's read/write architecture.

## Key Insights

### Ontology = a decision system
- The Ontology is defined as "a system that represents an enterprise's complex and interconnected **decisions**" — not a mere data model
- Decisions are modeled through the integration of Data + Logic + Action + Security

### The 4 elements: Data, Logic, Action, Security

| Element | Role | Concrete scope |
|------|------|-------------|
| **Data** | Integrates heterogeneous data sources into coherent objects, properties, links | ERP, CRM, industrial DBs, geospatial, real-time sensors, documents, etc. |
| **Action** | The execution of a decision — the "verb" | Simple transactions ~ complex multi-step updates, real-time writeback to operational/edge systems |
| **Logic** | The reasoning underlying an Action | Business rules, ML models, LLM functions, multi-step orchestration |
| **Security** | Governance woven through all of data, logic, action | Row/column restrictions, per-user access, agent security scopes |

### The noun-verb metaphor
- Data objects = **nouns** (semantic, real-world entities)
- Actions = **verbs** (kinetic, real-world execution)
- Semantics must be paired with kinetics — nouns alone are incomplete; verbs must be combined with them to model actual business decisions

### The 3 subsystems: Language, Engine, Toolchain

**Language** — the definition layer:
- Semantic objects, links, properties (what exists)
- Kinetic actions, automations (how change is made)
- Logic pieces — logic defining how an action works
- These three are defined together within a single Language model

**Engine** — the execution layer:
- **Read architecture**: high-scale SQL queries, real-time state-change subscriptions
- **Write architecture**: atomic/durable transactional updates, high-scale batch mutations, high-scale streams
- Continuously integrates feedback into the learning system through the read-write loop

**Toolchain** — the development layer:
- OSDK (Ontology SDK): type-safe generated client code
- DevOps tooling: large-scale governance for production use cases

### Security — a medical-manufacturing example
Differentiated access control is illustrated with the example of a medical manufacturer:
- Production team: global telemetry access
- Warehouse staff: regional restrictions
- Supply-chain analysts: row/column-level permissions

## Architecture / Approach

```
┌─────────────────────────────────────────────┐
│                 Language                      │
│  ┌─────────────┐ ┌──────────────┐ ┌────────┐│
│  │  Semantic    │ │   Kinetic    │ │ Logic  ││
│  │  Objects     │ │   Actions    │ │ Rules  ││
│  │  Links       │ │   Automations│ │ ML/LLM ││
│  │  Properties  │ │              │ │        ││
│  └─────────────┘ └──────────────┘ └────────┘│
└──────────────────────┬──────────────────────┘
                       │
┌──────────────────────▼──────────────────────┐
│                  Engine                      │
│  ┌──────────────────┐ ┌───────────────────┐ │
│  │ Read Architecture │ │Write Architecture │ │
│  │ • SQL queries     │ │• Transactions     │ │
│  │ • Subscriptions   │ │• Batch mutations  │ │
│  │                   │ │• Streams          │ │
│  └──────────────────┘ └───────────────────┘ │
└──────────────────────┬──────────────────────┘
                       │
┌──────────────────────▼──────────────────────┐
│                Toolchain                     │
│  • OSDK (type-safe client generation)        │
│  • DevOps governance tooling                 │
└──────────────────────────────────────────────┘
```

## Practical Takeaways
- The Ontology is not a data model but a **decision model** — "semantics must be paired with kinetics" is the design principle
- Because semantic (nouns) and kinetic (verbs) are defined together in the Language subsystem, data and action exist on the same modeling surface
- The Engine's dual read-write architecture enables a closed loop of "observe → analyze → execute → feedback"
- Security is woven into data/logic/action rather than being a separate layer, applying consistent governance to both humans and agents

## Related Posts
- [Shifting the Enterprise Ontology Paradigm: From the Semantic Web to Palantir](../../ontology/251225_blog_enterprise_ontology_paradigm_semantic_web_to_palantir.md)
- [Ontology: Finding Meaning in Data](../../ontology/230414_Ontology_Finding_Meaning_In_Data.md)

## Competitive read

The primary source for what Palantir means by "ontology" — and it changes the *reason* a semantics-only product is not one, without changing the answer.

(1) **⭐ Palantir's ontology is not an axiom system, and the distance from it is the kinetic half.** This document defines the ontology as *"a system that represents an enterprise's complex and interconnected **decisions**"*, and its distinguishing commitment is the noun-verb pairing — *"semantics must be paired with kinetics; nouns alone are incomplete."* On this definition any semantics-only product is *incomplete*, and that claim deserves to be met head-on rather than routed around, because it rests on the write half, not on axioms. The question: whether a product takes the write half at all — side effects as its own primitive, or only as calls to external tools holding their own policy — and, if it declines, whether the defence rests on the absence of axioms or on the line between a write constraint (a **policy**, app tier) and a read constraint (a **capability**, substrate). → `docs/spec/mcp_client.md`.

(2) **Language / Engine / Toolchain is one system in three subsystems, and the Engine is the one that executes.** Language defines (semantic, kinetic and logic pieces together), Engine executes (a read architecture of SQL and subscriptions, a write architecture of transactions, batch mutations and streams), Toolchain develops (OSDK, DevOps). It is the cleanest available diagram for asking which of the three a product owns, and whether declining one is one decision wearing three faces. [The Denodo capture](../denodo/260821_ai_sdk_text_to_vql.md) makes the same point from the other direction: a product that owns an engine has something to compose an intermediate representation *into*; a product that runs on somebody else's DBMS has not, and a raw-SQL agent follows rather than being chosen. The question: which subsystem the definition layer, the operator tooling and the execution correspond to, and whether the execution is owned at all. → `README.md`, `docs/spec/semantic_layer.md`, `docs/spec/agent_ops.md`, `docs/spec/mcp_server_forward.md`, `docs/spec/nl2sql_runtime.md`.

(3) **Security is woven through data, logic and action, not a layer — and Foundry is the enforcement point.** Governance threads through all three, illustrated by the medical-manufacturer example (global telemetry for production, regional restriction for the warehouse, row/column permissions for analysts). Foundry both holds the permission values and enforces them, and in a Foundry account that enforcement point is already audited and already governs everything else the customer runs. The question: whether permission shaping is applied once at execution on **every** surface that returns rows, and who holds the values and the judgment — the product, or the customer's own gateway. [The Denodo governance capture](../denodo/260821_genai_governance_deployment.md) names the same ownership contrast as the sharpest one available, and Palantir makes it harder still. → `docs/spec/access_shaping.md`, `docs/spec/proxy.md`.

(4) **_DEFER on the read/write Engine loop — the "observe → analyze → execute → feedback" closure presumes the product executes, and no product spec (`docs/spec/`) covers a loop that closes on the system itself._** The nearest feedback-shaped surface is `docs/spec/suggestion.md`. `Q?: does any feedback loop close without a person adjudicating it?`
