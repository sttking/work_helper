# SummExecEdit: A Factual Consistency Benchmark in Summarization with Executable Edits

**Source** arXiv preprint · 2024-12-17 · [original](https://arxiv.org/abs/2412.13378) · Onkar Thorat, Philippe Laban, Chien-Sheng Wu (Salesforce AI Research)
**Difficulty** L3 · **Verdict** KEEP

## Abstract

The paper proposes SummExecEdit, a benchmark that systematically evaluates not only whether an LLM can detect factual inconsistency in a summary but also **whether it can correctly explain the error and localize its position**. **It extends the detection-only lineage of 「SummaC (211118)」 and [MiniCheck (240416)](240416_Paper_MiniCheck_Efficient_Fact_Checking_LLMs_On_Grounding_Documents.md) by requiring the model to also *explain and localize* the inconsistency, not merely flag it.** There are two key contributions. First, it automatically generates subtly inconsistent summaries via "executable edits" — controlled transformation operations that replace a specific substring in the source text — to build a high-quality benchmark of 4,241 instances (2,121 inconsistent / 2,120 consistent). Second, evaluating more than 20 LLMs, it finds a large gap between detection-only performance and joint detection+explanation performance, and that **45.4% of incorrect explanations are misattribution that points to a part entirely unrelated to the error**. More than half of the models fail on over 30% of the benchmark items, showing that current LLMs' explanation/localization ability lags markedly behind their detection ability.

## Progression
- **peer** [MiniCheck: Efficient Fact-Checking of LLMs on Grounding Documents](240416_Paper_MiniCheck_Efficient_Fact_Checking_LLMs_On_Grounding_Documents.md) · 240416
- **see also** [Multi-round, Chain-of-thought Post-editing for Unfaithful Summaries](250120_Paper_Multi_Round_Chain_Of_Thought_Post_Editing_For_Unfaithful_Summaries.md) · 250120 · [Detect, Remask, Repair: Diffusion Editing for Faithful Summarization of Evolving Contexts](260611_Paper_Detect_Remask_Repair_Diffusion_Editing_Faithful_Summarization_Evolving_Contexts.md) · 260611 · [FActScore: Fine-grained Atomic Evaluation of Factual Precision in Long Form Text Generation](230523_Paper_FActScore_Fine_Grained_Atomic_Evaluation_Factual_Precision_Long_Form_Text_Generation.md) · 230523
