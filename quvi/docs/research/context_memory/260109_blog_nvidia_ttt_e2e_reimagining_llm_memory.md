# Reimagining LLM Memory: Using Context as Training Data Unlocks Models That Learn at Test-Time

**Source** NVIDIA · 2026-01-09 · [original](https://developer.nvidia.com/blog/reimagining-llm-memory-using-context-as-training-data-unlocks-models-that-learn-at-test-time) · Yu Sun (NVIDIA researcher; also a postdoc at **Stanford**), Yejin Choi (distinguished scientist, Language and Cognition Research, NVIDIA)
**Difficulty** L4 · **Verdict** CORE
- **Paper / code**: "End-to-End Test-Time Training for Long Context" — both public; "all experiments can be reproduced using the code and datasets in our public repo"

## Summary
- Test-Time Training with End-to-End formulation (TTT-E2E) compresses long context into model weights by next-token prediction, so inference latency stays constant however long the context grows.
- It takes both sides of a trade-off: full attention scales loss well but latency linearly, RNNs invert that — TTT-E2E gets best-in-class loss scaling at constant latency.
- The authors frame this as the first sign of life on long-context scaling, with no wall observed — a first-of-its-kind claim, not an incremental one.

## Progression
After [Continual Learning in Token Space](251211_Continual_Learning_In_Token_Space.md) analyzed the fundamental trade-off between weight updates vs. context-based learning and introduced the sleep-time compute concept, this post introduces a concrete implementation that uses context as training data at test time to update weights directly. It empirically demonstrates the feasibility of weight-based learning.

- **prev** [Continual Learning in Token Space](251211_Continual_Learning_In_Token_Space.md) · 251211
- **prev** [Mamba: Linear-Time Sequence Modeling with Selective State Spaces](../foundations/231201_Mamba_Linear_Time_Sequence_Modeling_Selective_State_Spaces.md) · 231201 — NVIDIA TTT reframes LLM memory over the selective-state-space lineage
- **next** [Dynamic Long Context Reasoning over Compressed Memory via RL](260209_Dynamic_Long_Context_Reasoning_Compressed_Memory_Via_RL.md) · 260209
- **peer** [Memory and Continual Learning: Engram's Dan Biderman and Jessy Lin](260624_Blog_Memory_And_Continual_Learning_Engram_Dan_Biderman_Jessy_Lin.md) · 260624 · [Cartridges: Lightweight and general-purpose long context representations via self-study](250606_Paper_Cartridges_Lightweight_General_Purpose_Long_Context_Representations_Via_Self_Study.md) · 250606
