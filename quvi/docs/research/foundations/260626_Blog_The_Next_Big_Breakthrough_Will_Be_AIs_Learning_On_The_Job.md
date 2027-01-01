# The next big breakthrough will be AIs learning on the job

**Source** Dwarkesh Patel · 2026-06-26 · [original](https://www.dwarkesh.com/p/the-next-paradigm) · Dwarkesh Patel (Dwarkesh Podcast)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Labs bet that scaling millions of verifiable tasks across thousands of RL environments makes general capability emerge, while discarding the most valuable data — what surfaces in deployment.
- RL scaling works only where a domain is both verifiable and grindable; the economically important domains are neither, so they demand genuine sample efficiency instead.
- The prescription is learning on the job — on-policy self-distillation and dreaming — rather than more RLVR, whose long-horizon and cross-domain generalization he doubts.

## Progression
This post is the item where Dwarkesh's continual-learning progression crosses *from diagnosis to prescription*. The starting point, 「Why I don't think AGI is right around the corner (250801)」, identified the absence of continual learning (on-the-job learning) as the core AGI bottleneck but offered no mechanism, and [The data black hole at the center of AI](260619_Blog_The_Data_Black_Hole_At_The_Center_Of_AI.md) sharpened that bottleneck into a sample-efficiency black hole. This post lays a **concrete mechanism (OPSD, dreaming)** and a **shift in stance on RLVR** on top of that diagnosis — where before it was diagnosis-only ("continual learning is missing"), now it offers as a prescription OPSD, which distills session learning into weights via dense per-token supervision without an outer-loop reward. It contrasts with [Richard Sutton – Father of RL thinks LLMs are a dead end](250926_richard_sutton_rl_llms_dead_end_dwarkesh.md), which saw the RL paradigm itself as the LLM's limit — where Sutton speaks of discarding the LLM line, Dwarkesh sketches an incremental path that adds an on-the-job learning axis on top of the LLM.

- **prev** [The data black hole at the center of AI](260619_Blog_The_Data_Black_Hole_At_The_Center_Of_AI.md) · 260619 — Sharpens the sample-efficiency black hole — this piece adds a mechanism and a shift in stance on RLVR on top
- **prev** [RLVR might be disproportionately bad at science](260516_Blog_RLVR_Might_Be_Disproportionately_Bad_At_Science.md) · 260516 — opening installment of the same author's verifiability arc; the later post adds the verifiable-vs-grindable split
- **next** [8 Predictions for the Era of Continual Learning](260807_Blog_8_Predictions_For_The_Era_Of_Continual_Learning.md) · 260807 — AF(blog)-CL stage 3: the on-the-job-learning prescription; this post takes the industrial-structure consequences
- **next** [AI researchers debate how close we are to recursive self-improvement](260911_Blog_AI_Researchers_Debate_How_Close_We_Are_To_Recursive_Self_Improvement.md) · 260911 — Learning on the Job prescribes on-the-job weight updates; this panel says continually training one base stalls on plasticity loss and catastrophic forgetting, so labs retrain new bases
- **next** [The sleep framework: A new way for LLMs to retain knowledge in continual learning](261027_Blog_The_Sleep_Framework_A_New_Way_For_LLMs_To_Retain_Knowledge_In_Continual_Learning.md) · 261027 — Dwarkesh prescribed on-policy self-distillation plus dreaming for on-the-job learning; Google ships both as a wake/sleep/dream cycle that consolidates into unlocked low-rank experts and beats OPSD as a baseline
- **rival** [Continual Learning in Token Space](../context_memory/251211_Continual_Learning_In_Token_Space.md) · 251211 — Where continual learning lives — token/context space vs OPSD weight updates
- **peer** [Learning on the Job: The Future of Post-Training — Raymond Feng, Applied Compute](../model_training/260731_Blog_Learning_On_The_Job_The_Future_Of_Post_Training_Raymond_Feng.md) · 260731
- **see also** [Richard Sutton – Father of RL thinks LLMs are a dead end](250926_richard_sutton_rl_llms_dead_end_dwarkesh.md) · 250926
