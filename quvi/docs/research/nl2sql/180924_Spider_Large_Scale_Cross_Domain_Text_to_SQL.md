# Spider: A Large-Scale Human-Labeled Dataset for Complex and Cross-Domain Semantic Parsing and Text-to-SQL Task

**Source** EMNLP 2018 · 2018-09-24 · [original](https://arxiv.org/abs/1809.08887) · Tao Yu, Rui Zhang, Kai Yang, Michihiro Yasunaga, Dongxu Wang, Zifan Li, James Ma, Irene Li, Qingning Yao, Shanelle Roman, Zilin Zhang, Dragomir Radev (Yale University, LILY Lab)
**Difficulty** L4 · **Verdict** STAR

## Abstract

The first large-scale cross-domain text-to-SQL benchmark. It consists of 10,181 natural language questions and 5,693 unique complex SQL queries spanning 200 databases and 138 domains, annotated by **11 college students** over roughly 1,000 man-hours. By placing *different databases* in train and test (the "database split"), it demands generalization both to unseen SQL patterns and to unseen schemas — the paper's core claim being that prior datasets reward pattern memorization instead. The best baseline reaches only **12.4% exact match on the database split**, demonstrating the difficulty of cross-domain NL2SQL.

## Progression
- **prev** [Seq2SQL: Generating Structured Queries from Natural Language using Reinforcement Learning](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) · 170831
- **prev** [TypeSQL: Knowledge-based Type-Aware Neural Text-to-SQL Generation](180425_TypeSQL_Knowledge_Based_Type_Aware_Text_to_SQL.md) · 180425 — The TypeSQL→Spider→SyntaxSQLNet lineage (Tao Yu)
- **next** [SParC: Cross-Domain Semantic Parsing in Context](190605_SParC_Cross_Domain_Semantic_Parsing_in_Context.md) · 190605
- **next** [Text-to-SQL Benchmarks for Enterprise Realities: Under Massive Scopes, Complex Schemas and Scattered Knowledge](250917_Paper_Text_To_SQL_Benchmarks_Enterprise_Realities_DRAG.md) · 250917 — Spider → Spider-Ent enterprise-ization
- **next** [CoSQL: A Conversational Text-to-SQL Challenge](190911_CoSQL_Conversational_Text_to_SQL_Challenge.md) · 190911 — CoSQL compares directly against Spider as its single-turn baseline
- **next** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112 — Spider 2.0 is the direct enterprise successor benchmark to Spider (same author group); differentiation table contrasts small clean DB + pre-provided schema vs large-scale cloud DB + agentic exploration
- **next** [Text-to-SQL in the Wild: A Naturally-Occurring Dataset Based on Stack Exchange Data (SEDE)](210605_SEDE_Text_to_SQL_In_The_Wild_Stack_Exchange.md) · 210609 — curated-annotator construction vs naturally-occurring collection; SEDE's Table 2 uses Spider as its comparator column (underspec 87 vs 14)
- **next** [MMQA: Evaluating LLMs with Multi-Table Multi-Hop Complex Questions](250424_Paper_MMQA_Evaluating_LLMs_With_Multi_Table_Multi_Hop_Complex_Questions.md) · 250424 — MMQA is built on Spider's databases, removing its given-schema assumption
- **next** [MultiTabQA: Generating Tabular Answers for Multi-Table Question Answering](230522_Paper_MultiTabQA_Generating_Tabular_Answers_For_Multi_Table_Question_Answering.md) · 230522 — synthetic corpus is template-instantiated over Spider's databases
- **see also** [Rethinking Chain-of-Thought Supervision in Cross-Domain Text-to-SQL](260718_Paper_Rethinking_Chain_Of_Thought_Supervision_Cross_Domain_Text_To_SQL.md) · 260718 · [ABISS: Evaluating Text-to-SQL Systems Through Agent Interaction](260725_Paper_ABISS_Evaluating_Text_To_SQL_Systems_Through_Agent_Interaction.md) · 260725 · [FinQA: A Dataset of Numerical Reasoning over Financial Data](210901_Paper_FinQA_A_Dataset_Of_Numerical_Reasoning_Over_Financial_Data.md) · 210901
