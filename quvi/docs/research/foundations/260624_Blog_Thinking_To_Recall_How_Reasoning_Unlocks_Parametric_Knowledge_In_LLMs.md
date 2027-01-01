# Thinking to recall: How reasoning unlocks parametric knowledge in LLMs

**Source** Google Research · 2026-06-24 · [original](https://research.google/blog/thinking-to-recall-how-reasoning-unlocks-parametric-knowledge-in-llms/) · Zorik Gekhman, Jonathan Herzig (Research Scientists, Google Research), with contributions from Roee Aharoni, Eran Ofek, Mor Geva and Roi Reichart
**Difficulty** L2 · **Verdict** CORE

## Summary
- Reasoning traces lift factual recall even on simple single-hop questions that need no step-by-step logic, so the benefit cannot be logical unfolding.
- Two mechanisms explain it: a computational buffer that buys latent-compute runway regardless of content, and factual priming that spreads activation toward the answer.
- Reasoning makes knowledge already in the weights reachable rather than creating it, and hallucinated intermediate facts are what degrades the final answer.

## Progression
This post belongs to a progression on the relationship between reasoning and parametric knowledge. [「Chain-of-Thought Prompting Elicits Reasoning in Large Language Models」](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) laid the starting point that a reasoning trace lifts multi-step task performance, and [「Learning to Reason with LLMs」](240912_blog_learning_to_reason_with_llms_openai.md) established test-time reasoning as a learnable capability. This post narrows that line to *single-hop recall that requires no complex reasoning*, mechanistically dissecting how reasoning's benefit comes not from logical unfolding but from two mechanisms — computational buffer + factual priming. It pairs with [「Beyond Reasoning: Reinforcement Learning Unlocks Parametric Knowledge in LLMs」](../model_training/260508_Paper_Beyond_Reasoning_RL_Unlocks_Parametric_Knowledge_LLMs.md), which approaches the same phenomenon from an RL angle (RL redistributes probability mass to lift the correct answer into greedy generation) — one explains the same "unlocking of locked parametric knowledge" with reasoning as an inference-time lever, the other with RL as a training-time lever.

- **prev** [Learning to Reason with LLMs](240912_blog_learning_to_reason_with_llms_openai.md) · 240912 — Establishes test-time reasoning as a learnable capability — this piece dissects it narrowed to single-hop recall
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128 — The starting point for CoT traces' performance effect — this piece dissects it mechanistically as computational buffer + priming
- **next** [Reasoning Fine-Tuning Induces Persistent Latent Policy States](260720_Paper_Reasoning_Fine_Tuning_Induces_Persistent_Latent_Policy_States.md) · 260720
- **next** [Empty shelves or lost keys? Recall is the bottleneck for parametric factuality](../context_memory/260812_Blog_Empty_Shelves_Or_Lost_Keys_Recall_Is_The_Bottleneck_For_Parametric_Factuality.md) · 260812 — same org's direct predecessor asserting the storage-vs-recall distinction; this turns it into population statistics via WikiProfile
- **rival** [Beyond Reasoning: Reinforcement Learning Unlocks Parametric Knowledge in LLMs](../model_training/260508_Paper_Beyond_Reasoning_RL_Unlocks_Parametric_Knowledge_LLMs.md) · 260508 — The same 'unlocking latent parametric knowledge' — reasoning (inference time) vs RL (redistributing probability mass at training time)
- **see also** [Navigating Unreliable Parametric and Contextual Knowledge: Explicit Knowledge Conflict Resolution for LLM Inference](../context_memory/260618_Paper_Navigating_Unreliable_Parametric_And_Contextual_Knowledge_Explicit_Knowledge_Conflict_Resolution_For_LLM_Inference.md) · 260618
