# Stuffing Context is not Memory, Updating Weights is

**Source** AI Engineer · 2025-12-29 · [original](https://www.youtube.com/watch?v=Jty4s9-Jb78) · AI Engineer, Jack Morris (Chroma)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Stuffing context is not memory: real memory is knowledge written into the weights, and it is the one option almost nobody is working on.
- Both alternatives have hard ceilings — context collapses as irrelevant tokens pile up, and embeddings are domain-brittle, relationally blind, and invertible back to ~90% of the source text.
- The path forward is synthetic continued pre-training plus parameter-efficient injection (LoRA, prefix tuning, memory layers), spending a model's fixed capacity on domain knowledge instead.

## Progression
This post is a direct answer to the core question of the model_training category—"when context engineering's ceiling comes into view, will weight adjustment become the next option?" If [「Is Fine-Tuning Still Valuable?」](240327_Is_Fine_Tuning_Still_Valuable.md) presents an eval system as a precondition for fine-tuning, and [「10 Foot Guns in Fine-Tuning」](250122_10_Foot_Guns_In_Fine_Tuning_And_Few_Shots.md) systematizes the practical pitfalls, this post **empirically proves the fundamental limits of context/RAG** and presents synthetic data + parameter-efficient weight injection as a concrete alternative. If [「Training As We Know It Will End」](../foundations/260208_Training_As_We_Know_It_Will_End.md) foreshadowed a shift in the training paradigm, this post provides **the research-grounded basis for "why weight training is essential."**

- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617
- **prev** [Is Fine-Tuning Still Valuable?](240327_Is_Fine_Tuning_Still_Valuable.md) · 240327
- **prev** [10 Foot Guns in Fine-Tuning and Few-Shots](250122_10_Foot_Guns_In_Fine_Tuning_And_Few_Shots.md) · 250122
- **prev** [Fine-Tuning Embedding Models for Enterprise RAG](250306_Fine_Tuning_Embedding_Models_Enterprise_RAG.md) · 250306
- **next** [Training as we know it might end](../foundations/260208_Training_As_We_Know_It_Will_End.md) · 260208
- **next** [Synthetic Pretraining](260208_Synthetic_Pretraining.md) · 260208
- **next** [Weightless Fine-Tuning: Personalizing LLMs via Logit-Space Transport](260811_Paper_Weightless_Fine_Tuning_Personalizing_LLMs_Via_Logit_Space_Transport.md) · 260811 — context-vs-weights dichotomy that this paper shows is not exhaustive
- **rival** [When Does Continual Learning Require Learning](260708_Paper_When_Does_Continual_Learning_Require_Learning.md) · 260708 — partially refutes: compression buys no learning, but prompt methods do learn the current stage and RL beats distillation on updates
- **rival** [Lessons from Studying Every Memory System — Shlok Khemani, Independent](../context_memory/260812_Blog_Lessons_From_Studying_Every_Memory_System_Shlok_Khemani.md) · 260812 — Morris says real memory is weights not context; Khemani agrees the running-profile loop runs outside the weights but argues it is already continual learning, and whether it moves inside is economic not architectural
- **peer** [Rich Sutton and Khurram Javed: Why AI Models Stop Learning, and How to Start It Again](../foundations/260818_Blog_Why_AI_Models_Stop_Learning_And_How_To_Start_It_Again_Sutton_Javed.md) · 260818
