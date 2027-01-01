# Beyond a Single Model: Building Mixture-of-Models Systems with vLLM Semantic Router

**Source** vLLM Semantic Router Team · 2026-07-21 · [original](https://vllm.ai/blog/2026-07-21-vllm-sr-new-chapter-mom) · vLLM Semantic Router Team (vLLM)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Routing is reframed as Mixture-of-Models: the composite stops being a mechanism inside serving and becomes a versioned model architecture with a published interface.
- The proposal is that such a system expose a handful of named operating points, each a versioned contract declaring an objective and a budget rather than a hidden router preset.
- Reproducibility is the test it sets itself: a bundle/binding/resolution-lock/run-record lifecycle should pin a composite the way a checkpoint hash pins a single model.

## Progression
This is the sixth installment in the project's serving-side routing line and reads as its retrospective-plus-manifesto. 「The Workload-Router-Pool Architecture for LLM Inference Optimization: A Vision Paper from the vLLM Semantic Router Project」 laid out the three-variable design matrix that this post reuses verbatim as its architectural frame. 「vLLM Semantic Router v0.2 Athena: ClawOS, Model Refresh, and the System Brain」 expanded the control scope from intent classification to model selection, memory, RAG, and multimodality. 「vLLM Semantic Router v0.3 Themis: From Signals to Stateful Production Routing」 added stateful routing, replay, session continuity, and unified configuration — the point at which routing decisions became reproducible across turns. 「Beyond One Model: Fusion in vLLM Semantic Router」 and [「Micro-Agent: Beat Frontier Models with Collaboration inside Model API」](260629_Blog_Micro_Agent_Beat_Frontier_Models_With_Collaboration_Inside_Model_API.md) moved the router from selecting *models* to selecting *collaboration patterns*. This post's delta over all of them is the stance rather than a mechanism: the composite becomes the product, gets a version, gets published operating points, and gets a reproducibility lifecycle.

- **prev** [Micro-Agent: Beat Frontier Models with Collaboration inside Model API](260629_Blog_Micro_Agent_Beat_Frontier_Models_With_Collaboration_Inside_Model_API.md) · 260629 — router selects collaboration patterns; here the composite itself becomes a versioned model identity
- **prev** fusion as a mechanism vs MoM as a published, versioned model architecture
- **prev** stateful routing and replay generalized into a bundle/binding/resolution-lock/run-record portability lifecycle
- **peer** [How Cursor Router chooses the right model for the task](260806_Blog_How_Cursor_Router_Chooses_The_Right_Model_For_The_Task.md) · 260806
- **see also** [Session-Aware Agentic Routing: Continuity-Aware Model Selection for Long-Horizon LLM Agents](260602_Blog_Session_Aware_Agentic_Routing_Continuity_Aware_Model_Selection.md) · 260602
