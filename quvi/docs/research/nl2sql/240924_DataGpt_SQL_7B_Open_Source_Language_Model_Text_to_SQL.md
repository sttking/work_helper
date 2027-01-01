# DataGpt-SQL-7B: An Open-Source Language Model for Text-to-SQL

**Source** arXiv preprint · 2024-09-24 · [original](https://arxiv.org/abs/2409.15985) · Lixia Wu, Peng Li, Junhong Lou, Lei Fu (**Cainiao Network**, Alibaba)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This work develops a collection of **small tuned models** for converting natural language into SQL. **In the NL-10 SLM fine-tuning progression, after [CodeS(240226)](240226_CodeS_Open_Source_Language_Models_Text_to_SQL.md) achieved 85.4% on Spider via SQL-specialized pre-training, this study adds preference optimization to reach 87.2% with a 7B model.** It builds a training dataset of over 20,000 examples plus preference data to optimize SQL-generation efficiency, and introduces a **code validation mechanism** to confirm correctness. It achieves **87.2% accuracy** on the Spider-dev benchmark, and releases the implementation code, dataset, and trained model in full, contributing to the open-source LLM ecosystem specialized for Text-to-SQL.

## Progression
- **prev** [CodeS: Towards Building Open-source Language Models for Text-to-SQL](240226_CodeS_Open_Source_Language_Models_Text_to_SQL.md) · 240226
- **prev** [C3: Zero-shot Text-to-SQL with ChatGPT](230714_C3_Zero_Shot_Text_to_SQL_With_ChatGPT.md) · 230714 — differentiation: C3 prompt-engineering zero-shot vs DataGpt dedicated fine-tuning, no API dependence
- **prev** [DTS-SQL: Decomposed Text-to-SQL with Small Large Language Models](240202_DTS_SQL_Decomposed_Text_to_SQL_With_Small_LLMs.md) · 240202 — differentiation: DTS-SQL decomposed small-model path vs DataGpt end-to-end SFT + preference learning
- **next** [SLM-SQL: An Exploration of Small Language Models for Text-to-SQL](250730_SLM_SQL_Exploration_Small_Language_Models_Text_to_SQL.md) · 250730
- **next** [Knowledge Distillation for Low-Resource Open-source Text-to-SQL Model](260513_Knowledge_Distillation_LowResource_OpenSource_TextToSQL_Model.md) · 260513
