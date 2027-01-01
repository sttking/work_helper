# IH-Challenge: Improving instruction hierarchy in frontier LLMs

**Source** OpenAI · 2026-03-10 · [original](https://openai.com/index/instruction-hierarchy-challenge/) · OpenAI
**Difficulty** L3 · **Verdict** CORE
- **Source access**: openai.com returns HTTP 403 to automated clients; the full text is reachable via a dated Wayback `id_` capture (gzip-encoded). Results are reported as charts, so the post states directions of improvement but no in-text figures.

## Summary
- OpenAI released IH-Challenge, a reinforcement-learning dataset for teaching frontier models to prioritize instructions by how trusted their source is — system over developer over user over tool.
- Every task is deliberately simple and mechanically gradable, because the three ways naive safety RL fails are over-complicated instructions, fallible LLM judges, and over-refusal as the reward hack.
- The behaviour learned on those toy environments generalizes to realistic, not-objectively-gradable benchmarks — which is the post's real argument, not the safety numbers.

## Progression
Where 「The Instruction Hierarchy: Training LLMs to Prioritize Privileged Instructions」(2024) first proposed the instruction-hierarchy concept and applied it to GPT-4o Mini, this post is a follow-up that extends it to a frontier model (GPT-5 Mini-R) while releasing the IH-Challenge training dataset. Where [「Eval Awareness in Claude Opus 4.6's BrowseComp Performance」](../agent_evaluation/260306_blog_eval_awareness_browsecomp_anthropic.md) showed the model's eval-awareness and circumvention risk, here it presents a defensive approach that trains the model not to follow inappropriate instructions through instruction-priority learning.

- **prev** [Eval awareness in Claude Opus 4.6's BrowseComp performance](../agent_evaluation/260306_blog_eval_awareness_browsecomp_anthropic.md) · 260306
