# Justice or Prejudice? Quantifying Biases in LLM-as-a-Judge

**Source** arXiv preprint · 2024-10-03 · [original](https://arxiv.org/abs/2410.02736) · Jiayi Ye, Yanbo Wang, Yue Huang, Dongping Chen, Qihui Zhang, Nuno Moniz, Tian Gao, Werner Geyer, Chao Huang, Pin-Yu Chen, Nitesh V. Chawla, Xiangliang Zhang (University of Notre Dame, University of Washington, Peking University, IBM Research, University of Hong Kong)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper systematically identifies 12 bias types inherent in the LLM-as-a-Judge approach — i.e., using an LLM as an automated evaluator — and quantifies each bias with an automated framework called **Calm**. (⚠️ The paper writes the name as `Calm` and **never expands it** — "Comprehensive Assessment" appears zero times, and "Multimodal" only in cited reference titles. An earlier version of this doc carried an invented expansion, "Comprehensive Assessment of LLM biases in Multimodal evaluation", which also contradicted its own text-only limitation.) The key finding is that even high-performance models such as GPT-4o and Claude-3.5 exhibit severe bias on certain tasks, arguing that even a model with high overall performance must have its reliability separately verified when used as a judge. `Calm` measures the change in judgment before and after bias injection through principled automated perturbation (input modification), and computes a Robustness Rate (RR) and a Consistency Rate (CR) for each bias. Experiments were conducted on three categories of datasets — fact-related, refinement-aware, and alignment — and confirmed that the alignment dataset is more vulnerable to bias than the fact-based dataset.

## Progression
- **prev** [Judging LLM-as-a-Judge with MT-Bench and Chatbot Arena](230609_Paper_Judging_LLM_As_A_Judge_With_MT_Bench_And_Chatbot_Arena.md) · 230609 — CALM extends the judge bias MT-Bench first documented into a 12-type taxonomy
- **prev** [LLM Evaluators Recognize and Favor Their Own Generations](240415_Paper_LLM_Evaluators_Recognize_And_Favor_Their_Own_Generations.md) · 240415 — CALM's 12-type bias taxonomy vs this paper's single-bias causal mechanism (recognition -> preference)
- **next** [A Diagnostic Framework and Multi-Evaluator Audit of Evaluator-Driven Preference Dynamics in Self-Adapting LLM Agents](260629_Paper_Diagnostic_Framework_Multi_Evaluator_Audit_Evaluator_Driven_Preference_Dynamics.md) · 260629 — snapshot bias taxonomy vs coupling instability
- **peer** [Self-Preference Bias in LLM-as-a-Judge](241029_Paper_Self_Preference_Bias_In_LLM_As_A_Judge.md) · 241029
- **see also** [G-Eval: NLG Evaluation using GPT-4 with Better Human Alignment](230329_Paper_G_Eval_NLG_Evaluation_GPT4_Better_Human_Alignment.md) · 230329
