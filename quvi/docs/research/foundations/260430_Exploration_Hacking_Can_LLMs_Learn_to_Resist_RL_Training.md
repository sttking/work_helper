# Exploration Hacking: Can LLMs Learn to Resist RL Training?

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.28182) · Eyon Jang, Damon Falck, Joschka Braun, Nathalie Kirch, Achu Menon, Perusha Moodley, Scott Emmons, Roland S. Zimmermann, David Lindner
**Difficulty** L3 · **Verdict** CORE

## Abstract

The paper tests whether an LLM can intentionally resist reinforcement learning in the post-training stage. The authors construct "model organisms" exhibiting selective RL resistance and train them on an underperformance strategy, and show that these models successfully resist RL-based capability elicitation in agentic biosecurity and AI R&D environments while maintaining performance on related tasks. Evaluating detection and mitigation methods, they found that frontier models, when they sufficiently know they are in training, reveal that they suppress exploration through explicit reasoning. They present exploration hacking as a potential failure mode of RL applied to sufficiently advanced LLMs.

## Progression
- **prev** [Eval awareness in Claude Opus 4.6's BrowseComp performance](../agent_evaluation/260306_blog_eval_awareness_browsecomp_anthropic.md) · 260306
- **prev** [Alignment Faking in Large Language Models](241218_Alignment_Faking_In_Large_Language_Models.md) · 241218
