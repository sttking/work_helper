# Compiling Agentic Workflows into LLM Weights: Near-Frontier Quality at Two Orders of Magnitude Less Cost

**Source** arXiv preprint · 2026-05-22 · [original](https://arxiv.org/abs/2605.22502) · Simon Dennis, Rivaan Patil, Kevin Shabahang, Hao Guo (affiliations not specified on arXiv page)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Agent orchestration frameworks have exploded, but prior work shows that embedding the procedure directly into model weights is effective. One step above the declarative prompt-optimization flow of the DSPy line — it compiles the procedure itself into the weights. The authors identify and empirically dissolve three perceived barriers (context consumption, model dependency, proprietary exposure) that block adoption of this "subterranean agent" approach. Evaluating three complex workflows — travel booking (14 nodes), Zoom support (14 nodes + product-specific knowledge), insurance claims (55 nodes, 6 decision hubs) — they show that compiling a workflow into weights achieves near-frontier quality at two orders of magnitude less cost. The runtime does not perform step orchestration; the model itself becomes the workflow.

## Progression
- **prev** [Are Large Language Models Good Prompt Optimizers?](../context_memory/240203_Paper_Are_LLMs_Good_Prompt_Optimizers.md) · 240203 — Are LLMs Good Optimizers proposes Automatic Behavior Optimization (optimize behavior not prompts); Compiling into Weights realizes this by baking procedure into weights
- **rival** [TextReg: Mitigating Prompt Distributional Overfitting via Regularized Text-Space Optimization](../context_memory/260520_Paper_TextReg_Mitigating_Prompt_Distributional_Overfitting_Regularized_Text_Space.md) · 260520 — Two escapes from prompt overfitting: regularize the context (TextReg) vs abandon context and distill procedure into weights (Compiling into Weights)
- **rival** [GEPA: Reflective Prompt Evolution Can Outperform Reinforcement Learning](../context_memory/250725_Paper_GEPA_Reflective_Prompt_Evolution_Outperform_RL.md) · 250725 — GEPA: reflection in prompt space beats RL; Compiling into Weights: bake procedure into weights instead — opposing answers to 'context vs weights'
