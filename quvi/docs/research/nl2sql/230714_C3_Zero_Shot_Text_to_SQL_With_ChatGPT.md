# C3: Zero-shot Text-to-SQL with ChatGPT

**Source** arXiv · 2023-07-14 · [original](https://arxiv.org/abs/2307.07306) · Xuemei Dong, Chao Zhang, Yuhang Ge, Yuren Mao, Yunjun Gao, Lu Chen, Jinshu Lin, Dongfang Lou (Zhejiang University, Hundsun Technologies)
**Difficulty** L2 · **Verdict** CORE
- **Model**: GPT-3.5-Turbo-0301 (`n=20` in a single API call). At time of writing C3 ranked **2nd on the Spider leaderboard**, behind DIN-SQL + GPT-4.

## Abstract

**While [DIN-SQL(230421)](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) achieved 85.3% via multi-call decomposition,** this is the first effective zero-shot text-to-SQL method using ChatGPT. With three components — **Clear Prompting (CP)**, **Calibration with Hints (CH)**, and **Consistent Output (CO)** — it achieves **82.3%** EX on Spider test, competing with few-shot methods while using only ~1,000 tokens. Clear Layout alone yields a +7% improvement, empirically demonstrating the importance of prompt formatting.

## Progression
- **prev** [Teaching Large Language Models to Self-Debug](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) · 230411
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421
- **next** [ZAS-SQL: Distilling Rules from Failures for Zero-Shot Text-to-SQL](260606_Paper_ZAS_SQL_Distilling_Rules_From_Failures_For_Zero_Shot_Text_To_SQL.md) · 260606 — Both the origin of the zero-shot text-to-SQL lineage and a direct comparison baseline
- **next** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **next** [ACT-SQL: In-Context Learning for Text-to-SQL with Automatically-Generated Chain-of-Thought](231026_ACT_SQL_Auto_CoT_Text_to_SQL.md) · 231026
- **next** [DataGpt-SQL-7B: An Open-Source Language Model for Text-to-SQL](240924_DataGpt_SQL_7B_Open_Source_Language_Model_Text_to_SQL.md) · 240924 — differentiation: C3 prompt-engineering zero-shot vs DataGpt dedicated fine-tuning, no API dependence
- **next** [Solid-SQL: Enhanced Schema-linking based In-context Learning for Robust Text-to-SQL](241217_Solid_SQL_Enhanced_Schema_Linking_ICL_Robust_Text_to_SQL.md) · 241217 — named in differentiation table: minimize-schema-linking vs strengthen-schema-linking
