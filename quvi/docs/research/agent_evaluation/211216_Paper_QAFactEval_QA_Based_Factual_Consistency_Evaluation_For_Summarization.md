# QAFactEval: Improved QA-Based Factual Consistency Evaluation for Summarization

**Source** NAACL 2022 · 2021-12-16 · [original](https://arxiv.org/abs/2112.08542) · Alexander R. Fabbri, Chien-Sheng Wu, Wenhao Liu, Caiming Xiong (Salesforce Research)
**Difficulty** L2 · **Verdict** KEEP

## Abstract

This paper compares two families of metrics for evaluating the factual consistency of text summarization systems — entailment/NLI-based and QA-based — and proposes QAFactEval, an optimized QA-based metric. Prior work has reached conflicting conclusions when comparing the performance of the two families, which stems from inconsistencies in experimental setup. This paper shows that the performance of a QA-based metric depends heavily on component choices — in particular question generation (QG) and answerability classification — and assembles QAFactEval, a pipeline whose components are carefully selected. On the SummaC benchmark, QAFactEval achieves an average 14% improvement over prior QA-based metrics and also surpasses the best entailment-based metric. It further shows that QA-based and entailment-based metrics provide complementary signals, and that a metric combining the two families exceeds either family alone.

## Progression
- **prev** [QuestEval: Summarization Asks for Fact-based Evaluation](210323_Paper_QuestEval_Summarization_Asks_For_Fact_Based_Evaluation.md) · 210323 — QuestEval's QG+QA (precision + recall + saliency) → QAFactEval as the precision-optimized successor
- **next** [AlignScore: Evaluating Factual Consistency with a Unified Alignment Function](230526_Paper_AlignScore_Evaluating_Factual_Consistency_Unified_Alignment_Function.md) · 230526 — AlignScore unifies NLI+QA into a single alignment function; QAFactEval demonstrates the two signals' complementarity
- **next** [Multi-round, Chain-of-thought Post-editing for Unfaithful Summaries](250120_Paper_Multi_Round_Chain_Of_Thought_Post_Editing_For_Unfaithful_Summaries.md) · 250120 — unlinked text mention: uses QAFactEval as its primary post-edit metric and benchmarks its LLM critic against QAFactEval as prior SOTA (Table 1)
- **rival** [LongDocFACTScore: Evaluating the Factuality of Long Document Abstractive Summarisation](230921_Paper_LongDocFACTScore_Evaluating_Factuality_Of_Long_Document_Abstractive_Summarisation.md) · 230921 — Handling long documents: retrieval-based vs a truncation-bound QA metric
- **peer** [MiniCheck: Efficient Fact-Checking of LLMs on Grounding Documents](240416_Paper_MiniCheck_Efficient_Fact_Checking_LLMs_On_Grounding_Documents.md) · 240416
