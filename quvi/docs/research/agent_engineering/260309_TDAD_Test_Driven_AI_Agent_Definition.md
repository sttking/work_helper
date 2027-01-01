# Test-Driven AI Agent Definition (TDAD): Compiling Tool-Using Agents from Behavioral Specifications

**Source** arXiv · 2026-03-09 · [original](https://arxiv.org/abs/2603.08806) · Tzafrir Rehan — **Fiverr Labs**
**Difficulty** L2 · **Verdict** CORE
> **Naming note**: This paper's TDAD is a *behavioral specification → tests → prompt compilation* (BDD-lineage) methodology. The same-acronym 「TDAD: Test-Driven Agentic Development (260318)」 is a different paper — a TDD-lineage approach that reduces code regression via an AST-based graph. Same name, different topic and lineage.

## Abstract

Proposes a methodology to close the **gap between a behavioral specification and the actual implementation** in production agent deployment. An engineer provides a behavioral specification; a first coding agent converts it into executable tests, and a second coding agent **iteratively refines the prompt until the tests pass**. Production reliability is secured via three mechanisms: visible/hidden test splitting, semantic mutation testing, and specification evolution scenarios. On SpecSuite-Core it achieved a 92% compilation success rate, a 97% average hidden pass rate, an 86-100% mutation score on evolved specifications, and a 97% regression safety score.

## Progression
- **prev** [DSPy: Compiling Declarative Language Model Calls](231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005
- **see also** [Interpretable Context Methodology: Folder Structure as Agentic Architecture](260317_Interpretable_Context_Methodology_Folder_Structure_Agentic.md) · 260317
- **terminology_collision** 「ABTest: Behavior-Driven Testing for AI Coding Agents」 · 260403
