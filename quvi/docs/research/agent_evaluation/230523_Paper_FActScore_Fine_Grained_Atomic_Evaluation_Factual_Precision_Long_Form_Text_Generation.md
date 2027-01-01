# FActScore: Fine-grained Atomic Evaluation of Factual Precision in Long Form Text Generation

**Source** EMNLP 2023 · 2023-05-23 · [original](https://arxiv.org/abs/2305.14251) · Sewon Min, Xinxi Lyu, Pang Wei Koh, Luke Zettlemoyer, Hannaneh Hajishirzi (University of Washington), Kalpesh Krishna, Mohit Iyyer (University of Massachusetts Amherst), Hannaneh Hajishirzi (Allen Institute for AI), Mike Lewis, Wen-tau Yih (Meta AI)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper proposes **FActScore**, a fine-grained metric for measuring factual precision in long-form text generation. The core idea is to decompose the generated output into a series of **atomic facts** and compute the fraction of those atomic facts that are supported by a reliable knowledge source (Wikipedia). Unlike existing metrics that produce a single holistic score, it judges support at the claim level, so it can localize which part is a hallucination. A human evaluation of three commercial systems (InstructGPT, ChatGPT, PerplexityAI) on people-biography generation finds ChatGPT's factual precision is only 58.3%, confirming that a substantial portion of generations are unsupported. The paper then presents an automated estimator agreeing with human judgment within less than 2% error and uses it to evaluate **6,500 generations from 12 further LMs** — human annotation of that scale would have cost ~$26,000.

## Progression
- **next** [TofuEval: Evaluating Hallucinations of LLMs on Topic-Focused Dialogue Summarization](240220_Paper_TofuEval_Evaluating_Hallucinations_LLMs_Topic_Focused_Dialogue_Summarization.md) · 240220 — claim-level atomic verification lineage carried from open-domain long-form to grounded topic-scoped dialogue
- **rival** [AlignScore: Evaluating Factual Consistency with a Unified Alignment Function](230526_Paper_AlignScore_Evaluating_Factual_Consistency_Unified_Alignment_Function.md) · 230526 — fine-grained atomic precision vs holistic alignment score
- **peer** [MiniCheck: Efficient Fact-Checking of LLMs on Grounding Documents](240416_Paper_MiniCheck_Efficient_Fact_Checking_LLMs_On_Grounding_Documents.md) · 240416 · [FactGraph: Evaluating Factuality in Summarization with Semantic Graph Representations](220413_Paper_FactGraph_Evaluating_Factuality_In_Summarization_With_Semantic_Graph_Representations.md) · 220413 · [GraphEval: A Knowledge-Graph Based LLM Hallucination Evaluation Framework](240715_Paper_GraphEval_Knowledge_Graph_Based_LLM_Hallucination_Evaluation_Framework.md) · 240715
- **see also** [SummExecEdit: A Factual Consistency Benchmark in Summarization with Executable Edits](241217_Paper_SummExecEdit_Factual_Consistency_Benchmark_Summarization_Executable_Edits.md) · 241217
