# From Context to Skills: Can Language Models Learn from Context Skillfully?

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.27660) · Shuzheng Si, Haozhe Zhao, Yu Lei, Qingyi Wang, Dingwei Chen, Zhitong Wang, Zhenhailong Wang, Kangyang Luo, Zheng Wang, Gang Chen, Fanchao Qi, Minjia Zhang, Maosong Sun (Tsinghua · DeepLang AI · UIUC · Fudan · CUHK; code at `S1s-Z/Ctx2Skill`)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Many real-world tasks require the LM to handle complex context beyond its parametric knowledge, so context learning — learning directly from context — is needed. The natural solution is inference-time skill augmentation — extracting rules and procedures from context as natural-language skills. However, manual skill annotation over long, technical context is costly, and external feedback for automated skill construction is also absent. This paper proposes Ctx2Skill — a self-evolving framework that autonomously discovers, refines, and selects context-specific skills without human supervision or external feedback. At its core is a multi-agent self-play loop, and Cross-time Replay prevents adversarial collapse. Evaluated on **four context-learning task categories** of CL-bench, it consistently improves the solving rate across backbone models — **GPT-4.1 11.1% → 16.5%, GPT-5.1 21.1% → 25.8%, GPT-5.2 18.2% → 21.4%**.

*(Reading position, ours not the paper's: this sits after [「Context Engineering 2.0」(251030)](251030_context_engineering.md) in the LLM-1 progression — where that piece framed context engineering systematically, this one converts context into reusable skills through self-evolution.)*

⚠️ **Two scope facts that change how the result reads.**
- **A skill set is per-*context*, not per-domain or per-deployment.** `S*_R` "is produced once per context C and reused across all |T| unseen tasks" **over that same context**. There is no accumulation across documents, customers, or time — the framework distils one long document into one Markdown skill file. This is a much narrower artifact than a growing skill library.
- **Absolute solving rates are low and the scoring is all-or-nothing.** The best frontier model without skills reaches only **21.1%** overall (GPT-5.1); a task counts as solved only when *every* rubric passes. So "+5.4 points" is a real gain on a benchmark where roughly four-fifths of tasks remain unsolved either way. *(The paper's own abstract writes GPT-5.1's baseline as 21.2% while Table 1 says 21.1%.)*

## Progression
- **prev** [Context Engineering 2.0](251030_context_engineering.md) · 251030
- **prev** [Reflective Context Learning: Studying the Optimization Primitives of Context Space](260403_Reflective_Context_Learning_Optimization_Primitives_Context_Space.md) · 260403
- **prev** [Escaping the Context Bottleneck: Active Context Curation for LLM Agents via Reinforcement Learning](260413_Escaping_Context_Bottleneck_Active_Context_Curation_RL.md) · 260413
- **prev** [Memory Transfer Learning: How Memories are Transferred Across Domains in Coding Agents](260415_Memory_Transfer_Learning_Memories_Transferred_Across_Domains_Coding_Agents.md) · 260415
- **next** [SkillRAE: Agent Skill-Based Context Compilation for Retrieval-Augmented Execution](260511_SkillRAE_Agent_Skill_Based_Context_Compilation_Retrieval_Augmented_Execution.md) · 260511
