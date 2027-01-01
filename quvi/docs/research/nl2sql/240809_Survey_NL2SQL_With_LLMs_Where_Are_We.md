# A Survey of Text-to-SQL in the Era of LLMs: Where are we, and where are we going?

**Source** arXiv · 2024-08-09 · [original](https://arxiv.org/abs/2408.05109) · Xinyu Liu, Shuyu Shen, Boyan Li, Peixian Ma, Runzhi Jiang, Yuxin Zhang, Ju Fan, Guoliang Li, Nan Tang, Yuyu Luo (HKUST / Tsinghua University / Renmin University)
**Difficulty** L2 · **Verdict** STAR

⚠️ _**Source access**: the survey's two-level error taxonomy is Figure 12, an image, and its exact Level-2 categories are not readable from the HTML conversion — any Level-2 category list (schema hallucination / join / aggregation / condition / subquery / value-format) is **unverified against the source**, a reconstruction rather than a quotation. What the source does confirm is that §VIII states explicit **design principles for constructing an error taxonomy**, which is arguably the more transferable contribution than any particular category list._

## Abstract
A comprehensive survey analyzing Text-to-SQL in the LLM era along **four dimensions (Model, Data, Evaluation, Error)**. **Where 「Next-Generation Database Interfaces: A Survey of LLM-Based Text-to-SQL」(240613) two months earlier organized the field by *method* (the ICL C0–C4 classification scheme), this survey reorganizes it by *failure* — making the error taxonomy, not the method taxonomy, the primary axis.** Rather than a simple enumeration of methods, it structurally analyzes the key challenges and solution approaches within each dimension. In particular, its key contribution is proposing a **two-level error taxonomy** to systematically diagnose the failure patterns of LLM-based Text-to-SQL.

A joint effort by major Chinese DB research groups including HKUST, Tsinghua, and Renmin; with leading research groups in the NL2SQL field participating, it offers high comprehensiveness and technical depth.

## Progression
- **prev** [Can LLM Already Serve as A Database Interface? A Big Bench for Large-Scale Database Grounded Text-to-SQL (BIRD)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) · 230504
- **next** [Natural Language to SQL: State of the Art and Open Problems](250801_NL2SQL_State_Of_The_Art_And_Open_Problems.md) · 250801