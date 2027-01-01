# Does RAG Know When Retrieval Is Wrong? Diagnosing Context Compliance under Knowledge Conflict

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.14473) · Yihang Chen, Pin Qian, Su Wang, Sipeng Zhang, Huan Xu, Shuhuai Lin, Xinpeng Wei (Carnegie Mellon University · UC San Diego · Georgia Tech)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper diagnoses how the answer is affected when retrieved context in a RAG system conflicts with the model's internal knowledge.
**Where [ProactAgent(260422)](260422_ProactAgent_Ask_Only_When_Needed_Proactive_Retrieval.md) learned "when to retrieve" via RL to control the retrieval timing, this paper goes one step further and diagnoses "does the model know when the retrieved context is wrong" with Context-Driven Decomposition (CDD) — an inference-time probe measuring how retrieved context *causally* shapes answers under conflict.**
Three findings: (1) worst-case compliance is severe — on misconception-injected TruthfulQA standard RAG collapses to **15.0%**, and CDD recovers it to **62.0%**; (2) on the 4,500-sample Epi-Scale adversarial benchmark CDD lifts macro accuracy **63.0% → 78.1%**, but the gain is *highly uneven by conflict type* — huge on Entity Swap (58.4→88.0) and Logical Contradiction (56.0→83.2), nearly nil on Temporal Shift (68.8→71.3) and Distractor Evidence (68.8→69.9); (3) the accuracy gain transfers to the Claude family but the **causal signal does not** — mistake-injection sensitivity is 64.1% on Gemini vs a [−3%, +7%] band on Claude, so the mechanism behind the transfer is unresolved.

## Progression
- **prev** [Ask Only When Needed: Proactive Retrieval from Memory and Skills for Experience-Driven Lifelong Learning](260422_ProactAgent_Ask_Only_When_Needed_Proactive_Retrieval.md) · 260422
- **prev** [Self-RAG: Learning to Retrieve, Generate, and Critique through Self-Reflection](231017_Self_RAG_Learning_To_Retrieve_Generate_Critique.md) · 231017
- **prev** [RAGAS: Automated Evaluation of Retrieval Augmented Generation](230926_RAGAS_Automated_Evaluation_Retrieval_Augmented_Generation.md) · 230926 — RAGAS faithfulness assumes context is correct -> evaluates conflicting/wrong context, compliance-vs-resistance balance
- **next** [Navigating Unreliable Parametric and Contextual Knowledge: Explicit Knowledge Conflict Resolution for LLM Inference](260618_Paper_Navigating_Unreliable_Parametric_And_Contextual_Knowledge_Explicit_Knowledge_Conflict_Resolution_For_LLM_Inference.md) · 260618 — conflict diagnosis vs explicit resolution
- **next** [Trust or Abstain? A Self-Aware RAG Approach](260520_Paper_Trust_Or_Abstain_Self_Aware_RAG_SABER.md) · 260520
- **next** [Knowing Before Answering: Decoding Language Models for Reliable RAG](260827_Paper_Knowing_Before_Answering_Decoding_Language_Models_For_Reliable_RAG.md) · 260827 — diagnosed context compliance under knowledge conflict after the fact; this makes conflict a class of its own that a pre-generation router separates from insufficiency
- **peer** [Whose Facts Win? LLM Source Preferences under Knowledge Conflicts](260107_Paper_Whose_Facts_Win_LLM_Source_Preferences_Under_Knowledge_Conflicts.md) · 260107 · [Evidence Interfaces Shape How Retrieval-Augmented Readers Use Support](260719_Paper_Evidence_Interfaces_Shape_How_Retrieval_Augmented_Readers_Use_Support.md) · 260719
- **see also** [AI Agents Do Not Fail Alone: The Context Fails First](260715_Paper_AI_Agents_Do_Not_Fail_Alone_The_Context_Fails_First.md) · 260715
