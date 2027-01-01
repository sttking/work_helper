# VCoT-SQL: Enhancing Text-to-SQL Generation through Dual Chain-of-Thought Validation Training

**Source** arXiv preprint · 2026-10-31 · [original](https://arxiv.org/abs/2611.00815) · Rui Zhang, Yujia Su, Ruixuan Li, Yuhua Li, Yixin Su (**Huazhong University of Science and Technology**)
**Difficulty** L3 · **Verdict** KEEP

## Abstract
Fine-tuning open-source LLMs on chain-of-thought (CoT) data helps text-to-SQL, but standard datasets have no CoT annotations and existing synthesis methods verify only the final answer, so flawed reasoning steps leak into the training data. VCoT-SQL trains two complementary models on curated traces: an SQL generator using clause-level CoT templates whose steps are verified by execution and schema-alignment checks, and an SQL validator using diagnostic CoT templates to detect syntactic, semantic and type-level errors. A hierarchical schema filtering pipeline combines complementary retrieval strategies to select relevant database elements. VCoT-SQL reaches 66.82% execution accuracy on BIRD dev and 86.8% on Spider test, improving the base 7B model by 7% on BIRD. The CoT synthesis itself uses 7B models yet outperforms methods that use 72B or proprietary teachers, which the authors take to show that step-level validation can matter more than teacher size. Dataset and code are released.

## Progression
- **prev** [Arctic Text2SQL: ExCoT for Execution-Guided Chain-of-Thought Optimization](../nl2sql/250402_Arctic_Text2SQL_ExCoT.md) · 250402 — ExCoT optimizes CoT with execution feedback on the final answer; VCoT-SQL verifies each clause-level step and trains a separate validator
- **prev** [Synthesizing Text-to-SQL Data from Weak and Strong LLMs (SENSE)](../nl2sql/240806_SENSE_Synthesizing_Text_to_SQL_Data_Weak_Strong_LLMs.md) · 240806 — SENSE synthesizes from a strong GPT-4 teacher plus weak-model errors; VCoT-SQL's 7B step-verified synthesis beats 72B and proprietary teachers
- **prev** [SPFT-SQL: Enhancing Large Language Model for Text-to-SQL Parsing by Self-Play Fine-Tuning](250904_Paper_SPFT_SQL_Enhancing_Large_Language_Model_For_Text_To_SQL_Parsing_By_Self_Play_Fine_Tuning.md) · 250904 — SPFT-SQL verifies synthesized SQL before self-play; VCoT-SQL moves verification from the answer to each reasoning step
