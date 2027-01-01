# Declarative Skills for AI Agents in Knowledge-Grounded Tool-Use Workflows

**Source** arXiv preprint · 2026-06-05 · [original](https://arxiv.org/abs/2606.06923) · M. Danish Lim, I. Danial Bin Sharudin, Wen Han Chen, Cedric Lim, Laura Wynter (corresponding) — **School of Computing and Information Systems, Singapore Management University**. "Code will be provided upon publication."
**Difficulty** L2 · **Verdict** CORE

## Abstract
This paper studies the **orchestration mechanism** of tool-using agents in realistic customer-service workflows that operate over an unstructured knowledge base. The authors argue that a **declarative agent** — an agent that appends natural-language skill files to its system prompt — is an effective orchestration paradigm. Concretely they compare three: (i) a **DeclarativeAgent** that reads 3 domain-specific skill files at inference time and decides its own control flow, (ii) an **ImperativeAgent** based on a programmatic state machine with explicit phases (inspired by Recursive Language Models·graph-based orchestration frameworks), and (iii) an unscaffolded baseline modeled on the τ-Knowledge benchmark agent. They formalize the three agents as policy classes of a decentralized partially-observable Markov decision process (dec-POMDP), analyze their information-theoretic·structural properties, then validate empirically across 5 LLMs × 2 retrieval regimes. Result: **retrieval quality is the dominant bottleneck** — when evidence is incomplete·distorted, all agents degrade sharply and skill files cannot recover the lost performance. However, under high-quality retrieval, declarative skills consistently raise the accuracy of procedural tasks and reduce orchestration errors, whereas the brittleness of the imperative state machine fails to reliably improve task success·compliance.

## Progression
- **next** [SkillSight: Seeing Through Shared Descriptions for Accurate Skill Retrieval](260721_Paper_SkillSight_Seeing_Through_Shared_Descriptions_For_Accurate_Skill_Retrieval.md) · 260721
- **peer** [In-Context Prompting Obsoletes Agent Orchestration for Procedural Tasks](260430_In_Context_Prompting_Obsoletes_Agent_Orchestration_Procedural_Tasks.md) · 260430
- **theoretical_motivation** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301
