# Rose-SQL: Role-State Evolution Guided Structured Reasoning for Multi-Turn Text-to-SQL

**Source** arXiv preprint · 2026-05-05 · [original](https://arxiv.org/abs/2605.03720) · Le Zhou, Feng Yao, Fengcai Qiao, Bo Xu, Fangyuan Wang, Boyan Xu — National University of Defense Technology (Systems Engineering · Advanced Interdisciplinary Studies), Institute of Automation CAS, Guangdong University of Technology _(affiliations added 2026-08-01)_
**Difficulty** L2 · **Verdict** CORE

## Abstract

Multi-turn text-to-SQL carries a heavier reasoning burden than single-turn because it must track the schema references and intent shifts that accumulate over the flow of a conversation rather than a one-off query. This paper proposes the training-free framework Rose-SQL, which leverages a small LRM (Large Reasoning Model) with in-context learning alone to enable context-dependent parsing. The core idea is **Role-State** — a structural blueprint bridging schema linking and SQL generation, encoded as a **ten-dimensional binary indicator vector** over the structural roles present in the target query. Rose-SQL *"traces the evolution of Role-State through historical context via structural isomorphism checks, guiding the model to infer the possible SQL composition for the current question through **verified interaction trajectories**."*

🔴 **Corrected 2026-08-01 — the scale claim was flattened.** The abstract's actual claim is scale-conditional: Rose-SQL *"outperforms in-context learning baselines **at the 4B scale** and substantially surpasses state-of-the-art fine-tuned models **at the 8B and 14B scales**, while showing consistent gains on additional reasoning backbones."* The previous version's "surpasses the baseline across various scales… on larger models exceeds the fine-tuned SOTA" lost the threshold: at 4B the method beats *prompting* baselines but **not** the fine-tuned SOTA.

🔴 **"Training-free" does not mean data-free** _(added 2026-08-01 — the single most consequential omission)_. The evolutionary trajectories are retrieved **from the labelled training set**, not from the current conversation's own prior turns: *"we first retrieve candidate **training dialogues** 𝒟ₘ"*, and *"Role-States are **precomputed for all training samples**."* Appendix E confirms an **offline stage** — *"the offline generation of Role-State Reasoning for **training data construction**"* — in which an LRM is prompted with `(question, database, Roles, SQL)` to deduce a reasoning trace for every training example. So Rose-SQL requires **no weight updates but a fully annotated multi-turn corpus with gold SQL**, plus one offline LRM pass over it.

## Progression
- **prev** [SParC: Cross-Domain Semantic Parsing in Context](190605_SParC_Cross_Domain_Semantic_Parsing_in_Context.md) · 190605
- **prev** [Track-SQL: Enhancing Generative Language Models with Dual-Extractive Modules for Schema and Context Tracking in Multi-turn Text-to-SQL](260306_Track_SQL_Multi_Turn_Context_Tracking.md) · 260306
