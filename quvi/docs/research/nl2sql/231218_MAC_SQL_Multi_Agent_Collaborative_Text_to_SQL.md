# MAC-SQL: A Multi-Agent Collaborative Framework for Text-to-SQL

**Source** COLING 2025 · 2023-12-18 · [original](https://arxiv.org/abs/2312.11242) · Bing Wang, Changyu Ren, Jian Yang, Xinnian Liang, Jiaqi Bai, LinZheng Chai, Zhao Yan, Qian-Wen Zhang, Di Yin, Xing Sun, Zhoujun Li (Beihang University, Tencent)
**Difficulty** L2 · **Verdict** CORE

## Abstract

A paper that introduces a **multi-agent collaboration paradigm** to NL2SQL. With a 3-agent sequential pipeline of Selector (schema compression), Decomposer (difficulty-aware CoT decomposition), and Refiner (execution-based iterative correction), it achieves **59.59%** EX on the GPT-4-based [BIRD (230504)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) test set (SOTA at the time). The open-source SQL-Llama (Code Llama 7B fine-tuned) model is also released alongside.

## Progression
- **prev** [Can LLM Already Serve as A Database Interface? A Big Bench for Large-Scale Database Grounded Text-to-SQL (BIRD)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) · 230504
- **prev** [StructGPT: A General Framework for Large Language Model to Reason over Structured Data](230509_StructGPT_General_Framework_LLM_Reason_Structured_Data.md) · 230516
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421 — NL-1: MAC-SQL splits DIN-SQL's 4 single-model modules into 3 independent agents
- **next** [CHESS: Contextual Harnessing for Efficient SQL Synthesis](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md) · 240527 — NL-1: CHESS extends MAC-SQL's 3-agent paradigm to 4 agents + LSH entity retrieval + Unit Tester, BIRD test 59.59->71.10
- **next** [DataFactory: Collaborative Multi-Agent Framework for Advanced Table Question Answering](260310_DataFactory_Collaborative_Multi_Agent_Table_QA.md) · 260310
- **next** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825 — NL-1 Order1->3: same 3-agent silhouette, knowledge moved into a persistent KB
- **next** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830
- **next** [MAGIC: Generating Self-Correction Guideline for In-Context Text-to-SQL](240618_MAGIC_Generating_Self_Correction_Guideline_For_In_Context_Text_to_SQL.md) · 240618 — mechanical: MAGIC body links MAC-SQL in prose
- **next** [MCS-SQL: Leveraging Multiple Prompts and Multiple-Choice Selection For Text-to-SQL](240513_MCS_SQL_Multiple_Prompts_Multiple_Choice_Selection.md) · 240513 — MCS-SQL differentiation: +5.9pp over MAC-SQL on BIRD test without agents, via multi-prompt + LLM MCS
