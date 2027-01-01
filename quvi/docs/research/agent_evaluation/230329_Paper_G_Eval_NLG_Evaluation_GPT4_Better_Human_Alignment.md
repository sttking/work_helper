# G-Eval: NLG Evaluation using GPT-4 with Better Human Alignment

**Source** EMNLP 2023 · 2023-03-29 · [original](https://arxiv.org/abs/2303.16634) · Yang Liu, Dan Iter, Yichong Xu, Shuohang Wang, Ruochen Xu, Chenguang Zhu (Microsoft)
**Difficulty** L2 · **Verdict** CORE

## Abstract

G-Eval proposes an LLM-as-judge framework that evaluates the quality of NLG (Natural Language Generation) outputs without a reference text. Using GPT-4 as the backbone, it overcomes the limitations of existing reference-based metrics (BLEU, ROUGE) by automatically generating evaluation criteria via chain-of-thought (CoT) and then computing scores in a form-filling manner. On the summarization task it records a Spearman correlation of 0.514 on the SummEval benchmark, clearly surpassing the previous best method, UniEval (0.474). However, a self-bias (LLM-text bias) is observed whereby the LLM consistently scores LLM-generated text higher than human-written text, and the authors explicitly note the risk of self-reinforcement if this is used as a reward signal.

## Progression
- **next** [COSMIC: Mutual Information for Task-Agnostic Summarization Evaluation](240229_Paper_COSMIC_Mutual_Information_Task_Agnostic_Summarization_Evaluation.md) · 240229
- **next** [Trust or Escalate: LLM Judges with Provable Guarantees for Human Agreement](240725_Paper_Trust_Or_Escalate_LLM_Judges_Provable_Guarantees_Human_Agreement.md) · 240725 — G-Eval establishes LLM-as-judge via aggregate human correlation; Trust-or-Escalate replaces it with a per-instance distribution-free guarantee
- **next** [DeepResearch Bench: A Comprehensive Benchmark for Deep Research Agents](250613_Paper_DeepResearch_Bench_Comprehensive_Benchmark_For_Deep_Research_Agents.md) · 250613 — RACE is G-Eval plus a reference anchor to defeat score compression; validates on pairwise preference rather than score correlation
- **rival** [Towards a Unified Multi-Dimensional Evaluator for Text Generation](221013_Paper_UniEval_Unified_Multi_Dimensional_Evaluator_Text_Generation.md) · 221013 — reference-free multi-dim eval: GPT-4 CoT judge vs Boolean-QA evaluator
- **rival** [AlignScore: Evaluating Factual Consistency with a Unified Alignment Function](230526_Paper_AlignScore_Evaluating_Factual_Consistency_Unified_Alignment_Function.md) · 230526 — Consistency scoring: LLM judge vs a discriminative alignment metric
- **see also** [Justice or Prejudice? Quantifying Biases in LLM-as-a-Judge](241003_Paper_Justice_Or_Prejudice_Quantifying_Biases_In_LLM_As_A_Judge.md) · 241003 · [Is Summary Useful or Not? An Extrinsic Human Evaluation of Text Summaries on Downstream Tasks](230524_Paper_Is_Summary_Useful_Or_Not_Extrinsic_Human_Evaluation_Downstream_Tasks.md) · 230524
- **theoretical_motivation** [Self-Preference Bias in LLM-as-a-Judge](241029_Paper_Self_Preference_Bias_In_LLM_As_A_Judge.md) · 241029 · [LLM Evaluators Recognize and Favor Their Own Generations](240415_Paper_LLM_Evaluators_Recognize_And_Favor_Their_Own_Generations.md) · 240415
