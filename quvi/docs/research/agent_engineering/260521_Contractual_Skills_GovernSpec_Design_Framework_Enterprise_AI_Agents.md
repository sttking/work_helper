# Contractual Skills: A GovernSpec Design Framework for Enterprise AI Agents

**Source** arXiv preprint · 2026-05-21 · [original](https://arxiv.org/abs/2605.22634) · Ting Liu
**Difficulty** L3 · **Verdict** CORE

## Abstract
Skills have become a practical packaging mechanism that bundles an agent's instructions·workflows·scripts·reference material. In enterprise settings, however, a skill often has to express more than mere task guidance — goal, input boundary, permission, human approval point, evidence requirement, output contract, quality criteria, verification step, handoff rule, and so on. This paper proposes **contractual skills**: a GovernSpec-inspired design framework that organizes a SKILL.md file into a "readable task contract", specifying the above elements while preserving lightweight skill discovery and progressive loading. The framework clarifies the boundaries between contractual skill, GovernSpec YAML contract, Model Context Protocol surface, tool adapter, runtime guardrail, tracing, and evaluation system. The author conducts three empirical studies: (1) a text-generation experiment generating 960 outputs over 15 synthetic tasks with 8 generation models, (2) an A/B comparison of 1,152 outputs comparing 8 public skills against their contractual rewrites, and (3) a tool-calling challenge applying 192 simulated tool-call records across 8 models. In the A/B study, contractual skills raise mean quality from 4.692→4.914 and lower the critical-error rate from 0.083→0.013. The framework functions not as a standalone safety mechanism but as a "governance layer that makes task intent·boundary·acceptance criteria explicit".

## Progression
- **prev** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301
- **prev** [Developer's Guide to Building ADK Agents with Skills](260401_blog_developers_guide_building_adk_agents_with_skills_google.md) · 260401
