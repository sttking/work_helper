# Queen-Bee Agents: A BeeSpec-Centered Architecture for Governed Enterprise MCP Orchestration

**Source** arXiv preprint · 2026-06-04 · [original](https://arxiv.org/abs/2606.06545) · Dutao Zhang and Liaotian — **Macao Polytechnic University**. Self-labelled "**Technical Report / arXiv Preprint**", CC BY 4.0
**Difficulty** L2 · **Verdict** KEEP

## Abstract
Enterprise agent systems must connect an LLM to private tools, internal knowledge, and **Model Context Protocol (MCP)** interfaces. In this setting raw task capability is not enough — organizations also demand **policy enforcement, tenant-scoped isolation, and execution that stays within explicit operational boundaries**. This paper proposes an architecture in which the control-plane **Queen** component retrieves capabilities and performs task planning to produce a structured **BeeSpec** document, and specialized **Bee** agents execute that spec under restricted tool access. Governance comprises a tenant-scoped MCP connector (isolation), audit-backed execution-time governance, retrieval-driven capability provisioning ("weak incubation"), and multiple provisioning backends. The retrieval-optimized variant recorded a **task success rate of 0.964 with 0 governance failures** on 59 enterprise-style tasks, showing scoped execution quality superior to static·permissive baselines.

## Progression
- **next** Five-Plane runtime-governance reference arch names Queen-Bee enterprise-MCP governance as predecessor
- **next** same Agent-Governance-Architecture line: spec-object cut (immutable agent by construction) vs trust-domain cut (mutable persona, auditable seam)
