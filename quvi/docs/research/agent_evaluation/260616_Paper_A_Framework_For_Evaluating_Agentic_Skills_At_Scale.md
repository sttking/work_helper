# A Framework for Evaluating Agentic Skills at Scale

**Source** arXiv preprint · 2026-06-16 · [original](https://arxiv.org/abs/2606.17819) · Maksim Shaposhnikov, Nicolas Fortuin, Simon Stipcich, Maria I. Gorinova, Amy Heineike, Rob Willoughby — **Tessl (London, UK)**, all six
**Difficulty** L2 · **Verdict** CORE
- **Dataset**: released at https://huggingface.co/datasets/tesslio/task-evals-for-skills

## Abstract
Agent Skills (structured knowledge artifacts that augment LLM capabilities) are proliferating rapidly, yet there has been no methodology to measure *whether an individual skill actually works* at scale. This paper proposes a **reusable evaluation framework that constructs realistic tasks** so that skill authors can rigorously evaluate the most important aspects of their own skill. It generates evaluation tasks from the skill's own contents and attaches a rubric that scores instruction-following and goal-completion. Using this method, the authors **evaluated 500 real-world skills across 19 agent-model combinations**, generating 1,000 tasks. The result: skill access significantly changes model behavior, but the performance gain varied widely depending on how faithfully the model follows the skill's instructions — there were large differences between models in instruction adherence.

## Progression
- **prev** [Equipping agents for the real world with Agent Skills](../agent_engineering/260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301 — Equipping Agents = authoring/exposing SKILL.md → this paper = large-scale evaluation over 500 skills x 19 models
