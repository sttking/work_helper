# Liquid Interfaces: A Dynamic Ontology for the Interoperability of Autonomous Systems

**Source** arXiv · 2026-01-29 · [original](https://arxiv.org/abs/2601.21993) · Dhiogo José Correa de Sá, Carlos Pereira Lopes Filho, Carlos Eduardo Schmiedel — all at **draiven.io** (industry, not academia; the previous author order here was wrong)
**Difficulty** L4 · **Verdict** CORE
> 🔴 **The fabrication here is an architecture diagram.** This document carried a four-component "Reference Architecture" — **Intention Registry → Negotiation Engine → Execution Runtime → Governance & Audit Layer** — plus a table rating each component's "technical feasibility" as High/Medium. Zero-occurrence check: `intention registry` **0** · `negotiation engine` **0** · `execution runtime` **0**. No such components are named anywhere in the paper, and it presents no feasibility assessment at all. The only thing the paper says about its reference architecture is a **concession** (§7.2): it "adopts a **logically centralized coordination substrate**", and decentralized realizations remain an open problem — which directly contradicts the "distributed, agent-autonomous coordination" differentiator this document claimed against an ESB.
>
> What was displaced is a genuinely formal paper: four coordination invariants stated as equations over semantic entropy, a negotiation function defined as an argmin, an explicit entropy threshold with fallback triggers, and an access-control model (IBAC).

## Abstract
**Where [AUTOBUS(260122)](260122_AUTOBUS_Autonomous_Business_System_Neuro_Symbolic_AI.md) achieved deterministic business-process execution over an enterprise knowledge graph with a neuro-symbolic architecture combining an LLM and a predicate-logic engine, and where, around the same time, 「OG-MAR(260129)」 realized structured collaboration via fixed-ontology-based multi-agent reasoning, this paper redefines the ontology-based interface between autonomous agents itself as a dynamic, ephemeral event — presenting a paradigm that replaces static-contract-bound system integration with runtime semantic negotiation.**

Modern software architectures struggle to support autonomous agents that reason adaptively, probabilistically, and context-dependently, and system integration is still governed by static interfaces and deterministic contracts. This paper introduces the Liquid Interfaces coordination paradigm, in which an interface is not a permanent technical artifact but an ephemeral relational event that emerges through intention articulation and runtime semantic negotiation. It formalizes this and presents the Liquid Interface Protocol (LIP), which governs intention-driven interaction, negotiated execution, and ephemerality under semantic uncertainty. It provides a principled foundation for adaptive coordination in agent-based systems.

## Progression
- **prev** [AUTOBUS: Autonomous Business System via Neuro-symbolic AI](260122_AUTOBUS_Autonomous_Business_System_Neuro_Symbolic_AI.md) · 260122
- **next** [EpisTwin: KG-Grounded Neuro-Symbolic Personal AI](260306_EpisTwin_KG_Grounded_Neuro_Symbolic_Personal_AI.md) · 260306
- **peer** [Toward Effective and Reliable LLM Agents via Dynamic Ontology](260824_Paper_Toward_Effective_And_Reliable_LLM_Agents_Via_Dynamic_Ontology.md) · 260824
